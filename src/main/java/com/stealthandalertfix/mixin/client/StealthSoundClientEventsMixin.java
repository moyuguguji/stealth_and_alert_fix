package com.stealthandalertfix.mixin.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.rev.stealthandalert.StealthAndAlert;
import net.rev.stealthandalert.event.StealthSoundClientEvents;
import net.rev.stealthandalert.network.C2SBreakPacket;
import net.rev.stealthandalert.network.C2SSpeedPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.reflect.Field;

/**
 * 1. Fixes reflection cache bug in StealthSoundClientEvents#onPlayerBreak where destroyBlockPosField
 *    was reset to null every single tick.
 * 2. Deduplicates stationary zero-speed C2SSpeedPacket spam and clears stale speed when airborne.
 */
@Mixin(StealthSoundClientEvents.class)
public abstract class StealthSoundClientEventsMixin {
    @Shadow
    private static Field destroyBlockPosField;

    @Unique
    private static boolean stealthFix$lastWasZero = false;

    @Unique
    private static boolean stealthFix$fieldLookupFailed = false;

    @Inject(method = "onPlayerWalkOrSwim", at = @At("HEAD"), cancellable = true)
    private static void optimizedSpeedPacket(PlayerTickEvent.Post event, CallbackInfo ci) {
        ci.cancel();
        if (!(event.getEntity() instanceof LocalPlayer player)) return;
        if (player.isCreative() || player.isSpectator()) return;

        double realMoveX = player.getX() - player.xo;
        double realMoveY = player.getY() - player.yo;
        double realMoveZ = player.getZ() - player.zo;

        double speedPerSecond;
        if (player.isInWater() || player.isFallFlying()) {
            speedPerSecond = Math.sqrt(realMoveX * realMoveX + realMoveY * realMoveY + realMoveZ * realMoveZ) * 20.0D;
        } else if (player.onGround()) {
            speedPerSecond = Math.sqrt(realMoveX * realMoveX + realMoveZ * realMoveZ) * 20.0D;
        } else {
            // Reset server-side speed once when jumping into the air so SpeedHandler doesn't retain stale sprint speed
            speedPerSecond = 0.0D;
        }

        boolean isZero = speedPerSecond < 1.0E-4D;
        if (isZero) {
            if (stealthFix$lastWasZero) {
                return;
            }
            stealthFix$lastWasZero = true;
            PacketDistributor.sendToServer(new C2SSpeedPacket(0.0D));
        } else {
            stealthFix$lastWasZero = false;
            PacketDistributor.sendToServer(new C2SSpeedPacket(speedPerSecond));
        }
    }

    @Inject(method = "onPlayerBreak", at = @At("HEAD"), cancellable = true)
    private static void cachedBreakPosPacket(ClientTickEvent.Post event, CallbackInfo ci) {
        ci.cancel();
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.gameMode == null) return;
        if (mc.player.isCreative() || mc.player.isSpectator()) return;
        if (!mc.gameMode.isDestroying() || stealthFix$fieldLookupFailed) return;

        try {
            if (destroyBlockPosField == null) {
                destroyBlockPosField = MultiPlayerGameMode.class.getDeclaredField("destroyBlockPos");
                destroyBlockPosField.setAccessible(true);
            }
            BlockPos pos = (BlockPos) destroyBlockPosField.get(mc.gameMode);
            if (pos != null) {
                PacketDistributor.sendToServer(new C2SBreakPacket(pos));
            }
        } catch (Exception e) {
            stealthFix$fieldLookupFailed = true;
            StealthAndAlert.LOGGER.warn("[stealth_and_alert_fix] Could not access destroyBlockPos", e);
        }
    }
}
