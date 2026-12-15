package com.stealthandalertfix.mixin.compat;

import net.rev.stealthandalert.compat.jade.JadeCompat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import snownee.jade.api.ui.TooltipRect;
import snownee.jade.overlay.OverlayRenderer;

/**
 * Adds null guards around Jade's internal OverlayRenderer.rect to prevent render-thread NPEs.
 */
@Mixin(JadeCompat.class)
public abstract class JadeCompatMixin {
    @Inject(method = "getJadeOverlayBottomY", at = @At("HEAD"), cancellable = true)
    private static void safeGetJadeOverlayBottomY(CallbackInfoReturnable<Integer> cir) {
        TooltipRect rect = OverlayRenderer.rect;
        if (rect == null || rect.rect == null) {
            cir.setReturnValue(0);
            return;
        }
        cir.setReturnValue(rect.rect.getHeight() + rect.rect.getY());
    }
}
