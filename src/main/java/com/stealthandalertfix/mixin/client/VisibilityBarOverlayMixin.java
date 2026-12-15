package com.stealthandalertfix.mixin.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.stealthandalertfix.client.HudBatchRenderer;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.rev.stealthandalert.StealthAndAlert;
import net.rev.stealthandalert.attribute.ModAttributes;
import net.rev.stealthandalert.client.gui.overlay.VisibilityBarOverlay;
import net.rev.stealthandalert.compat.SupportedMods;
import net.rev.stealthandalert.compat.jade.JadeCompat;
import net.rev.stealthandalert.config.ClientConfigs;
import net.rev.stealthandalert.event.ModClientEvents;
import net.rev.stealthandalert.screen.custom.EditHudsScreen;
import net.rev.stealthandalert.util.StealthUtils;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Optimizes and fixes VisibilityBarOverlay#render:
 * 1. Removes both redundant graphics.flush() calls and batches all 5 VISIBILITY_BAR quads
 *    into a single POSITION_TEX_COLOR draw call (no per-blit shader/buffer churn or setColor calls).
 * 2. Normalizes visibility bar lerp to frame delta (FPS-independent) and fixes pause flicker.
 * 3. Fixes BossBar/Jade offset scaling formula and suppresses duplicate render during EditHudsScreen.
 */
@Mixin(VisibilityBarOverlay.class)
public abstract class VisibilityBarOverlayMixin {
    @Unique
    private static final ResourceLocation TEX_BAR = ResourceLocation.fromNamespaceAndPath(StealthAndAlert.MOD_ID, "textures/gui/visibility_bar.png");
    @Unique
    private static final ResourceLocation TEX_BAR_FRAME = ResourceLocation.fromNamespaceAndPath(StealthAndAlert.MOD_ID, "textures/gui/visibility_bar_frame.png");
    @Unique
    private static final ResourceLocation TEX_EYE = ResourceLocation.fromNamespaceAndPath(StealthAndAlert.MOD_ID, "textures/gui/visibility_eye.png");
    @Unique
    private static final ResourceLocation TEX_EYE_FRAME = ResourceLocation.fromNamespaceAndPath(StealthAndAlert.MOD_ID, "textures/gui/visibility_eye_frame.png");
    @Unique
    private static final ResourceLocation TEX_SLASH = ResourceLocation.fromNamespaceAndPath(StealthAndAlert.MOD_ID, "textures/gui/visibility_slash.png");
    @Unique
    private static final ResourceLocation TEX_SLASH_FRAME = ResourceLocation.fromNamespaceAndPath(StealthAndAlert.MOD_ID, "textures/gui/visibility_slash_frame.png");

