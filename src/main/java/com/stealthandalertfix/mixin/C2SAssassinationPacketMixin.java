package com.stealthandalertfix.mixin;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.rev.stealthandalert.attachment.AssassinationData;
import net.rev.stealthandalert.attachment.ModAttachments;
import net.rev.stealthandalert.common.animation.AssassinationManager;
import net.rev.stealthandalert.common.animation.AssassinationScript;
import net.rev.stealthandalert.common.animation.AssassinationScriptFactory;
import net.rev.stealthandalert.common.animation.AssassinationSession;
import net.rev.stealthandalert.common.assassination.AssassinationContext;
import net.rev.stealthandalert.common.assassination.AssassinationDataRegistry;
import net.rev.stealthandalert.common.assassination.AssassinationRegistry;
import net.rev.stealthandalert.config.CommonConfigs;
import net.rev.stealthandalert.config.EntityAlertConditionConfigLoader;
import net.rev.stealthandalert.config.EntityAlertConditionSettings;
import net.rev.stealthandalert.damagetype.AssassinationDamageSource;
import net.rev.stealthandalert.datagen.LangKeys;
import net.rev.stealthandalert.network.C2SAssassinationPacket;
import net.rev.stealthandalert.network.S2CAssassinationPacket;
import net.rev.stealthandalert.util.AssassinationHandler;
import net.rev.stealthandalert.util.ModTags;
import net.rev.stealthandalert.util.SpeedHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;

/**
 * 1. Fixes multiplayer exploit where failed validation unlocked another player's assassination target.
 * 2. Moves success-chance failure retaliation AFTER distance tier & animation condition checks
 *    so airborne/out-of-range presses never trigger bogus damage/counterattacks.
 * 3. Scopes S2CAssassinationPacket broadcast to sendToPlayersTrackingEntityAndSelf instead of all players across dimensions.
 */
@Mixin(C2SAssassinationPacket.class)
public abstract class C2SAssassinationPacketMixin {
    @Inject(method = "handle", at = @At("HEAD"), cancellable = true)
    private static void safeHandleAssassinationRequest(C2SAssassinationPacket payload, IPayloadContext context, CallbackInfo ci) {
        ci.cancel();
        if (!(context.player() instanceof ServerPlayer player)) return;

        Entity entity = player.level().getEntity(payload.targetId());
        if (!(entity instanceof LivingEntity target)) return;

        ModTags.PriorityCategory category = AssassinationHandler.canAssassinate(
                player,
                payload.playerUUID(),
                payload.targetId(),
                player.getData(ModAttachments.ASSASSINATION_DATA).isAssassinating()
        );
        if (category == null) {
            // Never unlock a target on validation failure; another player may currently own the lock.
            return;
        }

        AssassinationHandler.AssassinateHand hand = AssassinationHandler.getHand(player, category);
        double actualDistance = AssassinationHandler.getBoxToBoxDistance(player, target, 1);
        boolean inAir = !player.onGround() && !player.isInWater();
        Pose currentPose = player.getPose();
        double horizontalSpeed = SpeedHandler.getSpeed(player.getUUID());
        double targetHeight = target.getBbHeight();

        AssassinationContext assassinationCtx = new AssassinationContext(
                actualDistance,
                inAir,
                currentPose,
                horizontalSpeed,
                targetHeight
        );

        AssassinationDataRegistry.WeaponProfile profile = AssassinationRegistry.getProfile(category);
        if (profile == null) return;

        Optional<AssassinationDataRegistry.DistanceTier> matchedTierOpt =
                profile.matchTier(actualDistance, hand == AssassinationHandler.AssassinateHand.DUAL_HAND);
        if (matchedTierOpt.isEmpty()) return;

        Optional<AssassinationDataRegistry.AnimationEntry> animOpt =
                matchedTierOpt.get().getRandomValidAnimation(assassinationCtx, player.getRandom());
        if (animOpt.isEmpty()) return;

        // Only evaluate failure retaliation once distance & animation conditions are actually valid
        if (!CommonConfigs.ASSASSINATION.alwaysSuccess.get() && target.getType().is(ModTags.Entities.SEEKERS)) {
            EntityAlertConditionSettings settings = EntityAlertConditionConfigLoader.get(target.getType());
            if (!(settings.detection().ignoreBaby() && target.isBaby())) {
                double chance = settings.getSuccessChance();
                if (target.getRandom().nextDouble() >= chance) {
                    AssassinationDamageSource source = AssassinationDamageSource.getSource(
                            player, target, LangKeys.ASSASSINATION, hand
                    );
                    target.hurt(source, 0.0F);
                    target.doHurtTarget(player);
                    return;
                }
            }
        }

        ResourceLocation anim = animOpt.get().animRL();
        AssassinationScript script = AssassinationScriptFactory.createScript(anim, hand);
        if (script == null) return;

        AssassinationData data = new AssassinationData(
                Optional.of(player.getUUID()),
                payload.targetId(),
                true,
                player.level().getGameTime(),
                anim,
                hand
        );
        player.setData(ModAttachments.ASSASSINATION_DATA, data);

        AssassinationSession currentBattle = new AssassinationSession(player, target, script);
        AssassinationManager.startSession(currentBattle);
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(player, new S2CAssassinationPacket(data));
        AssassinationHandler.lockTarget(player.level(), payload.targetId(), currentBattle.script.getTotalTicks());
    }
}
