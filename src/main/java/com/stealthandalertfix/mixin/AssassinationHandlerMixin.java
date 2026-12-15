package com.stealthandalertfix.mixin;

import com.stealthandalertfix.assassination.AssassinationDamageCalculator;
import com.stealthandalertfix.assassination.AssassinationEntityStateTracker;
import com.stealthandalertfix.assassination.AssassinationLockManager;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.rev.stealthandalert.attachment.CrawlData;
import net.rev.stealthandalert.attachment.ModAttachments;
import net.rev.stealthandalert.util.AssassinationHandler;
import net.rev.stealthandalert.util.ModTags;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;
import java.util.UUID;

/**
 * 1. Replaces unsynchronized LOCKED_TARGETS HashMap with thread-safe, dimension-scoped AssassinationLockManager.
 * 2. Hardens server/client canAssassinate checks (blocks spectator attacker, creative/spectator target, self-target,
 *    genuinely invulnerable targets, all-weapon range check on server, and airborne/self-lock check on client).
 * 3. Preserves original NoAI & Invulnerable flags of targets and their mounts across start/end.
 * 4. Reworks execute() and executeByPercentage() to use:
 *      (weaponAttackDamageWithEnchants + assassinationDamage) * assassinationDamageMultiplier.
 */
@Mixin(AssassinationHandler.class)
public abstract class AssassinationHandlerMixin {
    @Inject(method = "lockTarget", at = @At("HEAD"), cancellable = true)
    private static void safeLockTarget(Level level, int targetId, long duration, CallbackInfo ci) {
        AssassinationLockManager.lock(level, targetId, duration);
        ci.cancel();
    }

    @Inject(method = "unlockTarget", at = @At("HEAD"), cancellable = true)
    private static void safeUnlockTarget(Level level, int targetId, CallbackInfo ci) {
        AssassinationLockManager.unlock(level, targetId);
        ci.cancel();
    }

    @Inject(method = "isTargetLocked", at = @At("HEAD"), cancellable = true)
    private static void safeIsTargetLocked(Level level, int targetId, CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(AssassinationLockManager.isLocked(level, targetId));
    }

    @Inject(method = "cleanupExpiredLocks", at = @At("HEAD"), cancellable = true)
    private static void safeCleanupExpiredLocks(Level level, CallbackInfo ci) {
        AssassinationLockManager.cleanupExpired(level);
        ci.cancel();
    }

    @Inject(
            method = "canAssassinate(Lnet/minecraft/world/entity/player/Player;Ljava/util/Optional;IZ)Lnet/rev/stealthandalert/util/ModTags$PriorityCategory;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void preValidateServerCanAssassinate(
            Player player,
            Optional<UUID> playerUUID,
            int targetId,
            boolean isAssassinating,
            CallbackInfoReturnable<ModTags.PriorityCategory> cir
    ) {
        if (player == null || player.isSpectator() || !player.isAlive()) {
            cir.setReturnValue(null);
            return;
        }
        Entity entity = player.level().getEntity(targetId);
        if (!(entity instanceof LivingEntity target) || target == player) {
            cir.setReturnValue(null);
            return;
        }
        if (target instanceof Player targetPlayer && (targetPlayer.isCreative() || targetPlayer.isSpectator())) {
            cir.setReturnValue(null);
            return;
        }
        if (AssassinationEntityStateTracker.wasOriginallyInvulnerable(target)) {
            cir.setReturnValue(null);
        }
    }

    @Inject(
            method = "canAssassinate(Lnet/minecraft/world/entity/player/Player;Ljava/util/Optional;IZ)Lnet/rev/stealthandalert/util/ModTags$PriorityCategory;",
            at = @At("RETURN"),
            cancellable = true
    )
    private static void postValidateAllWeaponRange(
            Player player,
            Optional<UUID> playerUUID,
            int targetId,
            boolean isAssassinating,
            CallbackInfoReturnable<ModTags.PriorityCategory> cir
    ) {
        ModTags.PriorityCategory category = cir.getReturnValue();
        if (category == null) return;
        Entity entity = player.level().getEntity(targetId);
        if (!(entity instanceof LivingEntity target)) {
            cir.setReturnValue(null);
            return;
        }
        double actualDistance = AssassinationHandler.getBoxToBoxDistance(player, target, 1);
        if (actualDistance > category.maxDistance()) {
            cir.setReturnValue(null);
        }
    }

