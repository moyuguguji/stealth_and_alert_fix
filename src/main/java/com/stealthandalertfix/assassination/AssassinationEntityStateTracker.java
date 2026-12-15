package com.stealthandalertfix.assassination;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;

import java.lang.ref.WeakReference;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Preserves original NoAI and Invulnerable flags of assassination targets and their mounts
 * so ending/aborting an assassination never corrupts pre-existing entity states or permanently
 * freezes a mount if the rider dismounts or dies.
 */
public final class AssassinationEntityStateTracker {
    public static final class SavedState {
        final boolean targetWasNoAi;
        final boolean targetWasInvulnerable;
        final WeakReference<Mob> vehicleRef;
        final boolean vehicleWasNoAi;

        SavedState(boolean targetWasNoAi, boolean targetWasInvulnerable, Mob vehicle, boolean vehicleWasNoAi) {
            this.targetWasNoAi = targetWasNoAi;
            this.targetWasInvulnerable = targetWasInvulnerable;
            this.vehicleRef = vehicle != null ? new WeakReference<>(vehicle) : null;
            this.vehicleWasNoAi = vehicleWasNoAi;
        }
    }

    private static final ConcurrentHashMap<UUID, SavedState> SAVED_STATES = new ConcurrentHashMap<>();

    private AssassinationEntityStateTracker() {
    }

    public static void captureAndFreeze(LivingEntity target) {
        if (target == null || target.level().isClientSide()) return;
        boolean targetWasNoAi = target instanceof Mob mob && mob.isNoAi();
        boolean targetWasInvulnerable = target.isInvulnerable();

        Mob vehicleMob = null;
        boolean vehicleWasNoAi = false;
        Entity vehicle = target.getVehicle();
        if (vehicle instanceof Mob vMob) {
            vehicleMob = vMob;
            vehicleWasNoAi = vMob.isNoAi();
        }

        SAVED_STATES.putIfAbsent(target.getUUID(), new SavedState(targetWasNoAi, targetWasInvulnerable, vehicleMob, vehicleWasNoAi));

        if (target instanceof Mob mob) {
            mob.setNoAi(true);
        }
        if (vehicleMob != null) {
            vehicleMob.setNoAi(true);
        }
        target.setInvulnerable(true);
    }

    public static void restore(LivingEntity target) {
        if (target == null || target.level().isClientSide()) return;
        SavedState state = SAVED_STATES.remove(target.getUUID());
        if (state == null) {
            if (target.isAlive() && target instanceof Mob mob) {
                mob.setNoAi(false);
            }
            if (target.getVehicle() instanceof Mob vMob) {
                vMob.setNoAi(false);
            }
            target.setInvulnerable(false);
            return;
        }

        if (target instanceof Mob mob) {
            mob.setNoAi(state.targetWasNoAi);
        }
        target.setInvulnerable(state.targetWasInvulnerable);

        if (state.vehicleRef != null) {
            Mob savedVehicle = state.vehicleRef.get();
            if (savedVehicle != null && !savedVehicle.isRemoved()) {
                savedVehicle.setNoAi(state.vehicleWasNoAi);
            }
        }
    }

    public static boolean wasOriginallyInvulnerable(LivingEntity target) {
        if (target == null) return false;
        SavedState state = SAVED_STATES.get(target.getUUID());
        return state != null ? state.targetWasInvulnerable : target.isInvulnerable();
    }

    public static boolean isTracked(LivingEntity target) {
        return target != null && SAVED_STATES.containsKey(target.getUUID());
    }

    public static void clearAll() {
        SAVED_STATES.clear();
    }
}
