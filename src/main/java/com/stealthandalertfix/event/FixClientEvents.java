package com.stealthandalertfix.event;

import com.stealthandalertfix.StealthAndAlertFix;
import com.stealthandalertfix.client.ClientFixHelper;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

@EventBusSubscriber(modid = StealthAndAlertFix.MOD_ID, value = Dist.CLIENT)
public final class FixClientEvents {
    private FixClientEvents() {
    }

    @SubscribeEvent
    public static void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        ClientFixHelper.clearAllClientCaches();
    }

    @SubscribeEvent
    public static void onClientClone(ClientPlayerNetworkEvent.Clone event) {
        ClientFixHelper.clearAllClientCaches();
    }
}
