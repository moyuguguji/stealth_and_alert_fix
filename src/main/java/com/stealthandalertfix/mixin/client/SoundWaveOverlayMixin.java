package com.stealthandalertfix.mixin.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.stealthandalertfix.client.HudBatchRenderer;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import net.rev.stealthandalert.client.gui.overlay.SoundWaveOverlay;
import net.rev.stealthandalert.compat.SupportedMods;
import net.rev.stealthandalert.compat.jade.JadeCompat;
import net.rev.stealthandalert.config.ClientConfigs;
import net.rev.stealthandalert.event.ModClientEvents;
import net.rev.stealthandalert.screen.custom.EditHudsScreen;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Eliminates SoundWaveOverlay's massive draw-call bottleneck:
 * - Original code invoked up to 450+ individual GuiGraphics.fill() calls per frame
 *   (each triggering flushIfUnmanaged -> glUseProgram + glBufferData + glDrawElements).
 * - Batches ALL waveform bars and borders into ONE single POSITION_COLOR draw call per frame.
 * - Precomputes all 56 bar sine seeds, frequencies, micro-noise, and envelope curves once at class load.
 * - Also fixes BossBar/Jade config reading (SOUND_WAVE_INDICATOR instead of VISIBILITY_INDICATOR),
 *   scaling offset math, and duplicate rendering during EditHudsScreen.
 */
@Mixin(SoundWaveOverlay.class)
public abstract class SoundWaveOverlayMixin {
    @Unique
    private static final int WAVE_WIDTH = 112;
    @Unique
    private static final int WAVE_HEIGHT = 48;
    @Unique
    private static final int BAR_WIDTH = 1;
    @Unique
    private static final int BAR_GAP = 1;
    @Unique
    private static final int TOTAL_BARS = WAVE_WIDTH / (BAR_WIDTH + BAR_GAP);
    @Unique
    private static final int BASE_COLOR = 0xFFFFFFFF;
    @Unique
    private static final int BORDER_COLOR = 0x337F7F7F;

    @Unique
    private static final double[] RANDOM_SEEDS = new double[TOTAL_BARS];
    @Unique
    private static final double[] LOCAL_FREQUENCIES = new double[TOTAL_BARS];
    @Unique
    private static final double[] MICRO_NOISES = new double[TOTAL_BARS];
    @Unique
    private static final double[] ENVELOPES = new double[TOTAL_BARS];
    @Unique
    private static final int[] DYNAMIC_HEIGHTS = new int[TOTAL_BARS];

    static {
        for (int i = 0; i < TOTAL_BARS; i++) {
            double progress = (double) i / TOTAL_BARS;
            double seed = Math.sin(i * 12.9898D) * 43758.5453D;
            double frac = seed - Math.floor(seed);
            RANDOM_SEEDS[i] = seed;
            LOCAL_FREQUENCIES[i] = frac * 0.15D + 0.9D;
            MICRO_NOISES[i] = frac;
            ENVELOPES[i] = Math.sin(progress * Math.PI) * (WAVE_HEIGHT / 2.0D);
        }
    }

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private static void skipVanillaLayerDuringEditScreen(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (deltaTracker != null && Minecraft.getInstance().screen instanceof EditHudsScreen) {
            ci.cancel();
        }
    }

