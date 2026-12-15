package com.stealthandalertfix.mixin;

import com.stealthandalertfix.network.S2CPlayerCrawlSyncPacket;
import com.stealthandalertfix.perf.AlertSyncCache;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.rev.stealthandalert.attachment.AlertData;
import net.rev.stealthandalert.attachment.ModAttachments;
import net.rev.stealthandalert.event.StealthEvents;
import net.rev.stealthandalert.network.S2CAlertDataPacket;
import net.rev.stealthandalert.network.S2CCrawlPacket;
import net.rev.stealthandalert.util.ModTags;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1. Fixes onMobTarget allowing target switches to hidden/untracked detectable players while fighting another player,
 *    and adds missing client-side guard before ServerLevel cast.
 * 2. Fixes onSeekersHurt & onProtectedHurt sending stale AlertData returned by setData().
 * 3. Dirty-checks S2CCrawlPacket in onPlayerTick and broadcasts S2CPlayerCrawlSyncPacket to tracking players.
 */
@Mixin(StealthEvents.class)
public abstract class StealthEventsMixin {
    @Inject(method = "onMobTarget", at = @At("HEAD"), cancellable = true)
    private static void fixOnMobTarget(LivingChangeTargetEvent event, CallbackInfo ci) {
        ci.cancel();
        LivingEntity target = event.getNewAboutToBeSetTarget();
        if (target == null) return;
        if (target instanceof Player player && (player.isCreative() || player.isSpectator())) return;

        if (!(event.getEntity() instanceof Mob mob)) return;
        if (mob.level().isClientSide()) return;
        if (!mob.getType().is(ModTags.Entities.SEEKERS)) return;

        AlertData data = mob.getData(ModAttachments.ALERT_DATA);
        boolean targetIsDetectable = target.getType().is(ModTags.Entities.DETECTABLE);

        if (data.primaryTarget().isEmpty()) {
            if (targetIsDetectable) {
                event.setCanceled(true);
            }
            return;
        }

        java.util.UUID primaryUuid = data.primaryTarget().get();
        if (!target.getUUID().equals(primaryUuid)) {
            if (data.state() == AlertData.FIGHTING
                    && data.targetStates().getOrDefault(primaryUuid, AlertData.UNTRACKED) == AlertData.TRACKING) {
                if (mob.level() instanceof ServerLevel serverLevel) {
                    Entity primaryEntity = serverLevel.getEntity(primaryUuid);
                    if (primaryEntity instanceof LivingEntity primaryLiving && primaryLiving.isAlive()) {
                        if (targetIsDetectable) {
                            // Never allow switching to a non-primary hidden/untracked player
                            event.setNewAboutToBeSetTarget(primaryLiving);
                        }
                        return;
                    }
                }
            }
            if (targetIsDetectable) {
                event.setCanceled(true);
            }
            return;
        }

        if (!targetIsDetectable) return;
        int pState = data.targetStates().getOrDefault(target.getUUID(), AlertData.UNTRACKED);
        if (data.state() < AlertData.FIGHTING || pState < AlertData.TRACKING) {
            event.setCanceled(true);
        }
    }

    @Redirect(
            method = "onSeekersHurt",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/neoforged/neoforge/network/PacketDistributor;sendToPlayersTrackingEntity(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;[Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;)V"
            )
    )
    private static void sendFreshAlertDataOnSeekerHurt(Entity entity, CustomPacketPayload payload, CustomPacketPayload... others) {
        AlertData fresh = entity.getData(ModAttachments.ALERT_DATA);
        AlertSyncCache.forceRecordAlertSync(entity.getUUID(), fresh, entity.level().getGameTime());
        PacketDistributor.sendToPlayersTrackingEntity(entity, new S2CAlertDataPacket(entity.getId(), fresh));
    }

    @Redirect(
            method = "onProtectedHurt",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/neoforged/neoforge/network/PacketDistributor;sendToPlayersTrackingEntity(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;[Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;)V"
            )
    )
    private static void sendFreshAlertDataOnProtectedHurt(Entity entity, CustomPacketPayload payload, CustomPacketPayload... others) {
        AlertData fresh = entity.getData(ModAttachments.ALERT_DATA);
        AlertSyncCache.forceRecordAlertSync(entity.getUUID(), fresh, entity.level().getGameTime());
        PacketDistributor.sendToPlayersTrackingEntity(entity, new S2CAlertDataPacket(entity.getId(), fresh));
    }

    @Redirect(
            method = "onPlayerTick",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/neoforged/neoforge/network/PacketDistributor;sendToPlayer(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;[Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;)V"
            )
    )
    private static void syncCrawlOnlyOnChangeAndBroadcast(ServerPlayer player, CustomPacketPayload payload, CustomPacketPayload... others) {
        if (payload instanceof S2CCrawlPacket crawlPacket) {
            boolean crawling = crawlPacket.isCrawling();
            if (AlertSyncCache.shouldSyncCrawl(player.getUUID(), crawling)) {
                PacketDistributor.sendToPlayer(player, crawlPacket);
                PacketDistributor.sendToPlayersTrackingEntity(player, new S2CPlayerCrawlSyncPacket(player.getId(), crawling));
            }
            return;
        }
        PacketDistributor.sendToPlayer(player, payload, others);
    }
}
