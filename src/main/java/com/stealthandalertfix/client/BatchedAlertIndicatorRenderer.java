package com.stealthandalertfix.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.rev.stealthandalert.StealthAndAlert;
import net.rev.stealthandalert.attachment.AlertData;
import net.rev.stealthandalert.attachment.ModAttachments;
import net.rev.stealthandalert.client.gui.overlay.AlertIndicatorOverlay;
import net.rev.stealthandalert.config.ClientConfigs;
import net.rev.stealthandalert.util.ModTags;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Pure client-side batched renderer for AlertIndicatorOverlay.
 * Kept outside the mixin package so helper data structures can be loaded normally by ModLauncher.
 */
public final class BatchedAlertIndicatorRenderer {
    private static final ResourceLocation TEX_INDICATOR = ResourceLocation.fromNamespaceAndPath(
            StealthAndAlert.MOD_ID, "textures/gui/alert_indicator.png"
    );
    private static final ResourceLocation TEX_INDICATOR_FRAME = ResourceLocation.fromNamespaceAndPath(
            StealthAndAlert.MOD_ID, "textures/gui/alert_indicator_frame.png"
    );
    private static final float[] GLOW_COS = new float[8];
    private static final float[] GLOW_SIN = new float[8];

    static {
        for (int i = 0; i < 8; i++) {
            double angle = (Math.PI / 4.0D) * i;
            GLOW_COS[i] = (float) Math.cos(angle);
            GLOW_SIN[i] = (float) Math.sin(angle);
        }
    }

    private static final class ScratchMobInfo {
        UUID uuid;
        float level;
        float angle;
        int sector;
        boolean alive;
    }

    private static final class BatchedIndicator {
        final UUID uuid;
        float level;
        float angle;
        int sectorIndex;
        int joinedTick;
        int outAnimTick = -1;
        boolean disappearing = false;
        float cachedUnfold = 0.0F;

        BatchedIndicator(UUID uuid, float level, float angle, int sectorIndex, int joinedTick) {
            this.uuid = uuid;
            this.level = level;
            this.angle = angle;
            this.sectorIndex = sectorIndex;
            this.joinedTick = joinedTick;
        }
    }

    private static final List<BatchedIndicator> BATCHED_POOL = new ArrayList<>(16);
    private static final List<ScratchMobInfo> SCRATCH_INFOS = new ArrayList<>(16);
    private static final Set<UUID> ALIVE_MOB_UUIDS = new HashSet<>(32);
    private static final Matrix4f WORK_MATRIX = new Matrix4f();
    private static final Matrix4f GLOW_MATRIX = new Matrix4f();
    private static int lastCleanupTick = -1;
    private static Object lastLevel = null;

    private BatchedAlertIndicatorRenderer() {
    }

    public static void clear() {
        BATCHED_POOL.clear();
        ALIVE_MOB_UUIDS.clear();
        lastCleanupTick = -1;
        lastLevel = null;
    }

