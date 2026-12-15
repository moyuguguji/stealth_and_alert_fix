package com.stealthandalertfix.mixin;

import net.rev.stealthandalert.common.animation.script.trident.TridentImpaleScript;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Matches assassinate_trident.json single-hand animation length (1.0s = 20 ticks, swapped with dual in base mod).
 */
@Mixin(TridentImpaleScript.class)
public abstract class TridentImpaleScriptMixin {
    @Inject(method = "getTotalTicks", at = @At("HEAD"), cancellable = true)
    private void fixSingleTridentTicks(CallbackInfoReturnable<Long> cir) {
        cir.setReturnValue(20L);
    }
}
