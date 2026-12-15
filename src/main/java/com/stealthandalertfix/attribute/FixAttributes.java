package com.stealthandalertfix.attribute;

import com.stealthandalertfix.StealthAndAlertFix;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.RangedAttribute;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class FixAttributes {
    public static final double DEFAULT_ASSASSINATION_DAMAGE_MULTIPLIER = 2.0D;

    public static final DeferredRegister<Attribute> ATTRIBUTES =
            DeferredRegister.create(Registries.ATTRIBUTE, StealthAndAlertFix.MOD_ID);

    public static final DeferredHolder<Attribute, Attribute> ASSASSINATION_DAMAGE_MULTIPLIER =
            ATTRIBUTES.register("assassination_damage_multiplier", () -> new RangedAttribute(
                    "attribute.name." + StealthAndAlertFix.MOD_ID + ".assassination_damage_multiplier",
                    DEFAULT_ASSASSINATION_DAMAGE_MULTIPLIER,
                    0.0D,
                    1024.0D
            ).setSyncable(true));

    private FixAttributes() {
    }

    public static void register(IEventBus modEventBus) {
        ATTRIBUTES.register(modEventBus);
    }
}
