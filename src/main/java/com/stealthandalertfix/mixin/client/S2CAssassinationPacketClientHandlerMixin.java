package com.stealthandalertfix.mixin.client;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.rev.stealthandalert.attachment.AssassinationData;
import net.rev.stealthandalert.attachment.ModAttachments;
import net.rev.stealthandalert.client.animation.ClientAnimationVisuals;
import net.rev.stealthandalert.client.network.S2CAssassinationPacketClientHandler;
import net.rev.stealthandalert.common.animation.AssassinationManager;
import net.rev.stealthandalert.common.animation.AssassinationScript;
import net.rev.stealthandalert.common.animation.AssassinationScriptFactory;
import net.rev.stealthandalert.common.animation.AssassinationSession;
import net.rev.stealthandalert.common.animation.ModAnimations;
import net.rev.stealthandalert.network.S2CAssassinationPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fixes ClassCastException when entity ID resolves to a non-LivingEntity and prevents leaving
 * stale isAssassinating=true on remote players when the target entity is not yet loaded on the client.
 */
@Mixin(S2CAssassinationPacketClientHandler.class)
public abstract class S2CAssassinationPacketClientHandlerMixin {
    @Inject(method = "handle", at = @At("HEAD"), cancellable = true)
    private static void safeHandleClientAssassination(S2CAssassinationPacket payload, IPayloadContext context, CallbackInfo ci) {
        ci.cancel();
        context.enqueueWork(() -> {
            AssassinationData newData = payload.data();
            if (newData.playerUUID().isEmpty()) return;

            Player player = context.player().level().getPlayerByUUID(newData.playerUUID().get());
            if (player == null) return;

            if (newData.animRL().equals(ModAnimations.EMPTY) || !newData.isAssassinating()) {
                player.setData(ModAttachments.ASSASSINATION_DATA, newData);
                ClientAnimationVisuals.INSTANCE.stopPlayerAnimation(player, newData.animRL());
                return;
            }

            Entity entity = player.level().getEntity(newData.targetId());
            if (!(entity instanceof LivingEntity target)) {
                return;
            }

            AssassinationScript clientScript = AssassinationScriptFactory.createScript(newData.animRL(), newData.hand());
            if (clientScript == null) {
                return;
            }

            player.setData(ModAttachments.ASSASSINATION_DATA, newData);
            AssassinationSession clientSession = new AssassinationSession(player, target, clientScript);
            AssassinationManager.startSession(clientSession);
        });
    }
}