    @Unique
    private static long stealthFix$lastRenderMs = 0L;
    @Unique
    private static double stealthFix$lastVisibility = 0.0D;

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private static void batchedVisibilityRender(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        ci.cancel();
        if (deltaTracker != null && Minecraft.getInstance().screen instanceof EditHudsScreen) {
            return;
        }
        if (!ClientConfigs.VISIBILITY_INDICATOR.enable.get()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.player == null || mc.player.isSpectator()) return;

        double visibility;
        if (!mc.isPaused()) {
            visibility = mc.player.getAttributeValue(ModAttributes.VISIBILITY);
            stealthFix$lastVisibility = visibility;

            long now = System.currentTimeMillis();
            if (stealthFix$lastRenderMs == 0L) {
                stealthFix$lastRenderMs = now;
            }
            double deltaFrames = Math.clamp((now - stealthFix$lastRenderMs) / 16.666D, 0.0D, 5.0D);
            stealthFix$lastRenderMs = now;
            double alpha = 1.0D - Math.pow(1.0D - 0.08D, deltaFrames);
            VisibilityBarOverlay.displayedVisibility = Mth.lerp(alpha, VisibilityBarOverlay.displayedVisibility, visibility);
        } else {
            stealthFix$lastRenderMs = System.currentTimeMillis();
            visibility = stealthFix$lastVisibility;
        }

        double displayedVis = VisibilityBarOverlay.displayedVisibility;
        double threshold = StealthUtils.VISIBILITY_THRESHOLD;
        float scale = Math.max(0.1F, ClientConfigs.VISIBILITY_INDICATOR.scale.get().floatValue());

        double centerX = graphics.guiWidth() / 2.0D;
        double centerY = 30.0D;
        int width = 38;
        int imageSize = 128;
        int uOffsetMid = imageSize / 2 - width / 2;
        int x = -width / 2 + ClientConfigs.VISIBILITY_INDICATOR.x.get();
        int y = -imageSize / 2 + 4 + ClientConfigs.VISIBILITY_INDICATOR.y.get();

        if (!(mc.screen instanceof EditHudsScreen)) {
            int maxYOffset = 0;
            if (ClientConfigs.VISIBILITY_INDICATOR.canOffsetFromBossBar.get() && ModClientEvents.bossbarShown) {
                maxYOffset = ModClientEvents.bossbarHeight - 5;
            }
            if (SupportedMods.JADE.isLoaded() && ClientConfigs.VISIBILITY_INDICATOR.canOffsetFromJade.get()) {
                if (JadeCompat.isJadeOverlayVisible()) {
                    maxYOffset = Math.max(maxYOffset, JadeCompat.getJadeOverlayBottomY() + 5);
                }
            }
            if (maxYOffset > 0) {
                y += (int) ((maxYOffset + 10) / scale);
            }
        }

        PoseStack pose = graphics.pose();
        pose.pushPose();
        pose.translate(centerX, centerY, 0.0F);
        pose.scale(scale, scale, 1.0F);
        Matrix4f mat = pose.last().pose();

        if (displayedVis > threshold + 0.01D) {
            int uOffsetLeft = 8;
            int uOffsetRight = 83;
            int currentWidth = (int) (37.0D * Math.clamp(displayedVis - threshold, 0.0D, 1.0D - threshold) / (1.0D - threshold));
            if (visibility >= 0.99D && Math.abs(displayedVis - 1.0D) < 0.02D) {
                currentWidth = 37;
            }

            // Batch all 5 VISIBILITY_BAR quads (middle + 2 dark backdrops + 2 progress bars) into 1 draw call
            BufferBuilder barBb = HudBatchRenderer.beginTexturedColorQuads();
            HudBatchRenderer.addTexturedQuad(barBb, mat, x, y, width, imageSize, 0.0F, uOffsetMid, 0, width, imageSize, imageSize, imageSize, 255, 255, 255, 255);
            HudBatchRenderer.addTexturedQuad(barBb, mat, x - 37, y, 37, imageSize, 0.0F, uOffsetLeft, 0, 37, imageSize, imageSize, imageSize, 0, 0, 0, 128);
            HudBatchRenderer.addTexturedQuad(barBb, mat, x + width, y, 37, imageSize, 0.0F, uOffsetRight, 0, 37, imageSize, imageSize, imageSize, 0, 0, 0, 128);
            if (currentWidth > 0) {
                HudBatchRenderer.addTexturedQuad(barBb, mat, x + width, y, currentWidth, imageSize, 0.1F, uOffsetLeft, 0, currentWidth, imageSize, imageSize, imageSize, 255, 255, 255, 255);
                HudBatchRenderer.addTexturedQuad(barBb, mat, x - currentWidth, y, currentWidth, imageSize, 0.1F, uOffsetRight, 0, currentWidth, imageSize, imageSize, imageSize, 255, 255, 255, 255);
            }
            HudBatchRenderer.finishTexturedColorQuads(barBb, TEX_BAR);

            BufferBuilder barFrameBb = HudBatchRenderer.beginTexturedColorQuads();
            HudBatchRenderer.addTexturedQuad(barFrameBb, mat, x - 38, y, 114, imageSize, 0.1F, uOffsetLeft - 1, 0, 114, imageSize, imageSize, imageSize, 128, 128, 128, 51);
            HudBatchRenderer.finishTexturedColorQuads(barFrameBb, TEX_BAR_FRAME);
        }

        int uOffsetEye = 53;
        BufferBuilder eyeBb = HudBatchRenderer.beginTexturedColorQuads();
        HudBatchRenderer.addTexturedQuad(eyeBb, mat, x + 8, y, 22, imageSize, 0.0F, uOffsetEye, 0, 22, imageSize, imageSize, imageSize, 255, 255, 255, 255);
        HudBatchRenderer.finishTexturedColorQuads(eyeBb, TEX_EYE);

        BufferBuilder eyeFrameBb = HudBatchRenderer.beginTexturedColorQuads();
        HudBatchRenderer.addTexturedQuad(eyeFrameBb, mat, x + 7, y, 24, imageSize, 0.0F, uOffsetEye - 1, 0, 24, imageSize, imageSize, imageSize, 128, 128, 128, 51);
        HudBatchRenderer.finishTexturedColorQuads(eyeFrameBb, TEX_EYE_FRAME);

        if (displayedVis <= threshold + 0.01D) {
            int uOffsetSlash = 57;
            BufferBuilder slashBb = HudBatchRenderer.beginTexturedColorQuads();
            HudBatchRenderer.addTexturedQuad(slashBb, mat, x + 12, y, 14, imageSize, 0.1F, uOffsetSlash, 0, 14, imageSize, imageSize, imageSize, 255, 255, 255, 255);
            HudBatchRenderer.finishTexturedColorQuads(slashBb, TEX_SLASH);

            BufferBuilder slashFrameBb = HudBatchRenderer.beginTexturedColorQuads();
            HudBatchRenderer.addTexturedQuad(slashFrameBb, mat, x + 11, y, 16, imageSize, 0.1F, uOffsetSlash - 1, 0, 16, imageSize, imageSize, imageSize, 128, 128, 128, 51);
            HudBatchRenderer.finishTexturedColorQuads(slashFrameBb, TEX_SLASH_FRAME);
        }

        pose.popPose();
    }
}
