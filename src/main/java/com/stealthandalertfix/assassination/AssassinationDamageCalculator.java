package com.stealthandalertfix.assassination;

import com.stealthandalertfix.attribute.FixAttributes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.rev.stealthandalert.attachment.AlertData;
import net.rev.stealthandalert.attachment.AssassinationData;
import net.rev.stealthandalert.attachment.InvestigateLkpData;
import net.rev.stealthandalert.attachment.ModAttachments;
import net.rev.stealthandalert.attribute.ModAttributes;
import net.rev.stealthandalert.config.EntityAlertConditionConfigLoader;
import net.rev.stealthandalert.config.EntityAlertConditionSettings;
import net.rev.stealthandalert.network.S2CAlertDataPacket;
import net.rev.stealthandalert.util.AssassinationHandler;
import net.rev.stealthandalert.util.CommonUtils;
import net.rev.stealthandalert.util.ModTags;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reworks assassination damage calculation from Integer.MAX_VALUE to:
 *   totalDamage = (weaponAttackDamageWithEnchants + assassinationDamageAttribute) * assassinationDamageMultiplier
 * and ensures enchantments (Sharpness/Smite/Bane/Fire Aspect/custom post-attack effects) & weapon hooks trigger properly.
 */
public final class AssassinationDamageCalculator {
    private static final float MAX_SPLIT_RATIO_CAP = 0.60F;

    private static final class SessionDamagePool {
        final UUID targetUuid;
        final float totalDamage;
        final ItemStack weaponSnapshot;
        final AssassinationHandler.AssassinateHand hand;
        float dealtDamage;
        boolean postEffectsApplied;

        SessionDamagePool(UUID targetUuid, float totalDamage, ItemStack weaponSnapshot, AssassinationHandler.AssassinateHand hand) {
            this.targetUuid = targetUuid;
            this.totalDamage = totalDamage;
            this.weaponSnapshot = weaponSnapshot;
            this.hand = hand;
            this.dealtDamage = 0.0F;
            this.postEffectsApplied = false;
        }
    }

    private static final ConcurrentHashMap<UUID, SessionDamagePool> ACTIVE_POOLS = new ConcurrentHashMap<>();

    private AssassinationDamageCalculator() {
    }

    /**
     * Pure formula exposed for deterministic unit testing:
     * (weaponAttackDamage + assassinationDamage) * multiplier
     */
    public static float computeTotalAssassinationDamage(float weaponAttackDamage, float assassinationDamage, double multiplier) {
        double safeWeapon = Double.isFinite(weaponAttackDamage) ? Math.max(0.0D, weaponAttackDamage) : 0.0D;
        double safeAssassination = Double.isFinite(assassinationDamage) ? Math.max(0.0D, assassinationDamage) : 0.0D;
        double safeMultiplier = Double.isFinite(multiplier) ? Math.max(0.0D, multiplier) : FixAttributes.DEFAULT_ASSASSINATION_DAMAGE_MULTIPLIER;
        double raw = (safeWeapon + safeAssassination) * safeMultiplier;
        if (!Double.isFinite(raw) || raw <= 0.0D) {
            return 0.0F;
        }
        return (float) Math.min(raw, Float.MAX_VALUE / 2.0D);
    }

    /**
     * Pure split calculation for multi-hit assassination animations.
     */
    public static float computeSplitHitDamage(float totalDamage, float dealtSoFar, float scriptPercentage, float targetCurrentHealth) {
        if (totalDamage <= 0.0F || targetCurrentHealth <= 1.0F) {
            return 0.0F;
        }
        float clampedPct = Math.clamp(scriptPercentage, 0.05F, 0.50F);
        float maxAllowedTotalSplit = totalDamage * MAX_SPLIT_RATIO_CAP;
        float remainingSplitBudget = Math.max(0.0F, maxAllowedTotalSplit - dealtSoFar);
        if (remainingSplitBudget <= 0.0F) {
            return 0.0F;
        }
        float desired = Math.min(totalDamage * clampedPct * 0.5F, remainingSplitBudget);
        // Leave at least 1 HP so the finishing strike executes cleanly.
        float nonLethalCap = Math.max(0.0F, targetCurrentHealth - 1.0F);
        return Math.min(desired, nonLethalCap);
    }

