package com.stealthandalertfix.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.rev.stealthandalert.attachment.AlertSoundData;
import net.rev.stealthandalert.event.StealthSoundEvent;
import net.rev.stealthandalert.event.StealthSoundEvents;
import net.rev.stealthandalert.network.S2CSoundPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fixes StealthSoundEvents bugs & performance hotspots:
 * 1. Disables broken onPlayerFall (replaced by LivingFallEvent in FixCommonEvents).
 * 2. Throttles onPlayerEatOrDrink from every tick (20/s) to every 4 ticks and skips creative/spectator.
 * 3. Fixes EnderChest open/close detection (EnderChestBlockEntity does not extend ChestBlockEntity) and
 *    skips offhand duplicate RightClickBlock firing.
 */
@Mixin(StealthSoundEvents.class)
public abstract class StealthSoundEventsMixin {
    @Inject(method = "onPlayerFall", at = @At("HEAD"), cancellable = true)
    private static void disableBrokenTickFallCheck(PlayerTickEvent.Post event, CallbackInfo ci) {
        ci.cancel();
    }

    @Inject(method = "onPlayerEatOrDrink", at = @At("HEAD"), cancellable = true)
    private static void throttleEatingSound(LivingEntityUseItemEvent.Tick event, CallbackInfo ci) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            ci.cancel();
            return;
        }
        if (player.isCreative() || player.isSpectator() || (player.tickCount % 4 != 0)) {
            ci.cancel();
        }
    }

    @Inject(method = "onPlayerOpen", at = @At("HEAD"), cancellable = true)
    private static void fixEnderChestAndHandCheck(PlayerInteractEvent.RightClickBlock event, CallbackInfo ci) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        if (player.isCreative() || player.isSpectator() || event.getHand() != InteractionHand.MAIN_HAND) {
            ci.cancel();
            return;
        }
        if (!player.isShiftKeyDown() || event.getItemStack().isEmpty()) {
            Level level = player.level();
            BlockPos pos = event.getPos();
            BlockState state = level.getBlockState(pos);
            if (state.is(Blocks.ENDER_CHEST)) {
                if (level.getBlockEntity(pos) instanceof EnderChestBlockEntity entity) {
                    if (!ChestBlock.isChestBlockedAt(level, pos)) {
                        StealthSoundEvents.activeContainers.put(player.getUUID(), new StealthSoundEvents.OpenedContainerInfo(pos, entity));
                        StealthSoundEvent sEvent = new StealthSoundEvent(
                                StealthSoundEvent.Type.PLAYER_SELF, pos.getCenter(), player, 36.0, 5.0, AlertSoundData.LOW
                        );
                        StealthSoundEvents.bus.post(sEvent);
                        PacketDistributor.sendToPlayer(player, new S2CSoundPacket(sEvent.volume));
                    }
                }
                ci.cancel();
            }
        }
    }

    @Inject(method = "onPlayerClose", at = @At("HEAD"), cancellable = true)
    private static void fixContainerCloseIncludingEnderChest(PlayerContainerEvent.Close event, CallbackInfo ci) {
        ci.cancel();
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        StealthSoundEvents.OpenedContainerInfo info = StealthSoundEvents.activeContainers.remove(player.getUUID());
        if (info == null || player.isCreative() || player.isSpectator()) return;
        if (!player.level().isLoaded(info.pos())) return;

        BlockEntity current = player.level().getBlockEntity(info.pos());
        if (current == null || current != info.blockEntity()) return;

        if (current instanceof ChestBlockEntity || current instanceof EnderChestBlockEntity) {
            StealthSoundEvent sEvent = new StealthSoundEvent(
                    StealthSoundEvent.Type.PLAYER_SELF, info.pos().getCenter(), player, 34.0, 5.0, AlertSoundData.LOW
            );
            StealthSoundEvents.bus.post(sEvent);
            PacketDistributor.sendToPlayer(player, new S2CSoundPacket(sEvent.volume));
        } else if (current instanceof BarrelBlockEntity) {
            StealthSoundEvent sEvent = new StealthSoundEvent(
                    StealthSoundEvent.Type.PLAYER_SELF, info.pos().getCenter(), player, 34.0, 4.0, AlertSoundData.LOW
            );
            StealthSoundEvents.bus.post(sEvent);
            PacketDistributor.sendToPlayer(player, new S2CSoundPacket(sEvent.volume));
        }
    }
}
