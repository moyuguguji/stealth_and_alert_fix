package com.stealthandalertfix.mixin;

import com.stealthandalertfix.compat.TwilightForestFixCompat;
import net.neoforged.neoforge.event.ItemAttributeModifierEvent;
import net.rev.stealthandalert.attribute.GlobalVisibilityModifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Prevents GlobalVisibilityModifier#onArmorVisibilityAttribute from adding a redundant +0.0
 * visibility modifier when Twilight Forest's Emperor's Cloth is applied to the armor.
 * (All pre-existing visibility modifiers on the item are also stripped at LOWEST priority in FixCommonEvents.)
 */
@Mixin(GlobalVisibilityModifier.class)
public abstract class GlobalVisibilityModifierMixin {
    @Inject(method = "onArmorVisibilityAttribute", at = @At("HEAD"), cancellable = true)
    private static void skipArmorVisibilityWhenEmperorsCloth(ItemAttributeModifierEvent event, CallbackInfo ci) {
        if (TwilightForestFixCompat.hasEmperorsCloth(event.getItemStack())) {
            ci.cancel();
        }
    }
}
