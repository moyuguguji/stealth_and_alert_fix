package com.stealthandalertfix.mixin;

import com.stealthandalertfix.assassination.AssassinationEntityStateTracker;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.rev.stealthandalert.attribute.ModAttributes;
import net.rev.stealthandalert.damagetype.AssassinationDamageSource;
import net.rev.stealthandalert.damagetype.ModDamageTypes;
import net.rev.stealthandalert.datagen.LangKeys;
import net.rev.stealthandalert.event.ModEvents;
import net.rev.stealthandalert.util.AssassinationHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hardens ModEvents#onLivingDamagePost delayed assassination extra damage:
 * - Guards against creative/spectator/originally-invulnerable targets.
 * - Verifies !target.isRemoved() and same dimension when the 2-tick delayed task executes.
 */
@Mixin(ModEvents.class)
public abstract class ModEventsMixin {
    @Inject(method = "onLivingDamagePost", at = @At("HEAD"), cancellable = true)
    private static void safeDelayedAssassinationDamage(LivingDamageEvent.Post event, CallbackInfo ci) {
        ci.cancel();
        LivingEntity target = event.getEntity();
        if (!(target.level() instanceof ServerLevel serverLevel)) return;
        if (target instanceof Player targetPlayer && (targetPlayer.isCreative() || targetPlayer.isSpectator())) return;
        if (AssassinationEntityStateTracker.wasOriginallyInvulnerable(target)) return;

        DamageSource source = event.getSource();
        if (source.is(ModDamageTypes.ASSASSINATION)
                || target.getTags().contains("stealth_and_alert.processing_assassination")) {
            return;
        }
        if (!(source.getDirectEntity() instanceof LivingEntity attacker)) return;
        if (attacker.getAttribute(ModAttributes.ASSASSINATION_DAMAGE) == null) return;
        if (!source.is(DamageTypes.PLAYER_ATTACK) && !source.is(DamageTypes.MOB_ATTACK)) return;

        if (attacker instanceof Player player && player.getAttackStrengthScale(0.5F) < 1.0F) {
            return;
        }

        float extraDamage = (float) attacker.getAttributeValue(ModAttributes.ASSASSINATION_DAMAGE);
        if (!Float.isFinite(extraDamage)) {
            extraDamage = 0.0F;
        }
        if (extraDamage <= 0.0F || !target.isAlive() || target.isRemoved() || target.getHealth() <= 0.0F) {
            return;
        }

        AssassinationDamageSource aSource = AssassinationDamageSource.getSource(
                attacker, target, LangKeys.ASSASSINATION, AssassinationHandler.AssassinateHand.RIGHT_HAND
        );
        float finalExtraDamage = extraDamage;
        serverLevel.getServer().tell(new TickTask(
                serverLevel.getServer().getTickCount() + 2,
                () -> {
                    if (target.isRemoved() || !target.isAlive() || target.getHealth() <= 0.0F) return;
                    if (target.level() != serverLevel) return;
                    if (target instanceof Player tp && (tp.isCreative() || tp.isSpectator())) return;
                    if (AssassinationEntityStateTracker.wasOriginallyInvulnerable(target)) return;
                    try {
                        target.addTag("stealth_and_alert.processing_assassination");
                        target.hurt(aSource, finalExtraDamage);
                    } finally {
                        target.removeTag("stealth_and_alert.processing_assassination");
                    }
                }
        ));
    }
}