    @Inject(method = "drawSoundWave", at = @At("HEAD"), cancellable = true)
    private static void batchedDrawSoundWave(GuiGraphics graphics, CallbackInfo ci) {
        ci.cancel();

        double displayAmp = SoundWaveOverlay.renderAmplitude > 0.0D ? SoundWaveOverlay.renderAmplitude : 0.04D;
        int localStartX = -WAVE_WIDTH / 2 + ClientConfigs.SOUND_WAVE_INDICATOR.x.get();
        int middleY = -23 + ClientConfigs.SOUND_WAVE_INDICATOR.y.get();

        if (!(Minecraft.getInstance().screen instanceof EditHudsScreen)) {
            int maxYOffset = 0;
            float scale = Math.max(0.1F, ClientConfigs.SOUND_WAVE_INDICATOR.scale.get().floatValue());
            if (ClientConfigs.SOUND_WAVE_INDICATOR.canOffsetFromBossBar.get() && ModClientEvents.bossbarShown) {
                maxYOffset = ModClientEvents.bossbarHeight - 5;
            }
            if (SupportedMods.JADE.isLoaded() && ClientConfigs.SOUND_WAVE_INDICATOR.canOffsetFromJade.get()) {
                if (JadeCompat.isJadeOverlayVisible()) {
                    maxYOffset = Math.max(maxYOffset, JadeCompat.getJadeOverlayBottomY() + 5);
                }
            }
            if (maxYOffset > 0) {
                middleY += (int) (maxYOffset / scale);
            }
        }

        double time = SoundWaveOverlay.timeTracker;
        boolean lowAmp = displayAmp < 0.25D;
        double fixWeight = lowAmp ? (displayAmp / 0.25D) : 1.0D;

        for (int i = 0; i < TOTAL_BARS; i++) {
            double rawNoise = (Math.sin(time * LOCAL_FREQUENCIES[i] + RANDOM_SEEDS[i]) + 1.0D) * 0.5D;
            double randomHeightFactor = Mth.lerp(0.4D, rawNoise, MICRO_NOISES[i]);
            if (lowAmp) {
                randomHeightFactor = Mth.lerp(fixWeight, 0.65D, randomHeightFactor);
            }
            DYNAMIC_HEIGHTS[i] = (int) (randomHeightFactor * ENVELOPES[i] * displayAmp);
        }

        Matrix4f pose = graphics.pose().last().pose();
        BufferBuilder bb = HudBatchRenderer.beginColorQuads();

        // Center baseline & its 4 border strips
        HudBatchRenderer.addColorRect(bb, pose, localStartX, middleY, localStartX + WAVE_WIDTH, middleY + 1, 0.0F, BASE_COLOR);
        HudBatchRenderer.addColorRect(bb, pose, localStartX, middleY - 1, localStartX + WAVE_WIDTH, middleY, 0.0F, BORDER_COLOR);
        HudBatchRenderer.addColorRect(bb, pose, localStartX, middleY + 1, localStartX + WAVE_WIDTH, middleY + 2, 0.0F, BORDER_COLOR);
        HudBatchRenderer.addColorRect(bb, pose, localStartX - 1, middleY - 1, localStartX, middleY + 2, 0.0F, BORDER_COLOR);

        // All 56 vertical bars & outline borders batched into the same single VBO upload
        for (int i = 0; i < TOTAL_BARS; i++) {
            int dynamicHeight = DYNAMIC_HEIGHTS[i];
            if (dynamicHeight <= 0) continue;

            int top = middleY - dynamicHeight;
            int bottom = (middleY + 1) + dynamicHeight;
            int xPos = localStartX + i * (BAR_WIDTH + BAR_GAP);

            HudBatchRenderer.addColorRect(bb, pose, xPos, top - 1, xPos + BAR_WIDTH, top, 0.0F, BORDER_COLOR);
            HudBatchRenderer.addColorRect(bb, pose, xPos, bottom, xPos + BAR_WIDTH, bottom + 1, 0.0F, BORDER_COLOR);
            HudBatchRenderer.addColorRect(bb, pose, xPos - 1, top - 1, xPos, middleY - 1, 0.0F, BORDER_COLOR);
            HudBatchRenderer.addColorRect(bb, pose, xPos - 1, middleY + 2, xPos, bottom + 1, 0.0F, BORDER_COLOR);

            int nextHeight = (i < TOTAL_BARS - 1) ? DYNAMIC_HEIGHTS[i + 1] : 0;
            if (nextHeight < dynamicHeight) {
                int nextTop = middleY - nextHeight;
                int nextBottom = (middleY + 1) + nextHeight;
                HudBatchRenderer.addColorRect(bb, pose, xPos + BAR_WIDTH, top - 1, xPos + BAR_WIDTH + 1, nextTop - 1, 0.0F, BORDER_COLOR);
                HudBatchRenderer.addColorRect(bb, pose, xPos + BAR_WIDTH, nextBottom + 1, xPos + BAR_WIDTH + 1, bottom + 1, 0.0F, BORDER_COLOR);
            }

            HudBatchRenderer.addColorRect(bb, pose, xPos, top, xPos + BAR_WIDTH, middleY, 0.0F, BASE_COLOR);
            HudBatchRenderer.addColorRect(bb, pose, xPos, middleY + 1, xPos + BAR_WIDTH, bottom, 0.0F, BASE_COLOR);
        }

        int rightEdge = localStartX + WAVE_WIDTH;
        HudBatchRenderer.addColorRect(bb, pose, rightEdge, middleY - 1, rightEdge + 1, middleY + 2, 0.0F, BORDER_COLOR);

        // Single draw call for the entire sound wave HUD
        HudBatchRenderer.finishColorQuads(bb);
    }
}
