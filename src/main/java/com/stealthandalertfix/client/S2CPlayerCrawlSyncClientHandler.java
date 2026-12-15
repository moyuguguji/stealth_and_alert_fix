package com.stealthandalertfix.client;

import com.stealthandalertfix.network.S2CPlayerCrawlSyncPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.rev.stealthandalert.attachment.CrawlData;
import net.rev.stealthandalert.attachment.ModAttachments;

public final class S2CPlayerCrawlSyncClientHandler {
    private S2CPlayerCrawlSyncClientHandler() {
    }

    public static void handle(S2CPlayerCrawlSyncPacket payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null) return;
            Entity entity = mc.level.getEntity(payload.entityId());
            if (entity instanceof Player targetPlayer) {
                targetPlayer.setData(ModAttachments.CRAWL_DATA, new CrawlData(payload.isCrawling()));
                targetPlayer.refreshDimensions();
            }
        });
    }
}
