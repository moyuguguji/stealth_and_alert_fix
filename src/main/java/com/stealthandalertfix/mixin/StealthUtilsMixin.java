package com.stealthandalertfix.mixin;

import com.stealthandalertfix.perf.AlertSyncCache;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.rev.stealthandalert.attachment.AlertData;
import net.rev.stealthandalert.attachment.AlertSoundData;
import net.rev.stealthandalert.attachment.InvestigateLkpData;
import net.rev.stealthandalert.attachment.ModAttachments;
import net.rev.stealthandalert.config.EntityAlertConditionConfigLoader;
import net.rev.stealthandalert.config.EntityAlertConditionSettings;
import net.rev.stealthandalert.event.StealthSoundEvent;
import net.rev.stealthandalert.network.S2CAlertDataPacket;
import net.rev.stealthandalert.util.AlertActionHandler;
import net.rev.stealthandalert.util.CommonUtils;
import net.rev.stealthandalert.util.ModTags;
import net.rev.stealthandalert.util.StealthEngine;
import net.rev.stealthandalert.util.StealthUtils;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Major correctness & performance overhaul for StealthUtils:
 * 1. Inherits targetMemoryTicks into trackedPlayers so long-range attacks on PROTECTED/baby mobs aren't wiped next tick.
 * 2. Reuses per-tick canSee results for primaryPlayer instead of running a redundant full 7-ray LOS + condition check.
 * 3. Fast-exits idle mobs with no players in range and no pending sound.
 * 4. Dirty-checks S2CAlertDataPacket via AlertSyncCache, cutting idle network traffic from ~2000 pkt/s to 0 pkt/s.
 * 5. Fixes calculateVisibility non-full block (farmland/slab/soul sand) zero-light exploit and Nether/End non-monotonic light.
 * 6. Guards reactToSound against Peaceful difficulty and player pets.
 */
@Mixin(StealthUtils.class)
public abstract class StealthUtilsMixin {
    @Shadow
    private static AlertData assembleData(Map<UUID, StealthEngine.IndividualResult> res, StealthEngine.GlobalResult gRes, EntityAlertConditionSettings settings) {
        throw new AssertionError();
    }

    @Shadow
    private static AlertData dealWithVisualAndSound(Mob mob, AlertData visualData, AlertSoundData soundData, InvestigateLkpData investData, EntityAlertConditionSettings settings) {
        throw new AssertionError();
    }

    @Shadow
    private static boolean isFullyHiddenByEnvironment(Player player) {
        throw new AssertionError();
    }

    @Shadow
    private static boolean isInTallGrass(Level level, BlockPos pos) {
        throw new AssertionError();
    }

    @Inject(method = "processStealthTick", at = @At("HEAD"), cancellable = true)
    private static void optimizedProcessStealthTick(Mob mob, CallbackInfo ci) {
        ci.cancel();
        if (mob.level().isClientSide()) return;

        AlertData oldData = mob.getData(ModAttachments.ALERT_DATA);
        AlertSoundData soundData = mob.getData(ModAttachments.ALERT_SOUND_DATA);
        boolean hasSound = !soundData.equals(AlertSoundData.DEFAULT);

        List<? extends Player> levelPlayers = mob.level().players();
        if (levelPlayers.isEmpty()
                && oldData.targetReactionTicks().isEmpty()
                && oldData.targetMemoryTicks().isEmpty()
                && oldData.state() == AlertData.IDLE
                && !hasSound) {
            return;
        }

        EntityAlertConditionSettings settings = EntityAlertConditionConfigLoader.get(mob.getType());
        double range = settings.getViewRange();
        double rangeSqr = range * range;

        // Avoid chunk entity scan (getEntitiesOfClass) by iterating level.players() directly (usually 1..50 players)
        Set<UUID> trackedPlayers = null;
        boolean completelyIdleState = oldData.state() == AlertData.IDLE
                && oldData.targetReactionTicks().isEmpty()
                && oldData.targetMemoryTicks().isEmpty()
                && !hasSound;

        if (!oldData.targetReactionTicks().isEmpty() || !oldData.targetMemoryTicks().isEmpty()) {
            trackedPlayers = new HashSet<>(oldData.targetReactionTicks().keySet());
            trackedPlayers.addAll(oldData.targetMemoryTicks().keySet());
        }

        boolean anyClosePlayer = false;
        for (Player p : levelPlayers) {
            double distSqr = mob.distanceToSqr(p);
            if (distSqr <= rangeSqr) {
                if (distSqr <= 64.0D) {
                    anyClosePlayer = true;
                }
                if (trackedPlayers == null) {
                    trackedPlayers = new HashSet<>(4);
                }
                trackedPlayers.add(p.getUUID());
            }
        }

        // Fast-exit when completely idle, no players within viewRange, no memories, and no sound
        if (trackedPlayers == null && oldData.state() == AlertData.IDLE && !hasSound) {
            return;
        }

        // Stagger initial LOS scan to 10Hz (every 2 ticks) for completely idle & untracked mobs when all players are > 8 blocks away
        if (completelyIdleState && !anyClosePlayer && ((mob.tickCount + mob.getId()) & 1) != 0) {
            return;
        }

        Map<UUID, StealthEngine.IndividualResult> resultsMap = new HashMap<>();
        Map<UUID, Boolean> canSeeCache = new HashMap<>();
        boolean anyoneVisible = false;

        if (trackedPlayers != null) {
            int mobState = oldData.state();
            for (UUID uuid : trackedPlayers) {
                Player player = mob.level().getPlayerByUUID(uuid);
                if (player == null) continue;
                boolean canSee = StealthUtils.shouldArouseAlert(mob, player);
                canSeeCache.put(uuid, canSee);
                if (canSee) anyoneVisible = true;

                StealthEngine.IndividualResult res = StealthEngine.updateIndividual(
                        player,
                        mob,
                        mobState,
                        oldData.targetAwareness().getOrDefault(uuid, 0.0F),
                        oldData.targetReactionTicks().getOrDefault(uuid, settings.getReactionTicks()),
                        oldData.targetStates().getOrDefault(uuid, AlertData.UNTRACKED),
                        oldData.targetMemoryTicks().getOrDefault(uuid, 0),
                        canSee
                );
                resultsMap.put(uuid, res);
            }
        }

        StealthEngine.GlobalResult gRes = StealthEngine.updateGlobalContext(mob, oldData, resultsMap, anyoneVisible);
        AlertData newData = assembleData(resultsMap, gRes, settings);

        boolean skip = (settings.detection().ignoreBaby() && mob.isBaby()) || mob.getType().is(ModTags.Entities.PROTECTED);
        if (!skip && hasSound) {
            InvestigateLkpData investData = mob.getData(ModAttachments.INVESTIGATE_LKP_DATA);
            newData = dealWithVisualAndSound(mob, newData, soundData, investData, settings);
        }

        mob.setData(ModAttachments.ALERT_DATA, newData);
        if (hasSound) {
            mob.setData(ModAttachments.ALERT_SOUND_DATA, AlertSoundData.DEFAULT);
        }

        if (AlertSyncCache.shouldSyncAlertData(mob.getUUID(), newData, mob.level().getGameTime())) {
            PacketDistributor.sendToPlayersTrackingEntity(mob, new S2CAlertDataPacket(mob.getId(), newData));
        }

        if (skip) return;

        UUID primaryUuid = newData.primaryTarget().orElse(null);
        boolean canSeePrimary = false;
        if (primaryUuid != null) {
            Boolean cached = canSeeCache.get(primaryUuid);
            if (cached != null) {
                canSeePrimary = cached;
            } else {
                Player primaryPlayer = mob.level().getPlayerByUUID(primaryUuid);
                canSeePrimary = StealthUtils.shouldArouseAlert(mob, primaryPlayer);
            }
        }
        AlertActionHandler.execute(mob, newData, canSeePrimary);
    }

