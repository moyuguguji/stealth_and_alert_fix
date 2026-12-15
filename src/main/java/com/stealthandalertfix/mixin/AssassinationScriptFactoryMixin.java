package com.stealthandalertfix.mixin;

import net.minecraft.resources.ResourceLocation;
import net.rev.stealthandalert.common.animation.AssassinationScript;
import net.rev.stealthandalert.common.animation.AssassinationScriptFactory;
import net.rev.stealthandalert.util.AssassinationHandler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;
import java.util.function.Function;

/**
 * Prevents NullPointerException if an unknown or empty animation ResourceLocation is passed.
 */
@Mixin(AssassinationScriptFactory.class)
public abstract class AssassinationScriptFactoryMixin {
    @Shadow
    @Final
    private static Map<ResourceLocation, Function<AssassinationHandler.AssassinateHand, AssassinationScript>> ANIM_SCRIPTS;

    @Inject(method = "createScript", at = @At("HEAD"), cancellable = true)
    private static void guardMissingScript(
            ResourceLocation animRL,
            AssassinationHandler.AssassinateHand hand,
            CallbackInfoReturnable<AssassinationScript> cir
    ) {
        if (animRL == null || !ANIM_SCRIPTS.containsKey(animRL)) {
            cir.setReturnValue(null);
        }
    }
}