    public static void render(GuiGraphics graphics, DeltaTracker deltaTracker) {
        if (!ClientConfigs.ALERT_INDICATOR.enable.get()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.player == null || mc.level == null || mc.player.isSpectator()) return;

        if (lastLevel != mc.level) {
            lastLevel = mc.level;
            BATCHED_POOL.clear();
            ALIVE_MOB_UUIDS.clear();
            lastCleanupTick = -1;
        }

        UUID myUUID = mc.player.getUUID();
        int playerTicks = mc.player.tickCount;
        float partialTick = mc.getTimer().getGameTimeDeltaPartialTick(true);
        double playerX = mc.player.getX();
        double playerZ = mc.player.getZ();
        float playerRot = mc.player.getViewYRot(1.0F);
        boolean doPeriodicCleanup = (playerTicks % 20 == 0) && (lastCleanupTick != playerTicks);

        int infoCount = 0;
        if (doPeriodicCleanup) {
            ALIVE_MOB_UUIDS.clear();
        }

        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof Mob mob) || !mob.getType().is(ModTags.Entities.SEEKERS)) continue;
            if (!mob.isAlive() || mob.isRemoved() || mob.isDeadOrDying()) continue;

            UUID mobUuid = mob.getUUID();
            if (doPeriodicCleanup) {
                ALIVE_MOB_UUIDS.add(mobUuid);
            }

            AlertData data = mob.getData(ModAttachments.ALERT_DATA);
            float level = data.targetAwareness().getOrDefault(myUUID, 0.0F);

            if (level > 0.0F) {
                if (level >= 100.0F) {
                    AlertIndicatorOverlay.FULL_AWARENESS_TICKS.putIfAbsent(mobUuid, playerTicks);
                    int startTick = AlertIndicatorOverlay.FULL_AWARENESS_TICKS.get(mobUuid);
                    if (playerTicks - startTick > 15) {
                        AlertIndicatorOverlay.EXPIRED_GHOSTS.add(mobUuid);
                    }
                } else {
                    AlertIndicatorOverlay.FULL_AWARENESS_TICKS.remove(mobUuid);
                    AlertIndicatorOverlay.EXPIRED_GHOSTS.remove(mobUuid);
                }

                if (!AlertIndicatorOverlay.EXPIRED_GHOSTS.contains(mobUuid)) {
                    double dX = mob.getX() - playerX;
                    double dZ = mob.getZ() - playerZ;
                    double angleToMob = Mth.atan2(dZ, dX);
                    float relativeAngle = (float) Math.toDegrees(angleToMob) - playerRot - 90.0F;
                    float normalizedAngle = (relativeAngle % 360.0F + 360.0F) % 360.0F;
                    int sectorIndex = (int) (normalizedAngle / 15.0F);

                    ScratchMobInfo info;
                    if (infoCount < SCRATCH_INFOS.size()) {
                        info = SCRATCH_INFOS.get(infoCount);
                    } else {
                        info = new ScratchMobInfo();
                        SCRATCH_INFOS.add(info);
                    }
                    info.uuid = mobUuid;
                    info.level = level;
                    info.angle = normalizedAngle;
                    info.sector = sectorIndex;
                    info.alive = true;
                    infoCount++;
                }
            } else {
                AlertIndicatorOverlay.FULL_AWARENESS_TICKS.remove(mobUuid);
                AlertIndicatorOverlay.EXPIRED_GHOSTS.remove(mobUuid);
            }
        }

        if (doPeriodicCleanup) {
            lastCleanupTick = playerTicks;
            AlertIndicatorOverlay.FULL_AWARENESS_TICKS.keySet().removeIf(uuid -> !ALIVE_MOB_UUIDS.contains(uuid));
            AlertIndicatorOverlay.EXPIRED_GHOSTS.removeIf(uuid -> !ALIVE_MOB_UUIDS.contains(uuid));
        }

        if (infoCount == 0 && BATCHED_POOL.isEmpty()) {
            return;
        }

        for (int i = BATCHED_POOL.size() - 1; i >= 0; i--) {
            BatchedIndicator oldData = BATCHED_POOL.get(i);
            boolean found = false;
            for (int j = 0; j < infoCount; j++) {
                ScratchMobInfo info = SCRATCH_INFOS.get(j);
                if (info.uuid.equals(oldData.uuid)) {
                    if (oldData.level >= 100.0F && info.level < 100.0F) {
                        oldData.joinedTick = playerTicks;
                    }
                    oldData.level = info.level;
                    oldData.angle = info.angle;
                    oldData.sectorIndex = info.sector;
                    oldData.disappearing = false;
                    found = info.alive;
                    break;
                }
            }
            if (!found || oldData.level <= 0.0F) {
                if (!oldData.disappearing) {
                    oldData.disappearing = true;
                    oldData.outAnimTick = playerTicks;
                }
            }
        }

        for (int j = 0; j < infoCount; j++) {
            ScratchMobInfo info = SCRATCH_INFOS.get(j);
            boolean alreadyInPool = false;
            boolean suppressed = false;
            for (int i = 0; i < BATCHED_POOL.size(); i++) {
                BatchedIndicator existing = BATCHED_POOL.get(i);
                if (existing.uuid.equals(info.uuid)) {
                    alreadyInPool = true;
                    break;
                }
                if (existing.sectorIndex == info.sector && info.level < existing.level) {
                    suppressed = true;
                }
            }
            if (!alreadyInPool && !suppressed) {
                BATCHED_POOL.add(new BatchedIndicator(info.uuid, info.level, info.angle, info.sector, playerTicks));
            }
        }

        boolean anyVisible = false;
        boolean anyFrame = false;
        Iterator<BatchedIndicator> it = BATCHED_POOL.iterator();
        while (it.hasNext()) {
            BatchedIndicator data = it.next();
            float unfoldProgress;
            boolean removeNow = false;
            if (data.disappearing) {
                float ticksGone = playerTicks - data.outAnimTick + partialTick;
                unfoldProgress = Math.max(0.0F, 1.0F - (ticksGone / 10.0F));
                unfoldProgress = unfoldProgress * unfoldProgress;
                if (unfoldProgress <= 0.01F || AlertIndicatorOverlay.FULL_AWARENESS_TICKS.containsKey(data.uuid)) {
                    removeNow = true;
                }
            } else {
                float ticksAlive = playerTicks - data.joinedTick + partialTick;
                unfoldProgress = Math.min(1.0F, ticksAlive / 10.0F);
                unfoldProgress = 1.0F - (1.0F - unfoldProgress) * (1.0F - unfoldProgress);
            }
            if (removeNow) {
                it.remove();
            } else {
                data.cachedUnfold = unfoldProgress;
                if (unfoldProgress > 0.01F) {
                    anyVisible = true;
                    if (data.level < 100.0F) {
                        anyFrame = true;
                    }
                }
            }
        }

        if (!anyVisible) return;

        int radius = ClientConfigs.ALERT_INDICATOR.radius.getAsInt();
        int imgSize = 64;
        float centerX = graphics.guiWidth() / 2.0F;
        float centerY = graphics.guiHeight() / 2.0F;
        Matrix4f basePose = graphics.pose().last().pose();

        // Batch 1: ALL ALERT_INDICATOR quads across all mobs in 1 draw call
        BufferBuilder indBb = HudBatchRenderer.beginTexturedColorQuads();
        for (int idx = 0; idx < BATCHED_POOL.size(); idx++) {
            BatchedIndicator data = BATCHED_POOL.get(idx);
            float unfold = data.cachedUnfold;
            if (unfold <= 0.01F) continue;

            buildIndicatorMatrix(WORK_MATRIX, basePose, centerX, centerY, data.angle);

            if (data.level < 50.0F) {
                addIndicatorArc(indBb, WORK_MATRIX, radius, imgSize, 62, unfold, 0, 0, 0, 128, 0.0F);
                float actualFill = Math.min(data.level / 50.0F, unfold);
                addIndicatorArc(indBb, WORK_MATRIX, radius, imgSize, 62, actualFill, 255, 255, 255, 230, 0.01F);
            } else if (data.level < 100.0F) {
                addIndicatorArc(indBb, WORK_MATRIX, radius, imgSize, 62, unfold, 255, 255, 255, 230, 0.0F);
                float actualFill = Math.min((data.level - 50.0F) / 50.0F, unfold);
                addIndicatorArc(indBb, WORK_MATRIX, radius, imgSize, 62, actualFill, 255, 204, 0, 230, 0.01F);
            } else {
                int startTick = AlertIndicatorOverlay.FULL_AWARENESS_TICKS.getOrDefault(data.uuid, playerTicks);
                float ticksSinceFull = playerTicks - startTick + partialTick;
                if (ticksSinceFull <= 15.0F) {
                    float progress = Math.max(0.0F, ticksSinceFull / 15.0F);
                    float easeOut = 1.0F - (progress * progress);
                    int coreAlpha = HudBatchRenderer.toByte(easeOut);
                    addIndicatorArc(indBb, WORK_MATRIX, radius, imgSize, 62, 1.0F, 255, 0, 0, coreAlpha, 0.0F);

                    float spread = progress * 15.0F;
                    int glowAlpha = HudBatchRenderer.toByte(easeOut * 0.15F);
                    if (spread > 0.0F && glowAlpha > 0) {
                        float glowScale = 1.0F + (progress * 0.3F);
                        for (int i = 0; i < 8; i++) {
                            float offsetX = GLOW_COS[i] * spread;
                            float offsetY = GLOW_SIN[i] * spread;
                            GLOW_MATRIX.set(WORK_MATRIX)
                                    .translate(offsetX, offsetY, 0.0F)
                                    .translate(0.0F, -radius, 0.0F)
                                    .scale(glowScale, glowScale, 1.0F)
                                    .translate(0.0F, radius, 0.0F);
                            addIndicatorArc(indBb, GLOW_MATRIX, radius, imgSize, 62, 1.0F, 255, 0, 0, glowAlpha, 0.01F + i * 0.001F);
                        }
                    }
                }
            }
        }
        HudBatchRenderer.finishTexturedColorQuads(indBb, TEX_INDICATOR);

        // Batch 2: ALL ALERT_INDICATOR_FRAME quads across all mobs in 1 draw call
        if (anyFrame) {
            BufferBuilder frameBb = HudBatchRenderer.beginTexturedColorQuads();
            for (int idx = 0; idx < BATCHED_POOL.size(); idx++) {
                BatchedIndicator data = BATCHED_POOL.get(idx);
                if (data.cachedUnfold <= 0.01F || data.level >= 100.0F) continue;
                buildIndicatorMatrix(WORK_MATRIX, basePose, centerX, centerY, data.angle);
                addIndicatorArc(frameBb, WORK_MATRIX, radius, imgSize, 64, data.cachedUnfold, 128, 128, 128, 51, 0.02F);
            }
            HudBatchRenderer.finishTexturedColorQuads(frameBb, TEX_INDICATOR_FRAME);
        }
    }

    private static void buildIndicatorMatrix(Matrix4f out, Matrix4f basePose, float centerX, float centerY, float angleDeg) {
        out.set(basePose)
                .translate(centerX, centerY, 0.0F)
                .rotateZ((float) Math.toRadians(angleDeg))
                .scale(0.7F, 0.7F, 1.0F);
    }

    private static void addIndicatorArc(
            BufferBuilder bb,
            Matrix4f mat,
            int radius,
            int imgSize,
            int maxW,
            float levelPercent,
            int r,
            int g,
            int b,
            int a,
            float zOffset
    ) {
        int currentW = Math.max(0, ((int) (maxW * levelPercent)) & ~1);
        if (currentW == 0 || a <= 0) return;
        int uOffset = (imgSize / 2) - (currentW / 2);
        int drawX = -currentW / 2;
        int drawY = -radius - imgSize / 2;
        HudBatchRenderer.addTexturedQuad(bb, mat, drawX, drawY, currentW, imgSize, zOffset, uOffset, 0, currentW, imgSize, imgSize, imgSize, r, g, b, a);
    }
}
