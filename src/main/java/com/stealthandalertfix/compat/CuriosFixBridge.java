package com.stealthandalertfix.compat;

import com.stealthandalertfix.StealthAndAlertFix;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.rev.stealthandalert.attribute.ModAttributes;
import net.rev.stealthandalert.registry.ModDataMaps;
import top.theillusivec4.curios.api.event.CurioAttributeModifierEvent;

/**
 * Replaces Stealth-and-Alert's broken BuiltInRegistries.ITEM blanket ICurio registration
 * with Curios' official CurioAttributeModifierEvent, preserving full compatibility with
 * all third-party Curios mods while honoring the curios_assassination_modifier DataMap.
 * Also strips visibility modifiers on Curios items bearing Twilight Forest's Emperor's Cloth.
 */
public final class CuriosFixBridge {
    private CuriosFixBridge() {
    }

    public static void register() {
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, CuriosFixBridge::onCurioAttributeModifier);
        StealthAndAlertFix.LOGGER.info("Registered non-invasive Curios assassination attribute modifier hook.");
    }

    private static void onCurioAttributeModifier(CurioAttributeModifierEvent event) {
        ItemStack stack = event.getItemStack();
        if (stack.isEmpty()) return;
        if (TwilightForestFixCompat.hasEmperorsCloth(stack)) {
            event.removeAttribute(ModAttributes.VISIBILITY);
        }
        Double modifier = stack.getItemHolder().getData(ModDataMaps.CURIOS_ASSASSINATION_MODIFIER);
        if (modifier != null && modifier != 0.0D) {
            event.addModifier(
                    ModAttributes.ASSASSINATION_DAMAGE,
                    new AttributeModifier(
                            event.getId(),
                            modifier,
                            AttributeModifier.Operation.ADD_MULTIPLIED_BASE
                    )
            );
        }
    }
}
