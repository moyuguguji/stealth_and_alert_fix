package com.stealthandalertfix.mixin;

import com.stealthandalertfix.perf.AlertSyncCache;
import com.stealthandalertfix.perf.ChunkSafeAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.monster.EnderMan;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import net.rev.stealthandalert.attachment.AlertData;
import net.rev.stealthandalert.attachment.InvestigateLkpData;
import net.rev.stealthandalert.attachment.ModAttachments;
import net.rev.stealthandalert.attribute.ModAttributes;
import net.rev.stealthandalert.util.AlertActionHandler;
import net.rev.stealthandalert.util.StealthUtils;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

/**
 * 1. Fixes dead-code target clearing bug in AlertActionHandler#execute where `if (primary instanceof Player)`
 *    was always true, preventing mobs from ever dropping vanilla aggro when de-escalating out of FIGHTING/IDLE.
 * 2. Eliminates FIGHTING-state pathfinding tug-of-war: skips investigateLkp while vanilla combat AI
 *    actively owns mob.getTarget().
 * 3. Completely eliminates the 20% server-thread GroundPathNavigation.createPath bottleneck:
 *    - Enforces cooldown & exponential backoff (40t -> 80t -> 160t) even when nav.isDone() (unreachable LKP).
 *    - Transitions unreachable Phase-1 LKP investigations into Phase-2 local search after 2 failed paths
 *      instead of hammering full worst-case A* every tick for 800 ticks.
 *    - Applies a per-server-tick global A* budget across all mobs.
 *    - Validates random search waypoints against loaded chunks and solid walls before pathing.
 */
@Mixin(AlertActionHandler.class)
public abstract class AlertActionHandlerMixin {
    @Shadow
    private static Vec3 getDownBlockPos(Mob mob, Vec3 pos) {
        throw new AssertionError();
    }

    @Shadow
    private static boolean tryTeleportNear(Mob mob, Vec3 targetPos) {
        throw new AssertionError();
    }

    @Inject(method = "getDownBlockPos", at = @At("HEAD"), cancellable = true)
    private static void guardDownBlockPosUnloadedChunk(Mob mob, Vec3 pos, CallbackInfoReturnable<Vec3> cir) {
        if (!ChunkSafeAccess.isBlockPosLoaded(mob.level(), BlockPos.containing(pos))) {
            cir.setReturnValue(new Vec3(pos.x, mob.getY(), pos.z));
        }
    }

    @Inject(method = "execute", at = @At("HEAD"))
    private static void fixTargetClearOnDeescalation(Mob mob, AlertData data, boolean canSeePrimary, CallbackInfo ci) {
        if (data.state() == AlertData.IDLE || canSeePrimary) {
            AlertSyncCache.resetPathState(mob.getUUID());
        }

        LivingEntity currentTarget = mob.getTarget();
        if (!(currentTarget instanceof Player targetPlayer)) return;

        if (data.state() == AlertData.IDLE) {
            mob.setTarget(null);
            return;
        }

        if (!canSeePrimary) {
            boolean invisibleOrNonSurvival = targetPlayer.isCreative()
                    || targetPlayer.isSpectator()
                    || targetPlayer.getAttributeValue(ModAttributes.VISIBILITY) <= StealthUtils.VISIBILITY_THRESHOLD + 0.0001D;
            int targetState = data.targetStates().getOrDefault(targetPlayer.getUUID(), AlertData.UNTRACKED);
            if (invisibleOrNonSurvival || data.state() < AlertData.FIGHTING || targetState < AlertData.TRACKING) {
                mob.setTarget(null);
            }
        }
    }

