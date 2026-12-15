package com.stealthandalertfix.client;

import com.stealthandalertfix.StealthAndAlertFix;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.rev.stealthandalert.client.camera.CameraShakeManager;
import net.rev.stealthandalert.client.gui.overlay.SoundWaveOverlay;
import net.rev.stealthandalert.client.renderer.AlertSymbolRenderer;
import net.rev.stealthandalert.client.renderer.ClientMarkManager;
import net.rev.stealthandalert.common.animation.AssassinationManager;
import net.rev.stealthandalert.config.ClientConfigs;
import net.rev.stealthandalert.datagen.LangKeys;
import net.rev.stealthandalert.event.AssassinationClientEvents;

import java.lang.reflect.Field;
import java.util.Collection;
import java.util.Map;

/**
 * Pure client-side helper isolated from common classes to prevent dedicated server classloading crashes.
 */
public final class ClientFixHelper {
    private ClientFixHelper() {
    }

    public static void toggleDebugMode(Player player) {
        boolean currentDebug = ClientConfigs.DEBUG_MODE.enable.get();
        boolean newDebug = !currentDebug;
        ClientConfigs.DEBUG_MODE.enable.set(newDebug);
        ClientConfigs.DEBUG_MODE.enable.save();
        String status = newDebug ? LangKeys.DEBUG_MODE_ON : LangKeys.DEBUG_MODE_OFF;
        player.displayClientMessage(Component.translatable(status), true);
    }

    public static void clearMarksIfDisabled() {
        ClientMarkManager.clear();
    }

    public static void receiveSoundWave(double volume) {
        SoundWaveOverlay.receiveRawSound(volume);
    }

    public static void clearAllClientCaches() {
        // Clear AlertSymbolRenderer queues & LAST_SEEN_TICKS to prevent ClientLevel/Mob memory leaks
        clearStaticCollection(AlertSymbolRenderer.class, "RENDER_QUEUE");
        clearStaticMap(AlertSymbolRenderer.class, "LAST_SEEN_TICKS");

        // Clear AssassinationClientEvents rotation & camera caches
        clearStaticMap(AssassinationClientEvents.class, "backupMap");
        clearStaticMap(AssassinationClientEvents.class, "renderYawMap");
        clearStaticMap(AssassinationClientEvents.class, "renderPitchMap");
        clearStaticMap(AssassinationClientEvents.class, "lastCameraYawMap");
        clearStaticMap(AssassinationClientEvents.class, "lastCameraPitchMap");

        // Clear active client assassination sessions
        clearStaticCollection(AssassinationManager.class, "CLIENT_SESSIONS");
        BatchedAlertIndicatorRenderer.clear();

        // Reset camera shake state
        resetCameraShake();
    }

    public static void resetCameraShake() {
        try {
            Field ticks = CameraShakeManager.class.getDeclaredField("shakeTicksRemaining");
            ticks.setAccessible(true);
            ticks.setInt(null, 0);
        } catch (Throwable ignored) {
        }
        CameraShakeManager.lastYawOffset = 0F;
        CameraShakeManager.targetYawOffset = 0F;
        CameraShakeManager.lastPitchOffset = 0F;
        CameraShakeManager.targetPitchOffset = 0F;
        CameraShakeManager.lastXOffset = 0F;
        CameraShakeManager.targetXOffset = 0F;
        CameraShakeManager.lastYOffset = 0F;
        CameraShakeManager.targetYOffset = 0F;
        CameraShakeManager.lastZOffset = 0F;
        CameraShakeManager.targetZOffset = 0F;
    }

    public static boolean isOnClientLevel(Object level) {
        Minecraft mc = Minecraft.getInstance();
        return mc.level != null && mc.level == level;
    }

    private static void clearStaticMap(Class<?> clazz, String fieldName) {
        try {
            Field f = clazz.getDeclaredField(fieldName);
            f.setAccessible(true);
            if (f.get(null) instanceof Map<?, ?> map) {
                map.clear();
            }
        } catch (Throwable t) {
            StealthAndAlertFix.LOGGER.debug("Could not clear static map {}.{}: {}", clazz.getSimpleName(), fieldName, t.toString());
        }
    }

    private static void clearStaticCollection(Class<?> clazz, String fieldName) {
        try {
            Field f = clazz.getDeclaredField(fieldName);
            f.setAccessible(true);
            if (f.get(null) instanceof Collection<?> col) {
                col.clear();
            }
        } catch (Throwable t) {
            StealthAndAlertFix.LOGGER.debug("Could not clear static collection {}.{}: {}", clazz.getSimpleName(), fieldName, t.toString());
        }
    }
}
