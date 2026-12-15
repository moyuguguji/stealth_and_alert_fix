package com.stealthandalertfix.mixin;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.rev.stealthandalert.attachment.AlertData;
import net.rev.stealthandalert.config.EntityAlertConditionConfigLoader;
import net.rev.stealthandalert.config.EntityAlertConditionSettings;
import net.rev.stealthandalert.util.StealthEngine;
import net.rev.stealthandalert.util.StealthUtils;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Fixes three critical state-machine bugs in StealthEngine#updateGlobalContext:
 * 1. Equal-awareness closer candidate now properly writes back to nextPrimary.
 * 2. An unseen higher-awareness player no longer blanks out nextPrimary while another player is visibly seen.
 * 3. trackingTicks == 0 no longer traps mobs permanently in FIGHTING state.
 */
@Mixin(StealthEngine.class)
public abstract class StealthEngineMixin {
    @Inject(method = "updateGlobalContext", at = @At("HEAD"), cancellable = true)
    private static void fixGlobalContextStateMachine(
            Mob mob,
            AlertData oldData,
            Map<UUID, StealthEngine.IndividualResult> currentResults,
            boolean anyTargetVisible,
            CallbackInfoReturnable<StealthEngine.GlobalResult> cir
    ) {
        int nextState = oldData.state();
        int nextStateTicks = oldData.stateChangeTicks();
        int nextPatienceTicks = oldData.patienceTicks();
        Optional<Vec3> nextLkp = oldData.lastKnownPos();
        Optional<UUID> nextPrimary = oldData.primaryTarget();
        boolean willFighting = oldData.willFighting();
        EntityAlertConditionSettings settings = EntityAlertConditionConfigLoader.get(mob.getType());

        float maxLevel = 0.0F;
        for (StealthEngine.IndividualResult res : currentResults.values()) {
            maxLevel = Math.max(maxLevel, res.level());
        }

        UUID oldId = nextPrimary.orElse(null);
        Player oldPlayer = null;
        if (oldId != null) {
            oldPlayer = mob.level().getPlayerByUUID(oldId);
            if (oldPlayer == null || !oldPlayer.isAlive()) {
                nextPrimary = Optional.empty();
                oldId = null;
                oldPlayer = null;
            }
        }

        // Primary target competition:
        // First evaluate highest awareness among currently VISIBLE & AWARE targets so an unseen decaying player
        // cannot starve an actively visible player.
        UUID topTargetUuid = null;
        if (oldId != null && currentResults.containsKey(oldId) && currentResults.get(oldId).level() >= maxLevel && maxLevel > 0.0F) {
            topTargetUuid = oldId;
            Player winner = oldPlayer;
            for (Map.Entry<UUID, StealthEngine.IndividualResult> entry : currentResults.entrySet()) {
                UUID candidateId = entry.getKey();
                if (candidateId.equals(oldId)) continue;
                StealthEngine.IndividualResult res = entry.getValue();
                if (res.level() >= maxLevel && res.pState() >= AlertData.AWARE) {
                    Player candidatePlayer = mob.level().getPlayerByUUID(candidateId);
                    if (candidatePlayer != null && StealthUtils.shouldArouseAlert(mob, candidatePlayer)) {
                        if (winner == null || mob.distanceToSqr(candidatePlayer) < mob.distanceToSqr(winner)) {
                            topTargetUuid = candidateId;
                            winner = candidatePlayer;
                        }
                    }
                }
            }
            nextPrimary = Optional.of(topTargetUuid);
        }

        if (topTargetUuid == null && maxLevel > 0.0F && anyTargetVisible) {
            float bestVisibleLevel = -1.0F;
            Player winner = null;
            for (Map.Entry<UUID, StealthEngine.IndividualResult> entry : currentResults.entrySet()) {
                StealthEngine.IndividualResult res = entry.getValue();
                if (res.level() <= 0.0F || res.pState() < AlertData.AWARE) continue;
                UUID candidateId = entry.getKey();
                Player p = mob.level().getPlayerByUUID(candidateId);
                if (p == null || !StealthUtils.shouldArouseAlert(mob, p)) continue;

                if (res.level() > bestVisibleLevel
                        || (res.level() == bestVisibleLevel && (winner == null || mob.distanceToSqr(p) < mob.distanceToSqr(winner)))) {
                    bestVisibleLevel = res.level();
                    topTargetUuid = candidateId;
                    winner = p;
                }
            }

            if (topTargetUuid != null) {
                nextPrimary = Optional.of(topTargetUuid);
            }
        }

        if (anyTargetVisible) {
            if (maxLevel > 0.0F) {
                nextPatienceTicks = settings.getPatienceTicks();
                if (!willFighting) {
                    nextStateTicks = 0;
                }
            }

            boolean anyoneTracking = false;
            for (StealthEngine.IndividualResult r : currentResults.values()) {
                if (r.pState() == AlertData.TRACKING) {
                    anyoneTracking = true;
                    break;
                }
            }

            if (anyoneTracking) {
                if (nextState < AlertData.FIGHTING && !willFighting) {
                    nextState = AlertData.SEARCHING;
                    nextStateTicks = 10;
                    willFighting = true;
                }
            } else if (!willFighting) {
                if (maxLevel >= 50.0F && nextState < AlertData.SEARCHING) {
                    nextState = AlertData.SEARCHING;
                } else if (maxLevel > 0.0F && nextState < AlertData.SUSPICIOUS) {
                    nextState = AlertData.SUSPICIOUS;
                }
            }

            if (nextStateTicks > 0) {
                nextStateTicks--;
                if (nextStateTicks <= 0 && willFighting) {
                    nextState = AlertData.FIGHTING;
                    willFighting = false;
                }
            } else if (willFighting) {
                willFighting = false;
            }

            if (nextPrimary.isPresent()) {
                Player primary = mob.level().getPlayerByUUID(nextPrimary.get());
                if (primary != null && StealthUtils.shouldArouseAlert(mob, primary)) {
                    nextLkp = Optional.of(primary.position());
                }
            }
        } else {
            if (!willFighting) {
                if (nextState == AlertData.FIGHTING) {
                    if (nextStateTicks <= 0) {
                        int trackingTicks = settings.getTrackingTicks();
                        if (trackingTicks <= 0) {
                            // Fix: immediately de-escalate when trackingTicks == 0 instead of sticking in FIGHTING forever
                            nextState = AlertData.SEARCHING;
                        } else {
                            nextStateTicks = trackingTicks;
                        }
                    }
                    if (nextState == AlertData.FIGHTING
                            && nextPrimary.isPresent()
                            && oldData.targetStates().getOrDefault(nextPrimary.get(), AlertData.UNTRACKED) == AlertData.TRACKING) {
                        Player primary = mob.level().getPlayerByUUID(nextPrimary.get());
                        if (primary != null) {
                            nextLkp = Optional.of(primary.position());
                        }
                    }
                }
                if (maxLevel <= 0.0F) {
                    if (nextState == AlertData.SEARCHING) {
                        boolean reachedLkp = nextLkp.isPresent() && mob.distanceToSqr(nextLkp.get()) < 4.0D;
                        if (reachedLkp || --nextPatienceTicks <= 1) {
                            if (nextStateTicks <= 0) {
                                nextStateTicks = 600;
                            }
                        }
                    } else if (nextState == AlertData.SUSPICIOUS) {
                        if (nextStateTicks <= 0) {
                            nextStateTicks = 300;
                        }
                    }
                }
            }

            if (nextStateTicks > 0) {
                nextStateTicks--;
                if (nextStateTicks <= 0) {
                    if (willFighting) {
                        nextState = AlertData.FIGHTING;
                        willFighting = false;
                    } else if (nextState == AlertData.FIGHTING) {
                        nextState = AlertData.SEARCHING;
                    } else {
                        nextState = AlertData.IDLE;
                        nextLkp = Optional.empty();
                        nextPrimary = Optional.empty();
                        nextPatienceTicks = settings.getPatienceTicks();
                    }
                }
            }
        }

        cir.setReturnValue(new StealthEngine.GlobalResult(
                nextState,
                nextLkp,
                nextPrimary,
                nextStateTicks,
                nextPatienceTicks,
                anyTargetVisible,
                willFighting
        ));
    }
}
