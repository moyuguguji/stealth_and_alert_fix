package com.stealthandalertfix.network;

import com.stealthandalertfix.StealthAndAlertFix;
import com.stealthandalertfix.client.S2CPlayerCrawlSyncClientHandler;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

@EventBusSubscriber(modid = StealthAndAlertFix.MOD_ID)
public final class FixNetworkHandler {
    private FixNetworkHandler() {
    }

    @SubscribeEvent
    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(StealthAndAlertFix.MOD_ID).optional();
        registrar.playToClient(
                S2CPlayerCrawlSyncPacket.TYPE,
                S2CPlayerCrawlSyncPacket.STREAM_CODEC,
                (payload, context) -> {
                    if (FMLEnvironment.dist.isClient()) {
                        S2CPlayerCrawlSyncClientHandler.handle(payload, context);
                    }
                }
        );
    }
}
