package com.stealthandalertfix.mixin;

import com.stealthandalertfix.perf.AlertSyncCache;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.rev.stealthandalert.attachment.AlertSoundData;
import net.rev.stealthandalert.attachment.CrawlData;
import net.rev.stealthandalert.attachment.ModAttachments;
import net.rev.stealthandalert.attribute.ModAttributes;
import net.rev.stealthandalert.event.StealthSoundEvent;
import net.rev.stealthandalert.network.C2SBreakPacket;
import net.rev.stealthandalert.network.C2SCrawlPacket;
import net.rev.stealthandalert.network.C2SSpeedPacket;
import net.rev.stealthandalert.network.NetworkHandler;
import net.rev.stealthandalert.network.S2CSoundPacket;
import net.rev.stealthandalert.util.SpeedHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hardens server-side C2S packet handlers in NetworkHandler:
 * - Validates C2SCrawlPacket against spectator/assassinating state.
 * - Sanitizes & rate-limits C2SSpeedPacket (clamps NaN/Infinity/negative, skips creative/spectator, max 1/tick).
 * - Validates C2SBreakPacket distance (<= 10 blocks), loaded chunk, creative/spectator, and max 1/tick.
 */
@Mixin(NetworkHandler.class)
public abstract class NetworkHandlerMixin {
    private static final double MAX_BREAK_DIST_SQR = 100.0D;

    @Inject(method = "lambda$register$2", at = @At("HEAD"), cancellable = true, require = 0)
    private static void guardC2SCrawl(C2SCrawlPacket payload, IPayloadContext context, CallbackInfo ci) {
        Player player = context.player();
        if (player == null || player.isSpectator() || player.getData(ModAttachments.ASSASSINATION_DATA).isAssassinating()) {
            ci.cancel();
            return;
        }
        player.setData(ModAttachments.CRAWL_DATA, new CrawlData(payload.isCrawling()));
        ci.cancel();
    }

    @Inject(method = "lambda$register$3", at = @At("HEAD"), cancellable = true, require = 0)
    private static void guardC2SSpeed(C2SSpeedPacket payload, IPayloadContext context, CallbackInfo ci) {
        if (!(context.player() instanceof ServerPlayer player)) {
            ci.cancel();
            return;
        }
        double rawSpeed = payload.speed();
        if (!Double.isFinite(rawSpeed) || rawSpeed < 0.0D) {
            ci.cancel();
            return;
        }
        if (player.isCreative() || player.isSpectator()) {
            SpeedHandler.updateSpeed(player.getUUID(), Math.min(rawSpeed, 100.0D));
            ci.cancel();
            return;
        }
        if (!AlertSyncCache.acceptSpeedPacket(player.getUUID(), player.level().getGameTime())) {
            ci.cancel();
        }
    }

    @Inject(method = "lambda$register$4", at = @At("HEAD"), cancellable = true, require = 0)
    private static void guardC2SBreak(C2SBreakPacket payload, IPayloadContext context, CallbackInfo ci) {
        ci.cancel();
        if (!(context.player() instanceof ServerPlayer player)) return;
        if (player.isCreative() || player.isSpectator()) return;
        BlockPos pos = payload.pos();
        if (pos == null || !player.level().isLoaded(pos)) return;
        if (player.distanceToSqr(pos.getX() + 0.5D, pos.getY() + 0.5D, pos.getZ() + 0.5D) > MAX_BREAK_DIST_SQR) return;
        if (!AlertSyncCache.acceptBreakPacket(player.getUUID(), player.level().getGameTime())) return;

        double multiplier = player.getAttributeValue(ModAttributes.SOUND_MULTIPLIER);
        PacketDistributor.sendToPlayer(player, new S2CSoundPacket(36.0D * multiplier));
        if (player.level().getGameTime() % 8 == 0) {
            StealthSoundEvent sEvent = new StealthSoundEvent(
                    StealthSoundEvent.Type.PLAYER_SELF, pos.getCenter(), player, 36.0D, 5.5D, AlertSoundData.LOW
            );
            NetworkHandler.bus.post(sEvent);
        }
    }
}