    public static double getAssassinationMultiplier(LivingEntity attacker) {
        if (attacker == null) return FixAttributes.DEFAULT_ASSASSINATION_DAMAGE_MULTIPLIER;
        AttributeInstance instance = attacker.getAttribute(FixAttributes.ASSASSINATION_DAMAGE_MULTIPLIER);
        if (instance == null) {
            return FixAttributes.DEFAULT_ASSASSINATION_DAMAGE_MULTIPLIER;
        }
        double value = instance.getValue();
        return Double.isFinite(value) ? Math.max(0.0D, value) : FixAttributes.DEFAULT_ASSASSINATION_DAMAGE_MULTIPLIER;
    }

    public static void beginSession(Player player, LivingEntity target) {
        if (player == null || target == null || player.level().isClientSide()) return;
        if (!(player.level() instanceof ServerLevel serverLevel)) return;

        AssassinationData data = player.getData(ModAttachments.ASSASSINATION_DATA);
        AssassinationHandler.AssassinateHand hand = data.hand();
        ItemStack weapon = resolveAssassinationWeapon(player, hand);
        float totalDamage = calculateTotalDamageForTarget(serverLevel, player, target, weapon, hand);
        ACTIVE_POOLS.put(player.getUUID(), new SessionDamagePool(target.getUUID(), totalDamage, weapon.copy(), hand));
    }

    public static void endSession(Player player) {
        if (player == null) return;
        ACTIVE_POOLS.remove(player.getUUID());
    }

    public static void clearAll() {
        ACTIVE_POOLS.clear();
    }

    public static void executeSplitHit(Player player, LivingEntity target, DamageSource assassinationSource, float percentage) {
        if (player == null || target == null || player.level().isClientSide()) return;
        if (!(player.level() instanceof ServerLevel serverLevel)) return;
        if (!canDamageTarget(target)) return;

        SessionDamagePool pool = getOrCreatePool(serverLevel, player, target);
        float splitDamage = computeSplitHitDamage(pool.totalDamage, pool.dealtDamage, percentage, target.getHealth());
        if (splitDamage <= 0.0F) {
            return;
        }

        boolean hurt = hurtSafelyIgnoringTemporaryInvulnerability(target, assassinationSource, splitDamage);
        if (hurt) {
            pool.dealtDamage += splitDamage;
        }
    }

    public static void executeFinalHit(Player player, LivingEntity target, DamageSource assassinationSource) {
        if (player == null || target == null || player.level().isClientSide()) return;
        if (!(player.level() instanceof ServerLevel serverLevel)) return;
        if (!canDamageTarget(target)) return;

        SessionDamagePool pool = getOrCreatePool(serverLevel, player, target);
        float remainingDamage = Math.max(0.0F, pool.totalDamage - pool.dealtDamage);

        InteractionHand activeHand = pool.hand == AssassinationHandler.AssassinateHand.LEFT_HAND
                ? InteractionHand.OFF_HAND
                : InteractionHand.MAIN_HAND;
        ItemStack liveWeapon = player.getItemInHand(activeHand);
        ItemStack weaponForEffects = !liveWeapon.isEmpty() ? liveWeapon : pool.weaponSnapshot;

        DamageSource weaponAttackSource = player.damageSources().playerAttack(player);

        boolean hurtSuccess = false;
        if (remainingDamage > 0.0F) {
            hurtSuccess = hurtSafelyIgnoringTemporaryInvulnerability(target, assassinationSource, remainingDamage);
            if (hurtSuccess) {
                pool.dealtDamage += remainingDamage;
            }
        }

        if (hurtSuccess && !pool.postEffectsApplied) {
            pool.postEffectsApplied = true;
            if (!weaponForEffects.isEmpty()) {
                // Trigger item-specific attack hooks & all post-attack enchantments (Fire Aspect, Knockback/Wind Burst, custom mod enchants)
                boolean itemHurtResult = weaponForEffects.hurtEnemy(target, player);
                EnchantmentHelper.doPostAttackEffectsWithItemSource(serverLevel, target, weaponAttackSource, weaponForEffects);
                if (itemHurtResult) {
                    weaponForEffects.postHurtEnemy(target, player);
                }
            }
        }

        // If target survived the assassination, immediately aggro it toward the attacker so it does not stand idle.
        if (target.isAlive() && target instanceof Mob mob && mob.getType().is(ModTags.Entities.SEEKERS)) {
            if (!player.isCreative() && !player.isSpectator() && !CommonUtils.isPlayerPet(mob, player, true)) {
                alertSurvivingTarget(mob, player);
            }
        }
    }

