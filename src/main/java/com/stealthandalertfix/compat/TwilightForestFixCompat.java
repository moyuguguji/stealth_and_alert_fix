package com.stealthandalertfix.compat;

import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;

/**
 * Reflection-free, compile-dependency-free compatibility helper for Twilight Forest's
 * Emperor's Cloth (twilightforest:emperors_cloth DataComponent).
 */
public final class TwilightForestFixCompat {
    private static final String TWILIGHT_FOREST_MOD_ID = "twilightforest";
    private static final ResourceLocation EMPERORS_CLOTH_ID =
            ResourceLocation.fromNamespaceAndPath(TWILIGHT_FOREST_MOD_ID, "emperors_cloth");

    private static volatile boolean checked = false;
    private static DataComponentType<?> emperorsClothComponent = null;

    private TwilightForestFixCompat() {
    }

    public static boolean isLoaded() {
        ModList list = ModList.get();
        return list != null && list.isLoaded(TWILIGHT_FOREST_MOD_ID);
    }

    public static boolean hasEmperorsCloth(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        DataComponentType<?> component = getEmperorsClothComponent();
        return component != null && stack.has(component);
    }

    public static DataComponentType<?> getEmperorsClothComponent() {
        if (!checked) {
            synchronized (TwilightForestFixCompat.class) {
                if (!checked) {
                    if (isLoaded() && BuiltInRegistries.DATA_COMPONENT_TYPE.containsKey(EMPERORS_CLOTH_ID)) {
                        emperorsClothComponent = BuiltInRegistries.DATA_COMPONENT_TYPE.get(EMPERORS_CLOTH_ID);
                    }
                    checked = true;
                }
            }
        }
        return emperorsClothComponent;
    }

    public static void resetCache() {
        checked = false;
        emperorsClothComponent = null;
    }
}
