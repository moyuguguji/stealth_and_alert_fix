package com.stealthandalertfix.mixin.client;

import com.stealthandalertfix.client.BatchedAlertIndicatorRenderer;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphics;
import net.rev.stealthandalert.client.gui.overlay.AlertIndicatorOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Delegates AlertIndicatorOverlay#render to BatchedAlertIndicatorRenderer (max 2 draw calls total, 0 flushes).
 */
@Mixin(AlertIndicatorOverlay.class)
public abstract class AlertIndicatorOverlayMixin {
    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private static void batchedAlertIndicatorRender(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        ci.cancel();
        BatchedAlertIndicatorRenderer.render(graphics, deltaTracker);
    }
}
