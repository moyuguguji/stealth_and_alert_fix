package com.stealthandalertfix.assassination;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe, dimension-scoped lock registry replacing Stealth-and-Alert's unsynchronized HashMap.
 */
public final class AssassinationLockManager {
    public record LockKey(ResourceKey<Level> dimension, int entityId) {
    }

    private static final ConcurrentHashMap<LockKey, Long> LOCKED_TARGETS = new ConcurrentHashMap<>();

    private AssassinationLockManager() {
    }

    public static void lock(Level level, int targetId, long durationTicks) {
        if (level == null || level.isClientSide() || targetId < 0) return;
        long safeDuration = Math.max(1L, durationTicks);
        LOCKED_TARGETS.put(new LockKey(level.dimension(), targetId), level.getGameTime() + safeDuration);
    }

    public static void unlock(Level level, int targetId) {
        if (level == null || level.isClientSide() || targetId < 0) return;
        LOCKED_TARGETS.remove(new LockKey(level.dimension(), targetId));
    }

    public static boolean isLocked(Level level, int targetId) {
        if (level == null || targetId < 0) return false;
        LockKey key = new LockKey(level.dimension(), targetId);
        Long expireTick = LOCKED_TARGETS.get(key);
        if (expireTick == null) {
            return false;
        }
        long currentTime = level.getGameTime();
        if (currentTime > expireTick) {
            // Only the server side mutates the lock table; client thread stays strictly read-only.
            if (!level.isClientSide()) {
                LOCKED_TARGETS.remove(key, expireTick);
            }
            return false;
        }
        return true;
    }

    public static void cleanupExpired(Level level) {
        if (level == null || level.isClientSide()) return;
        ResourceKey<Level> dim = level.dimension();
        long currentTime = level.getGameTime();
        for (Map.Entry<LockKey, Long> entry : LOCKED_TARGETS.entrySet()) {
            if (entry.getKey().dimension().equals(dim) && currentTime > entry.getValue()) {
                LOCKED_TARGETS.remove(entry.getKey(), entry.getValue());
            }
        }
    }

    public static void clearAll() {
        LOCKED_TARGETS.clear();
    }
}
