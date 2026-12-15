package com.stealthandalertfix.mixin;

import com.google.gson.JsonElement;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.player.Player;
import net.rev.stealthandalert.attachment.AlertData;
import net.rev.stealthandalert.attachment.ModAttachments;
import net.rev.stealthandalert.common.alert.condition.FightForOwnerCondition;
import net.rev.stealthandalert.compat.SupportedMods;
import net.rev.stealthandalert.compat.ironsspellbooks.IronsSpellbooksCompat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;
import java.util.UUID;

/**
 * Fixes guaranteed NullPointerException in FightForOwnerCondition#test when owner's EVENT_LISTENER_DATA
 * has no entry for FightForOwnerCondition.ID yet.
 */
@Mixin(FightForOwnerCondition.class)
public abstract class FightForOwnerConditionMixin {
    @Inject(method = "test", at = @At("HEAD"), cancellable = true)
    private void fixNullEventMap(Mob mob, Player player, Map<String, JsonElement> params, CallbackInfoReturnable<Boolean> cir) {
        Entity owner = null;
        if (SupportedMods.IRONS_SPELLBOOKS.isLoaded()) {
            owner = IronsSpellbooksCompat.getOwner(mob);
        }
        if (mob instanceof OwnableEntity ownable) {
            owner = owner == null ? ownable.getOwner() : owner;
        }
        if (owner == null) {
            cir.setReturnValue(false);
            return;
        }
        if (owner instanceof Player pOwner && pOwner.isAlliedTo(player)) {
            cir.setReturnValue(false);
            return;
        }
        AlertData alertData = owner.getData(ModAttachments.ALERT_DATA);
        boolean hasMemory = alertData.targetMemoryTicks().getOrDefault(player.getUUID(), 0) > 0;
        Map<UUID, Long> map = owner.getData(ModAttachments.EVENT_LISTENER_DATA).eventStates().get(FightForOwnerCondition.ID);
        boolean rememberHurt = false;
        if (map != null) {
            Long lastHurt = map.getOrDefault(player.getUUID(), -1L);
            rememberHurt = lastHurt > -1L && mob.level().getGameTime() - lastHurt < 200L;
        }
        boolean isTarget = owner instanceof Mob ownerMob && ownerMob.getTarget() == player;
        cir.setReturnValue(hasMemory || rememberHurt || isTarget);
    }
}
