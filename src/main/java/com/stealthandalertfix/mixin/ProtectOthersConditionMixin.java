package com.stealthandalertfix.mixin;

import com.google.gson.JsonElement;
import com.stealthandalertfix.perf.ConditionParseCache;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.rev.stealthandalert.attachment.AlertData;
import net.rev.stealthandalert.attachment.ModAttachments;
import net.rev.stealthandalert.common.alert.condition.IAlertCondition;
import net.rev.stealthandalert.common.alert.condition.ProtectOthersCondition;
import net.rev.stealthandalert.util.ModTags;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 1. Caches parsed entity types/tags instead of allocating HashSets & parsing ResourceLocations every tick.
 * 2. Prevents missing modded entity IDs from silently falling back to minecraft:pig.
 * 3. Fixes lastTime == -1 false positive during the first 19 ticks of a new world.
 */
@Mixin(ProtectOthersCondition.class)
public abstract class ProtectOthersConditionMixin implements IAlertCondition {
    @Inject(method = "test", at = @At("HEAD"), cancellable = true)
    private void optimizedAndSafeProtectOthers(Mob mob, Player player, Map<String, JsonElement> params, CallbackInfoReturnable<Boolean> cir) {
        double horiz = getDouble(params, "horizontal_range", 16.0);
        double vert = getDouble(params, "vertical_range", 10.0);
        List<String> relatableList = getStringList(params, "entities");
        if (relatableList.isEmpty()) {
            cir.setReturnValue(false);
            return;
        }

        ConditionParseCache.EntityFilter filter = ConditionParseCache.getEntityFilter(relatableList);
        List<Mob> neighbors = mob.level().getEntitiesOfClass(
                Mob.class,
                mob.getBoundingBox().inflate(horiz, vert, horiz),
                m -> m != mob
                        && (m.getType().is(ModTags.Entities.SEEKERS) || m.getType().is(ModTags.Entities.PROTECTED))
                        && filter.matches(m.getType())
        );

        long gameTime = mob.level().getGameTime();
        UUID playerUuid = player.getUUID();
        for (Mob neighbor : neighbors) {
            if (neighbor.getTarget() == player) {
                cir.setReturnValue(true);
                return;
            }
            AlertData neighborData = neighbor.getData(ModAttachments.ALERT_DATA);
            if (neighborData.targetMemoryTicks().getOrDefault(playerUuid, 0) > 0) {
                cir.setReturnValue(true);
                return;
            }
            Map<UUID, Long> map = neighbor.getData(ModAttachments.EVENT_LISTENER_DATA).eventStates().get(ProtectOthersCondition.ID);
            if (map != null) {
                Long lastTime = map.get(playerUuid);
                if (lastTime != null && lastTime > -1L && (gameTime - lastTime) < 20L) {
                    cir.setReturnValue(true);
                    return;
                }
            }
        }
        cir.setReturnValue(false);
    }
}
