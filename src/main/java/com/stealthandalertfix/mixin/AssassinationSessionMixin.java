package com.stealthandalertfix.mixin;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.network.PacketDistributor;
import net.rev.stealthandalert.attachment.AssassinationData;
import net.rev.stealthandalert.attachment.ModAttachments;
import net.rev.stealthandalert.common.animation.AssassinationScript;
import net.rev.stealthandalert.common.animation.AssassinationSession;
import net.rev.stealthandalert.network.S2CAssassinationPacket;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1. Fixes NullPointerException in abort() when player or target is null.
 * 2. Aborts session if target changes dimension or is teleported far away (> 12 blocks).
 * 3. Scopes end/abort S2CAssassinationPacket broadcast to tracking players instead of whole server.
 */
@Mixin(AssassinationSession.class)
public abstract class AssassinationSessionMixin {
    private static final double MAX_SESSION_DISTANCE_SQR = 144.0D;

    @Shadow
    @Final
    private Player player;

    @Shadow
    @Final
    private LivingEntity target;

    @Shadow
    @Final
    public AssassinationScript script;

    @Shadow
    private boolean isFinished;

    @Shadow
    private void abort() {
    }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void checkCrossDimensionOrTeleportAbort(CallbackInfo ci) {
        if (isFinished) {
            ci.cancel();
            return;
        }
        if (player == null || target == null) {
            abort();
            ci.cancel();
            return;
        }
        if (player.level() != target.level() || (target.isAlive() && player.distanceToSqr(target) > MAX_SESSION_DISTANCE_SQR)) {
            abort();
            ci.cancel();
        }
    }

    @Inject(method = "complete", at = @At("HEAD"), cancellable = true)
    private void scopedComplete(CallbackInfo ci) {
        finishSafely();
        ci.cancel();
    }

    @Inject(method = "abort", at = @At("HEAD"), cancellable = true)
    private void safeAbort(CallbackInfo ci) {
        finishSafely();
        ci.cancel();
    }

    private void finishSafely() {
        if (isFinished) return;
        isFinished = true;
        if (script != null && player != null && target != null) {
            script.onEnd(player, target);
        } else if (target != null && !target.level().isClientSide()) {
            com.stealthandalertfix.assassination.AssassinationEntityStateTracker.restore(target);
            com.stealthandalertfix.assassination.AssassinationLockManager.unlock(target.level(), target.getId());
        }
        if (player == null) return;

        AssassinationData newData = AssassinationData.getDefaultExceptHand(
                player.getData(ModAttachments.ASSASSINATION_DATA),
                player.getUUID()
        );
        if (player.level().isClientSide()) return;
        player.setData(ModAttachments.ASSASSINATION_DATA, newData);
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(player, new S2CAssassinationPacket(newData));
    }
}
