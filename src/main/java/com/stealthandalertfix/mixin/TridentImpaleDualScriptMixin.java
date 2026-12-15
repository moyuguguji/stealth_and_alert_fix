package com.stealthandalertfix.mixin;

import net.rev.stealthandalert.common.animation.script.trident.TridentImpaleDualScript;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Matches assassinate_trident.json dual-hand animation length (1.15s = 23 ticks, swapped with single in base mod).
 */
@Mixin(TridentImpaleDualScript.class)
public abstract class TridentImpaleDualScriptMixin {
    @Inject(method = "getTotalTicks", at = @At("HEAD"), cancellable = true)
    private void fixDualTridentTicks(CallbackInfoReturnable<Long> cir) {
        cir.setReturnValue(23L);
    }
}
