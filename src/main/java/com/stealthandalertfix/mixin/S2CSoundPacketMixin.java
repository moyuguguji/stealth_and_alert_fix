package com.stealthandalertfix.mixin;

import com.stealthandalertfix.client.ClientFixHelper;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.rev.stealthandalert.network.S2CSoundPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1. Isolates SoundWaveOverlay reference behind ClientFixHelper so dedicated servers cannot load client HUD classes.
 * 2. Eliminates double SOUND_MULTIPLIER multiplication (server already scales volume before sending S2CSoundPacket).
 */
@Mixin(S2CSoundPacket.class)
public abstract class S2CSoundPacketMixin {
    @Inject(method = "handle", at = @At("HEAD"), cancellable = true)
    private static void fixDoubleMultiplierAndClientIsolation(S2CSoundPacket payload, IPayloadContext context, CallbackInfo ci) {
        if (FMLEnvironment.dist.isClient()) {
            context.enqueueWork(() -> ClientFixHelper.receiveSoundWave(payload.volume()));
        }
        ci.cancel();
    }
}
