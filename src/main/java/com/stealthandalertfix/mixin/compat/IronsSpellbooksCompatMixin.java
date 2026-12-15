package com.stealthandalertfix.mixin.compat;

import com.stealthandalertfix.StealthAndAlertFix;
import net.minecraft.world.entity.Entity;
import net.rev.stealthandalert.compat.ironsspellbooks.IronsSpellbooksCompat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.UUID;

/**
 * Caches SummonManager#summonToOwner reflective Field lookup once instead of reflecting
 * on every render frame in EntityMixin#getTeamColor -> CommonUtils#isPlayerPet.
 */
@Mixin(IronsSpellbooksCompat.class)
public abstract class IronsSpellbooksCompatMixin {
    @Unique
    private static volatile boolean stealthFix$resolved = false;

    @Unique
    private static Object stealthFix$summonManagerInstance = null;

    @Unique
    private static Field stealthFix$summonToOwnerField = null;

    @SuppressWarnings("unchecked")
    @Inject(method = "getOwnerUuid", at = @At("HEAD"), cancellable = true)
    private static void cachedGetOwnerUuid(Entity entity, CallbackInfoReturnable<UUID> cir) {
        if (entity == null) {
            cir.setReturnValue(null);
            return;
        }
        if (!stealthFix$resolved) {
            synchronized (IronsSpellbooksCompat.class) {
                if (!stealthFix$resolved) {
                    try {
                        Class<?> summonManagerClass = Class.forName("io.redspace.ironsspellbooks.capabilities.magic.SummonManager");
                        Field instanceField = summonManagerClass.getField("INSTANCE");
                        stealthFix$summonManagerInstance = instanceField.get(null);
                        Field mapField = summonManagerClass.getDeclaredField("summonToOwner");
                        mapField.setAccessible(true);
                        stealthFix$summonToOwnerField = mapField;
                    } catch (Throwable t) {
                        StealthAndAlertFix.LOGGER.warn("Could not cache Iron's Spellbooks SummonManager#summonToOwner: {}", t.toString());
                    } finally {
                        stealthFix$resolved = true;
                    }
                }
            }
        }

        if (stealthFix$summonToOwnerField == null || stealthFix$summonManagerInstance == null) {
            cir.setReturnValue(null);
            return;
        }
        try {
            Object raw = stealthFix$summonToOwnerField.get(stealthFix$summonManagerInstance);
            if (raw instanceof Map<?, ?> map) {
                Object val = ((Map<UUID, UUID>) map).get(entity.getUUID());
                cir.setReturnValue(val instanceof UUID uuid ? uuid : null);
                return;
            }
        } catch (Throwable ignored) {
        }
        cir.setReturnValue(null);
    }
}
