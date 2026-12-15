package com.stealthandalertfix.mixin;

import net.minecraft.tags.DamageTypeTags;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.rev.stealthandalert.event.AssassinationServerEvents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Allows /kill and void damage (BYPASSES_INVULNERABILITY) to still affect assassinating players.
 */
@Mixin(AssassinationServerEvents.class)
public abstract class AssassinationServerEventsMixin {
    @Inject(method = "onPlayerDamage", at = @At("HEAD"), cancellable = true)
    private static void allowBypassInvulnerabilityDamage(LivingIncomingDamageEvent event, CallbackInfo ci) {
        if (event.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            ci.cancel();
        }
    }
}
