package com.stealthandalertfix.mixin.compat;

import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.rev.stealthandalert.compat.curios.CuriosCompat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Cancels Stealth-and-Alert's blanket BuiltInRegistries.ITEM ICurio capability registration,
 * which hijacked and broke every other Curios mod's trinkets.
 * Attribute modifiers from curios_assassination_modifier DataMap are instead applied cleanly
 * via CurioAttributeModifierEvent in CuriosFixBridge.
 */
@Mixin(CuriosCompat.class)
public abstract class CuriosCompatMixin {
    @Inject(method = "registerCurios", at = @At("HEAD"), cancellable = true)
    private static void cancelBlanketCurioRegistration(RegisterCapabilitiesEvent event, CallbackInfo ci) {
        ci.cancel();
    }
}