    @Inject(method = "calculateVisibility", at = @At("HEAD"), cancellable = true)
    private static void fixVisibilityLightCalculation(Player player, CallbackInfoReturnable<Double> cir) {
        if (isFullyHiddenByEnvironment(player)) {
            cir.setReturnValue(0.0D);
            return;
        }

        Level level = player.level();
        BlockPos feetPos = player.blockPosition();
        // Sample max light between feet and eye/above position so standing on farmland, soul sand,
        // dirt path, or bottom slabs never returns 0 light in broad daylight.
        BlockPos eyePos = BlockPos.containing(player.getX(), player.getEyeY(), player.getZ());

        int blockLight = Math.max(
                level.getBrightness(LightLayer.BLOCK, feetPos),
                level.getBrightness(LightLayer.BLOCK, eyePos)
        );
        int skyLight = 0;
        if (level.dimensionType().hasSkyLight()) {
            int rawSky = Math.max(
                    level.getBrightness(LightLayer.SKY, feetPos),
                    level.getBrightness(LightLayer.SKY, eyePos)
            );
            skyLight = Math.max(0, rawSky - level.getSkyDarken());
        }

        int ambientLight = Math.max(blockLight, skyLight);

        if (!level.dimensionType().hasSkyLight()) {
            // Use Math.max so Nether/End ambient light stays monotonic near dim light sources
            if (level.dimension() == Level.END) {
                ambientLight = Math.max(ambientLight, 3);
            } else if (level.dimension() == Level.NETHER) {
                ambientLight = Math.max(ambientLight, 4);
            }
        }

        double lightPercent = (double) ambientLight / 15.0D;
        double lightMultiplier = 0.15D + Math.sqrt(lightPercent) * 0.85D;

        double visibility = lightMultiplier;
        if (isInTallGrass(level, feetPos)) {
            visibility *= 0.5D;
        }
        if (player.isVisuallyCrawling() || player.isVisuallySwimming()) {
            visibility *= 0.65D;
        } else if (player.isCrouching()) {
            visibility *= 0.8D;
        }
        if (player.isSprinting()) {
            visibility *= 1.25D;
        }

        cir.setReturnValue(Math.clamp(visibility, 0.0D, 1.0D));
    }

    @Inject(method = "reactToSound", at = @At("HEAD"), cancellable = true)
    private static void filterPeacefulAndSkipInvalidSound(StealthSoundEvent event, CallbackInfo ci) {
        if (event.volume <= 0 || event.radius <= 0 || !(event.soundSource instanceof Player player)) {
            ci.cancel();
            return;
        }
        if (player.level().getDifficulty() == Difficulty.PEACEFUL || player.isCreative() || player.isSpectator()) {
            ci.cancel();
        }
    }

    @Inject(method = "dealWithVisualAndSound", at = @At("HEAD"), cancellable = true)
    private static void skipSoundForPetsOrPeaceful(
            Mob mob,
            AlertData visualData,
            AlertSoundData soundData,
            InvestigateLkpData investData,
            EntityAlertConditionSettings settings,
            CallbackInfoReturnable<AlertData> cir
    ) {
        if (mob.level().getDifficulty() == Difficulty.PEACEFUL) {
            cir.setReturnValue(visualData);
            return;
        }
        if (soundData.source().isPresent()) {
            Player sourcePlayer = mob.level().getPlayerByUUID(soundData.source().get());
            if (sourcePlayer != null && CommonUtils.isPlayerPet(mob, sourcePlayer, true)) {
                cir.setReturnValue(visualData);
            }
        }
    }
}
