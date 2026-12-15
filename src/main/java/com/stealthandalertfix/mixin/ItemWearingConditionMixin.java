package com.stealthandalertfix.mixin;

import com.google.gson.JsonElement;
import com.stealthandalertfix.perf.ConditionParseCache;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.rev.stealthandalert.common.alert.condition.IAlertCondition;
import net.rev.stealthandalert.common.alert.condition.ItemWearingCondition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.Map;

/**
 * Caches parsed item types/tags to avoid per-tick ResourceLocation parsing & TagKey creation.
 */
@Mixin(ItemWearingCondition.class)
public abstract class ItemWearingConditionMixin implements IAlertCondition {
    @Inject(method = "test", at = @At("HEAD"), cancellable = true)
    private void optimizedItemWearingCheck(Mob mob, Player player, Map<String, JsonElement> params, CallbackInfoReturnable<Boolean> cir) {
        List<String> items = getStringList(params, "items");
        if (items.isEmpty()) {
            cir.setReturnValue(true);
            return;
        }
        ConditionParseCache.ItemFilter filter = ConditionParseCache.getItemFilter(items);
        for (ItemStack stack : player.getArmorSlots()) {
            if (!stack.isEmpty() && filter.matches(stack)) {
                cir.setReturnValue(false);
                return;
            }
        }
        cir.setReturnValue(true);
    }
}