    private static boolean canDamageTarget(LivingEntity target) {
        if (!target.isAlive() || target.isRemoved()) return false;
        if (target instanceof Player targetPlayer && (targetPlayer.isCreative() || targetPlayer.isSpectator())) {
            return false;
        }
        return !AssassinationEntityStateTracker.wasOriginallyInvulnerable(target);
    }

    private static boolean hurtSafelyIgnoringTemporaryInvulnerability(LivingEntity target, DamageSource source, float amount) {
        boolean wasInvulnerableNow = target.isInvulnerable();
        boolean tempAppliedByAssassination = AssassinationEntityStateTracker.isTracked(target)
                && !AssassinationEntityStateTracker.wasOriginallyInvulnerable(target);
        if (tempAppliedByAssassination && wasInvulnerableNow) {
            target.setInvulnerable(false);
        }
        try {
            return target.hurt(source, amount);
        } finally {
            if (tempAppliedByAssassination && wasInvulnerableNow && target.isAlive()) {
                target.setInvulnerable(true);
            }
        }
    }

    private static SessionDamagePool getOrCreatePool(ServerLevel serverLevel, Player player, LivingEntity target) {
        SessionDamagePool existing = ACTIVE_POOLS.get(player.getUUID());
        if (existing != null && existing.targetUuid.equals(target.getUUID())) {
            return existing;
        }
        AssassinationData data = player.getData(ModAttachments.ASSASSINATION_DATA);
        AssassinationHandler.AssassinateHand hand = data.hand();
        ItemStack weapon = resolveAssassinationWeapon(player, hand);
        float total = calculateTotalDamageForTarget(serverLevel, player, target, weapon, hand);
        SessionDamagePool created = new SessionDamagePool(target.getUUID(), total, weapon.copy(), hand);
        ACTIVE_POOLS.put(player.getUUID(), created);
        return created;
    }

    private static ItemStack resolveAssassinationWeapon(Player player, AssassinationHandler.AssassinateHand hand) {
        if (hand == AssassinationHandler.AssassinateHand.LEFT_HAND) {
            ItemStack offhand = player.getItemInHand(InteractionHand.OFF_HAND);
            if (!offhand.isEmpty()) return offhand;
        }
        ItemStack mainHand = player.getItemInHand(InteractionHand.MAIN_HAND);
        if (!mainHand.isEmpty()) return mainHand;
        return player.getItemInHand(InteractionHand.OFF_HAND);
    }

    private static float calculateTotalDamageForTarget(
            ServerLevel serverLevel,
            Player player,
            LivingEntity target,
            ItemStack weapon,
            AssassinationHandler.AssassinateHand hand
    ) {
        DamageSource weaponSource = player.damageSources().playerAttack(player);

        float baseAttackDamage = computeEffectiveAttributeForWeapon(
                player,
                Attributes.ATTACK_DAMAGE,
                weapon,
                hand == AssassinationHandler.AssassinateHand.LEFT_HAND
        );

        // Apply all vanilla & modded weapon damage enchantments (Sharpness, Smite, Bane of Arthropods, Impaling, Density, etc.)
        float weaponDamage = EnchantmentHelper.modifyDamage(serverLevel, weapon, target, weaponSource, baseAttackDamage);
        // Apply item-specific attack bonuses (e.g. Mace smash bonus, modded weapon bonuses)
        weaponDamage += weapon.getItem().getAttackDamageBonus(target, weaponDamage, weaponSource);

        float assassinationDamage = computeEffectiveAttributeForWeapon(
                player,
                ModAttributes.ASSASSINATION_DAMAGE,
                weapon,
                hand == AssassinationHandler.AssassinateHand.LEFT_HAND
        );

        double multiplier = getAssassinationMultiplier(player);
        return computeTotalAssassinationDamage(weaponDamage, assassinationDamage, multiplier);
    }

