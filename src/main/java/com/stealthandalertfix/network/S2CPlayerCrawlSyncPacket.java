package com.stealthandalertfix.network;

import com.stealthandalertfix.StealthAndAlertFix;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

/**
 * Broadcasts a player's crawl state to tracking clients so remote players
 * render the prone/crawling pose reliably in multiplayer.
 */
public record S2CPlayerCrawlSyncPacket(int entityId, boolean isCrawling) implements CustomPacketPayload {
    public static final Type<S2CPlayerCrawlSyncPacket> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(StealthAndAlertFix.MOD_ID, "s2c_player_crawl_sync")
    );

    public static final StreamCodec<FriendlyByteBuf, S2CPlayerCrawlSyncPacket> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, S2CPlayerCrawlSyncPacket::entityId,
            ByteBufCodecs.BOOL, S2CPlayerCrawlSyncPacket::isCrawling,
            S2CPlayerCrawlSyncPacket::new
    );

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
