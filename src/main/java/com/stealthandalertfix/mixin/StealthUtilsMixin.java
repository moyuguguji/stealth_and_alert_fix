package com.stealthandalertfix.mixin;

import com.stealthandalertfix.perf.AlertSyncCache;
import com.stealthandalertfix.perf.ChunkSafeAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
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
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Major correctness & performance overhaul for StealthUtils:
 * 1. Inherits targetMemoryTicks into trackedPlayers so long-range attacks on PROTECTED/baby mobs aren't wiped next tick.
 * 2. Reuses per-tick canSee results for primaryPlayer instead of running a redundant full 7-ray LOS + condition check.
 * 3. Fast-exits idle mobs with no players in range and no pending sound.
 * 4. Dirty-checks S2CAlertDataPacket via AlertSyncCache, cutting idle network traffic from ~2000 pkt/s to 0 pkt/s.
 * 5. Fixes calculateVisibility non-full block (farmland/slab/soul sand) zero-light exploit and Nether/End non-monotonic light.
 * 6. Eliminates synchronous ServerChunkCache.getChunk() stalls inside isFullyHiddenByEnvironment, calculateVisibility,
 *    and reactToSound via ChunkSafeAccess non-blocking chunk checks and zero-allocation 2x2 grass scanning.
 * 7. Guards reactToSound against Peaceful difficulty and player pets.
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
    private static double getScore(double volume, double distance, int threatLevel) {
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

    @Inject(method = "isFullyHiddenByEnvironment", at = @At("HEAD"), cancellable = true)
    private static void safeIsFullyHiddenByEnvironment(Player player, CallbackInfoReturnable<Boolean> cir) {
        Level level = player.level();
        BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();
        int x = player.getBlockX();
        int y = player.getBlockY();
        int z = player.getBlockZ();
        LevelChunk centerChunk = ChunkSafeAccess.getChunkIfLoaded(level, x >> 4, z >> 4);
        if (centerChunk == null) {
            cir.setReturnValue(false);
            return;
        }
        BlockState centerFeet = centerChunk.getBlockState(mutable.set(x, y, z));
        BlockState centerHead = centerChunk.getBlockState(mutable.set(x, y + 1, z));
        cir.setReturnValue(ChunkSafeAccess.isFullyHiddenSafe(
                level, mutable, x, y, z, player.isVisuallyCrawling(), centerFeet, centerHead
        ));
    }

    @Inject(method = "calculateVisibility", at = @At("HEAD"), cancellable = true)
    private static void fixVisibilityLightCalculation(Player player, CallbackInfoReturnable<Double> cir) {
        Level level = player.level();
        int x = player.getBlockX();
        int y = player.getBlockY();
        int z = player.getBlockZ();
        BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();

        LevelChunk centerChunk = ChunkSafeAccess.getChunkIfLoaded(level, x >> 4, z >> 4);
        BlockState centerFeet = null;
        BlockState centerHead = null;
        if (centerChunk != null) {
            centerFeet = centerChunk.getBlockState(mutable.set(x, y, z));
            centerHead = centerChunk.getBlockState(mutable.set(x, y + 1, z));
            if (ChunkSafeAccess.isFullyHiddenSafe(
                    level, mutable, x, y, z, player.isVisuallyCrawling(), centerFeet, centerHead
            )) {
                cir.setReturnValue(0.0D);
                return;
            }
        }

        BlockPos feetPos = player.blockPosition();
        // Sample max light between feet and eye/above position so standing on farmland, soul sand,
        // dirt path, or bottom slabs never returns 0 light in broad daylight.
        BlockPos eyePos = BlockPos.containing(player.getX(), player.getEyeY(), player.getZ());
        boolean feetLoaded = centerChunk != null;
        boolean eyeLoaded = (eyePos.getX() >> 4) == (x >> 4) && (eyePos.getZ() >> 4) == (z >> 4)
                ? feetLoaded
                : ChunkSafeAccess.isBlockPosLoaded(level, eyePos);

        int blockLight = 0;
        if (feetLoaded) {
            blockLight = level.getBrightness(LightLayer.BLOCK, feetPos);
        }
        if (eyeLoaded) {
            blockLight = Math.max(blockLight, level.getBrightness(LightLayer.BLOCK, eyePos));
        }

        int skyLight = 0;
        if (level.dimensionType().hasSkyLight()) {
            int rawSky = 0;
            if (feetLoaded) {
                rawSky = level.getBrightness(LightLayer.SKY, feetPos);
            }
            if (eyeLoaded) {
                rawSky = Math.max(rawSky, level.getBrightness(LightLayer.SKY, eyePos));
            }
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
        if (centerFeet != null && centerHead != null
                && centerFeet.is(ModTags.Blocks.CAN_COVER)
                && centerHead.is(ModTags.Blocks.CAN_COVER)) {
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
    private static void safeReactToSound(StealthSoundEvent event, CallbackInfo ci) {
        ci.cancel();
        if (event.volume <= 0 || event.radius <= 0 || !(event.soundSource instanceof Player player)) {
            return;
        }
        Level level = player.level();
        if (level.getDifficulty() == Difficulty.PEACEFUL || player.isCreative() || player.isSpectator()) {
            return;
        }

        Vec3 pos = event.soundPos;
        double radius = event.radius;
        List<Mob> mobs = level.getEntitiesOfClass(
                Mob.class,
                new AABB(pos.x - radius, pos.y - radius, pos.z - radius,
                        pos.x + radius, pos.y + radius, pos.z + radius),
                mob -> mob.isAlive() && mob.getType().is(ModTags.Entities.SEEKERS)
        );
        if (mobs.isEmpty()) {
            return;
        }

        BlockPos originPos = BlockPos.containing(pos.x, pos.y, pos.z);
        int originX = originPos.getX();
        int originY = originPos.getY();
        int originZ = originPos.getZ();
        BlockPos.MutableBlockPos mutablePos = new BlockPos.MutableBlockPos();
        double stepSize = 0.5D;

        for (Mob mob : mobs) {
            Vec3 eyePos = mob.getEyePosition();
            double distance = pos.distanceTo(eyePos);
            if (distance > radius) {
                continue;
            }

            double solidBlockThickness = 0.0D;
            int solidBlockCount = 0;
            int totalSteps = (int) (distance / stepSize);
            if (totalSteps > 0) {
                Vec3 normalizedDir = eyePos.subtract(pos).normalize();
                int lastChunkX = Integer.MIN_VALUE;
                int lastChunkZ = Integer.MIN_VALUE;
                LevelChunk lastChunk = null;
                BlockState lastState = null;

                for (int i = 0; i < totalSteps; i++) {
                    double stepDist = i * stepSize;
                    double sx = pos.x + normalizedDir.x * stepDist;
                    double sy = pos.y + normalizedDir.y * stepDist;
                    double sz = pos.z + normalizedDir.z * stepDist;
                    mutablePos.set(sx, sy, sz);

                    if (mutablePos.getX() == originX && mutablePos.getY() == originY && mutablePos.getZ() == originZ) {
                        continue;
                    }

                    int chunkX = mutablePos.getX() >> 4;
                    int chunkZ = mutablePos.getZ() >> 4;
                    if (chunkX != lastChunkX || chunkZ != lastChunkZ) {
                        lastChunkX = chunkX;
                        lastChunkZ = chunkZ;
                        lastChunk = ChunkSafeAccess.getChunkIfLoaded(level, chunkX, chunkZ);
                    }
                    if (lastChunk == null) {
                        lastState = null;
                        continue;
                    }

                    BlockState currentState = lastChunk.getBlockState(mutablePos);
                    if (!currentState.isAir() && currentState.isCollisionShapeFullBlock(level, mutablePos)) {
                        solidBlockThickness += stepSize;
                        if (lastState == null || !currentState.getBlock().equals(lastState.getBlock())) {
                            solidBlockCount++;
                        }
                    }
                    lastState = currentState;
                }
            }

            double finalReceivedVolume = Math.max(0.0D, event.volume - (solidBlockThickness * 8.0D + solidBlockCount * 4.0D));
            if (finalReceivedVolume > 0.0D) {
                AlertSoundData data = mob.getData(ModAttachments.ALERT_SOUND_DATA);
                double currentScore = getScore(finalReceivedVolume, distance, event.threatLevel);
                if (currentScore > data.score()) {
                    mob.setData(
                            ModAttachments.ALERT_SOUND_DATA,
                            new AlertSoundData(
                                    Optional.of(event.soundSource.getUUID()),
                                    Optional.of(event.soundPos),
                                    finalReceivedVolume,
                                    distance,
                                    event.threatLevel,
                                    currentScore
                            )
                    );
                }
            }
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
