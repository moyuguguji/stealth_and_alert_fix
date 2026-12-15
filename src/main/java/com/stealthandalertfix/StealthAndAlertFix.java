package com.stealthandalertfix;

import com.mojang.logging.LogUtils;
import com.stealthandalertfix.attribute.FixAttributes;
import com.stealthandalertfix.compat.CuriosFixBridge;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.rev.stealthandalert.event.StealthSoundEventHandler;
import org.slf4j.Logger;

@Mod(StealthAndAlertFix.MOD_ID)
public class StealthAndAlertFix {
    public static final String MOD_ID = "stealth_and_alert_fix";
    public static final Logger LOGGER = LogUtils.getLogger();

    public StealthAndAlertFix(IEventBus modEventBus, ModContainer modContainer) {
        FixAttributes.register(modEventBus);
        modEventBus.addListener(this::onCommonSetup);

        if (ModList.get().isLoaded("curios")) {
            CuriosFixBridge.register();
        }
    }

    private void onCommonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            // StealthAndAlert both annotates StealthSoundEventHandler with @EventBusSubscriber
            // AND manually calls NeoForge.EVENT_BUS.register(StealthSoundEventHandler.class),
            // causing every sound occlusion raymarch to execute twice.
            // Unregister once and re-register once so exactly one subscription remains.
            try {
                NeoForge.EVENT_BUS.unregister(StealthSoundEventHandler.class);
                NeoForge.EVENT_BUS.register(StealthSoundEventHandler.class);
                LOGGER.info("Deduplicated StealthSoundEventHandler registration on NeoForge.EVENT_BUS.");
            } catch (Throwable t) {
                LOGGER.warn("Failed to deduplicate StealthSoundEventHandler: {}", t.toString());
            }
        });
    }
}