    @Inject(
            method = "canAssassinate(Lnet/minecraft/world/entity/player/Player;Ljava/util/Optional;Z)I",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void preValidateClientCanAssassinate(
            Player player,
            Optional<UUID> playerUUID,
            boolean isAssassinating,
            CallbackInfoReturnable<Integer> cir
    ) {
        if (player == null || player.isSpectator() || !player.isAlive()) {
            cir.setReturnValue(-1);
            return;
        }
        // Align client HUD prompt with server AnimationConditions (requireAir = false)
        if (!player.onGround() && !player.isInWater()) {
            cir.setReturnValue(-1);
            return;
        }
        if (AssassinationLockManager.isLocked(player.level(), player.getId())) {
            cir.setReturnValue(-1);
        }
    }

    @Inject(
            method = "canAssassinate(Lnet/minecraft/world/entity/player/Player;Ljava/util/Optional;Z)I",
            at = @At("RETURN"),
            cancellable = true
    )
    private static void postValidateClientTarget(
            Player player,
            Optional<UUID> playerUUID,
            boolean isAssassinating,
            CallbackInfoReturnable<Integer> cir
    ) {
        int targetId = cir.getReturnValue();
        if (targetId < 0) return;
        Entity entity = player.level().getEntity(targetId);
        if (!(entity instanceof LivingEntity target) || target == player) {
            cir.setReturnValue(-1);
            return;
        }
        if (target instanceof Player targetPlayer && (targetPlayer.isCreative() || targetPlayer.isSpectator())) {
            cir.setReturnValue(-1);
            return;
        }
        if (AssassinationEntityStateTracker.wasOriginallyInvulnerable(target)) {
            cir.setReturnValue(-1);
        }
    }

    @Inject(method = "start", at = @At("HEAD"), cancellable = true)
    private static void safeStartServerSide(Player player, LivingEntity target, CallbackInfo ci) {
        if (player == null || target == null) {
            ci.cancel();
            return;
        }
        if (!player.level().isClientSide()) {
            player.setData(ModAttachments.CRAWL_DATA, CrawlData.DEFAULT);
            AssassinationEntityStateTracker.captureAndFreeze(target);
            if (target instanceof Creeper creeper) {
                creeper.setSwellDir(-1);
            }
            AssassinationDamageCalculator.beginSession(player, target);
            ci.cancel();
        }
    }

    @Inject(method = "end", at = @At("HEAD"), cancellable = true)
    private static void safeEndServerSide(Player player, LivingEntity target, CallbackInfo ci) {
        if (player == null) {
            if (target != null && !target.level().isClientSide()) {
                AssassinationEntityStateTracker.restore(target);
                AssassinationLockManager.unlock(target.level(), target.getId());
            }
            ci.cancel();
            return;
        }
        if (!player.level().isClientSide()) {
            AssassinationDamageCalculator.endSession(player);
            if (target != null) {
                AssassinationEntityStateTracker.restore(target);
                AssassinationLockManager.unlock(player.level(), target.getId());
            }
            ci.cancel();
        }
    }

    @Inject(
            method = "execute(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/damagesource/DamageSource;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void reworkedExecuteFinalHit(Player player, LivingEntity target, DamageSource source, CallbackInfo ci) {
        AssassinationDamageCalculator.executeFinalHit(player, target, source);
        ci.cancel();
    }

    @Inject(method = "executeByPercentage", at = @At("HEAD"), cancellable = true)
    private static void reworkedExecuteSplitHit(Player player, LivingEntity target, DamageSource source, float percentage, CallbackInfo ci) {
        AssassinationDamageCalculator.executeSplitHit(player, target, source, percentage);
        ci.cancel();
    }
}
