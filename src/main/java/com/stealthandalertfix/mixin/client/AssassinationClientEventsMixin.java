package com.stealthandalertfix.mixin.client;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;
import net.rev.stealthandalert.attribute.GlobalVisibilityModifier;
import net.rev.stealthandalert.datagen.LangKeys;
import net.rev.stealthandalert.event.AssassinationClientEvents;
import net.rev.stealthandalert.util.CommonUtils;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * 1. Allows DeathScreen to open even if a player dies unexpectedly during an assassination.
 * 2. Prevents assassination damage tooltip from disappearing when third-party mods (e.g. Apothic Attributes)
 *    reformat the Attack Damage tooltip line.
 */
@Mixin(AssassinationClientEvents.class)
public abstract class AssassinationClientEventsMixin {
    @Inject(method = "onScreenOpen", at = @At("HEAD"), cancellable = true)
    private static void allowDeathScreen(ScreenEvent.Opening event, CallbackInfo ci) {
        if (event.getNewScreen() instanceof DeathScreen) {
            ci.cancel();
        }
    }

    @Inject(method = "onItemTooltip", at = @At("TAIL"))
    private static void fallbackAssassinationDamageTooltip(ItemTooltipEvent event, CallbackInfo ci) {
        ItemStack stack = event.getItemStack();
        float assassinationDamage = 0.0F;
        for (ItemAttributeModifiers.Entry entry : stack.getAttributeModifiers().modifiers()) {
            if (entry.modifier().is(GlobalVisibilityModifier.WEAPON_ASSASSINATION_ID)) {
                assassinationDamage = (float) entry.modifier().amount();
                break;
            }
        }
        if (assassinationDamage <= 0.0F) return;

        List<Component> tooltip = event.getToolTip();
        Component assassinationTranslation = Component.translatable(LangKeys.TOOLTIP_ASSASSINATION_DAMAGE);
        for (Component line : tooltip) {
            if (line.contains(assassinationTranslation)) {
                return; // Already inserted by base mod
            }
        }

        // Base mod removed the vanilla attribute line but couldn't match Attack Damage text; append fallback cleanly
        String displayAssassination = ItemAttributeModifiers.ATTRIBUTE_MODIFIER_FORMAT.format(assassinationDamage);
        MutableComponent line = Component.literal(" ")
                .append(Component.literal(displayAssassination))
                .append(CommonComponents.SPACE)
                .append(assassinationTranslation)
                .withStyle(ChatFormatting.DARK_GREEN);
        if (event.getFlags().isAdvanced()) {
            float baseDamage = CommonUtils.getWeaponBaseDamage(stack);
            float totalMultiplier = CommonUtils.getAssassinationTotalMultiplier(stack);
            line.append(Component.literal(" ["
                    + ItemAttributeModifiers.ATTRIBUTE_MODIFIER_FORMAT.format(baseDamage)
                    + " * "
                    + ItemAttributeModifiers.ATTRIBUTE_MODIFIER_FORMAT.format(totalMultiplier)
                    + "]").withStyle(ChatFormatting.GRAY));
        }
        tooltip.add(line);
    }
}