    @Redirect(
            method = "execute",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/rev/stealthandalert/util/AlertActionHandler;investigateLkp(Lnet/minecraft/world/entity/Mob;Lnet/minecraft/world/phys/Vec3;)V",
                    ordinal = 1
            )
    )
    private static void skipInvestigateWhileCombatTargetActive(Mob mob, Vec3 lkp) {
        // When state == FIGHTING and vanilla combat AI already has an active target, let vanilla AttackGoal
        // own PathNavigation rather than fighting over A* every tick.
        if (mob.getTarget() != null && mob.getTarget().isAlive()) {
            return;
        }
        stealthFix$optimizedInvestigateLkp(mob, lkp);
    }

    @Inject(method = "investigateLkp", at = @At("HEAD"), cancellable = true)
    private static void replaceInvestigateLkp(Mob mob, Vec3 lkp, CallbackInfo ci) {
        ci.cancel();
        stealthFix$optimizedInvestigateLkp(mob, lkp);
    }

    @Unique
    private static void stealthFix$optimizedInvestigateLkp(Mob mob, Vec3 lkp) {
        InvestigateLkpData data = mob.getData(ModAttachments.INVESTIGATE_LKP_DATA);
        boolean isSearchingAround = data.isSearchingAround();
        boolean isMoving = data.isMoving();
        int stayTicks = data.stayTicks();
        Vec3 targetPos = data.targetPos().orElse(null);

        if (!isSearchingAround) {
            targetPos = lkp;
        }

        if (targetPos == null) {
            mob.setData(ModAttachments.INVESTIGATE_LKP_DATA, InvestigateLkpData.DEFAULT);
            return;
        }

        Level level = mob.level();
        BlockPos rawBlockPos = BlockPos.containing(targetPos);
        if (!level.isLoaded(rawBlockPos)) {
            return;
        }

        targetPos = getDownBlockPos(mob, targetPos);
        double distSqr = mob.distanceToSqr(targetPos);
        long gameTime = level.getGameTime();
        PathNavigation nav = mob.getNavigation();

        if (distSqr > 2.25D && !isSearchingAround) {
            mob.getLookControl().setLookAt(targetPos.x, targetPos.y + mob.getEyeHeight(), targetPos.z);

            // If LKP is unreachable (e.g. behind solid wall or high ledge), stop hammering A* after 2 failures
            // and gracefully transition to local search-around behavior.
            if (AlertSyncCache.getConsecutivePathFailures(mob.getUUID()) >= 2) {
                if (mob instanceof EnderMan && (distSqr > 64.0D || nav.isStuck()) && mob.getRandom().nextInt(40) == 0) {
                    tryTeleportNear(mob, targetPos);
                }
                isSearchingAround = true;
                isMoving = false;
                stayTicks = 60 + mob.getRandom().nextInt(60);
            } else {
                stealthFix$attemptBudgetedMoveTo(mob, nav, targetPos, gameTime);

                if (mob instanceof EnderMan) {
                    if ((distSqr > 64.0D || nav.isStuck()) && mob.getRandom().nextInt(100) == 0) {
                        tryTeleportNear(mob, targetPos);
                    }
                }
                if (mob.getData(ModAttachments.ALERT_DATA).patienceTicks() <= 0) {
                    isSearchingAround = true;
                    isMoving = false;
                }
            }
        } else {
            if (!isSearchingAround) {
                isSearchingAround = true;
                isMoving = false;
            }
            if (!isMoving) {
                if (!nav.isDone()) {
                    nav.stop();
                }
                if (stayTicks <= 0) {
                    stayTicks = 100 + mob.getRandom().nextInt(100); // 5 ~ 10s
                }
                if (--stayTicks <= 0) {
                    isMoving = true;
                    targetPos = stealthFix$pickValidSearchPoint(mob, lkp);
                    AlertSyncCache.resetPathState(mob.getUUID());
                }
            } else {
                int outcome = stealthFix$attemptBudgetedMoveTo(mob, nav, targetPos, gameTime);
                if (outcome == -1) {
                    // Path failed to reach random waypoint -> pause and pick another point later
                    isMoving = false;
                } else if (outcome == 0 && nav.isDone() && AlertSyncCache.hasPathState(mob.getUUID())) {
                    // Already launched path previously and finished walking along it
                    isMoving = false;
                }
            }
        }

        mob.setData(
                ModAttachments.INVESTIGATE_LKP_DATA,
                new InvestigateLkpData(isSearchingAround, isMoving, stayTicks, Optional.of(targetPos))
        );
    }

    /**
     * @return  1 if a valid path was computed this tick,
     *          0 if throttled/budget-deferred (keep following current path),
     *         -1 if A* ran and failed/could not reach near target.
     */
    @Unique
    private static int stealthFix$attemptBudgetedMoveTo(Mob mob, PathNavigation nav, Vec3 targetPos, long gameTime) {
        if (!AlertSyncCache.tryAcquireRepathPermit(
                mob.getUUID(),
                targetPos.x,
                targetPos.y,
                targetPos.z,
                gameTime,
                nav.isDone(),
                nav.isStuck()
        )) {
            return 0;
        }

        boolean started = nav.moveTo(targetPos.x, targetPos.y, targetPos.z, 1.0D);
        boolean effective = false;
        if (started) {
            Path path = nav.getPath();
            if (path != null) {
                if (path.canReach()) {
                    effective = true;
                } else {
                    Node endNode = path.getEndNode();
                    if (endNode != null) {
                        double endDistSqr = endNode.asBlockPos().distToCenterSqr(targetPos.x, targetPos.y, targetPos.z);
                        // Consider effective only if path meaningfully approaches target (within 3 blocks)
                        effective = endDistSqr <= 9.0D;
                    }
                }
            }
        }

        AlertSyncCache.recordRepathOutcome(mob.getUUID(), targetPos.x, targetPos.y, targetPos.z, gameTime, effective);
        return effective ? 1 : -1;
    }

    @Unique
    private static Vec3 stealthFix$pickValidSearchPoint(Mob mob, Vec3 lkp) {
        Level level = mob.level();
        Vec3 anchor = mob.distanceToSqr(lkp) > 100.0D ? mob.position() : lkp;
        for (int attempt = 0; attempt < 4; attempt++) {
            double radius = 4.0D + mob.getRandom().nextDouble() * 6.0D;
            double angle = mob.getRandom().nextDouble() * Math.PI * 2.0D;
            double newX = anchor.x + Math.cos(angle) * radius;
            double newZ = anchor.z + Math.sin(angle) * radius;
            BlockPos checkPos = BlockPos.containing(newX, anchor.y, newZ);
            if (!level.isLoaded(checkPos)) continue;
            BlockState state = level.getBlockState(checkPos);
            if (!state.isSuffocating(level, checkPos)) {
                return new Vec3(newX, anchor.y, newZ);
            }
        }
        return anchor;
    }
}