    /**
     * Reads player's attribute value; when assassinating strictly with the offhand weapon,
     * substitutes the mainhand item's MAINHAND attribute modifiers with the offhand weapon's MAINHAND modifiers
     * so offhand daggers/swords compute their full attack damage & assassination damage accurately.
     */
    private static float computeEffectiveAttributeForWeapon(
            Player player,
            net.minecraft.core.Holder<Attribute> attributeHolder,
            ItemStack offhandWeapon,
            boolean usingOffhandOnly
    ) {
        AttributeInstance instance = player.getAttribute(attributeHolder);
        if (instance == null) {
            return 0.0F;
        }
        if (!usingOffhandOnly) {
            return (float) instance.getValue();
        }

        double addValue = instance.getBaseValue();
        double addMultipliedBase = 0.0D;
        double addMultipliedTotal = 1.0D;

        for (AttributeModifier mod : instance.getModifiers()) {
            switch (mod.operation()) {
                case ADD_VALUE -> addValue += mod.amount();
                case ADD_MULTIPLIED_BASE -> addMultipliedBase += mod.amount();
                case ADD_MULTIPLIED_TOTAL -> addMultipliedTotal *= (1.0D + mod.amount());
            }
        }

        // Remove mainhand item's MAINHAND modifiers
        ItemStack mainHand = player.getMainHandItem();
        if (!mainHand.isEmpty()) {
            double[] delta = new double[]{0.0D, 0.0D, 1.0D};
            mainHand.forEachModifier(EquipmentSlot.MAINHAND, (attr, mod) -> {
                if (attr.equals(attributeHolder)) {
                    switch (mod.operation()) {
                        case ADD_VALUE -> delta[0] += mod.amount();
                        case ADD_MULTIPLIED_BASE -> delta[1] += mod.amount();
                        case ADD_MULTIPLIED_TOTAL -> {
                            double factor = 1.0D + mod.amount();
                            if (factor != 0.0D) delta[2] *= factor;
                        }
                    }
                }
            });
            addValue -= delta[0];
            addMultipliedBase -= delta[1];
            if (delta[2] != 0.0D) addMultipliedTotal /= delta[2];
        }

        // Add offhand weapon's MAINHAND modifiers
        if (!offhandWeapon.isEmpty()) {
            double[] delta = new double[]{0.0D, 0.0D, 1.0D};
            offhandWeapon.forEachModifier(EquipmentSlot.MAINHAND, (attr, mod) -> {
                if (attr.equals(attributeHolder)) {
                    switch (mod.operation()) {
                        case ADD_VALUE -> delta[0] += mod.amount();
                        case ADD_MULTIPLIED_BASE -> delta[1] += mod.amount();
                        case ADD_MULTIPLIED_TOTAL -> delta[2] *= (1.0D + mod.amount());
                    }
                }
            });
            addValue += delta[0];
            addMultipliedBase += delta[1];
            addMultipliedTotal *= delta[2];
        }

        double value = addValue * (1.0D + addMultipliedBase) * addMultipliedTotal;
        return (float) attributeHolder.value().sanitizeValue(value);
    }

    private static void alertSurvivingTarget(Mob mob, Player player) {
        EntityAlertConditionSettings settings = EntityAlertConditionConfigLoader.get(mob.getType());
        if (settings.detection().ignoreBaby() && mob.isBaby()) return;

        AlertData oldData = mob.getData(ModAttachments.ALERT_DATA);
        UUID uuid = player.getUUID();

        Map<UUID, Float> awareness = new HashMap<>(oldData.targetAwareness());
        Map<UUID, Integer> states = new HashMap<>(oldData.targetStates());
        Map<UUID, Integer> reactions = new HashMap<>(oldData.targetReactionTicks());
        Map<UUID, Integer> memories = new HashMap<>(oldData.targetMemoryTicks());

        awareness.put(uuid, 100.0F);
        states.put(uuid, AlertData.TRACKING);
        reactions.put(uuid, 0);
        memories.put(uuid, settings.getMemoryTicks());

        AlertData updated = new AlertData(
                AlertData.FIGHTING,
                awareness,
                states,
                reactions,
                memories,
                Optional.of(player.position()),
                Optional.of(uuid),
                0,
                settings.getPatienceTicks(),
                true,
                false
        );

        mob.setData(ModAttachments.ALERT_DATA, updated);
        mob.setData(ModAttachments.INVESTIGATE_LKP_DATA, InvestigateLkpData.DEFAULT);
        PacketDistributor.sendToPlayersTrackingEntity(mob, new S2CAlertDataPacket(mob.getId(), updated));
    }
}
