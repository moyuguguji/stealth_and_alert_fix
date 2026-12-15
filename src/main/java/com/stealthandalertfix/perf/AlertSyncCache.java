package com.stealthandalertfix.perf;

import net.minecraft.world.phys.Vec3;
import net.rev.stealthandalert.attachment.AlertData;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Central performance & rate-limiting state cache:
 * - Dirty-checks S2CAlertDataPacket to suppress idle spam (2000+ pkt/s -> 0 pkt/s).
 * - Controls Mob pathfinding in AlertActionHandler.investigateLkp with:
 *     1. Minimum repath cooldown even when nav.isDone() (stops unreachable-target every-tick A* loop!).
 *     2. Exponential backoff on failed/stuck/partial paths (40t -> 80t -> 160t).
 *     3. Global per-server-tick pathfinding budget (hard caps worst-case MSPT regardless of mob count).
 * - Dirty-checks player crawl sync packets.
 * - Rate-limits C2SSpeedPacket and C2SBreakPacket per server tick.
 */
public final class AlertSyncCache {
    private static final float AWARENESS_EPSILON = 0.5F;
    private static final double LKP_EPSILON_SQR = 0.0625D; // 0.25 blocks
    private static final long ACTIVE_HEARTBEAT_TICKS = 10L;

    // LKP pathfinding throttle & backoff constants
    private static final long BASE_REPATH_COOLDOWN_TICKS = 20L;
    private static final long MOVED_TARGET_MIN_COOLDOWN_TICKS = 15L;
    private static final double TARGET_MOVE_REPATH_DIST_SQR = 9.0D; // 3.0 blocks
    private static final long FAIL_BACKOFF_BASE_TICKS = 40L;
    private static final long FAIL_BACKOFF_MAX_TICKS = 160L;
    private static final int MAX_LKP_PATHFINDS_PER_TICK = 4;

    private record SyncRecord(AlertData data, long tick) {
    }

    public static final class PathState {
        double lastTargetX;
        double lastTargetY;
        double lastTargetZ;
        long lastAttemptTick;
        long nextAllowedTick;
        int consecutiveFailures;
        boolean lastSucceeded;

        PathState(double x, double y, double z, long now, long nextAllowed, int failures, boolean succeeded) {
            this.lastTargetX = x;
            this.lastTargetY = y;
            this.lastTargetZ = z;
            this.lastAttemptTick = now;
            this.nextAllowedTick = nextAllowed;
            this.consecutiveFailures = failures;
            this.lastSucceeded = succeeded;
        }
    }

    private static final ConcurrentHashMap<UUID, SyncRecord> LAST_ALERT_SYNC = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<UUID, PathState> PATH_STATES = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<UUID, Boolean> LAST_CRAWL_STATE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<UUID, Long> LAST_SPEED_PACKET_TICK = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<UUID, Long> LAST_BREAK_PACKET_TICK = new ConcurrentHashMap<>();

    // Server-thread per-tick global A* budget for LKP investigations
    private static long budgetTick = Long.MIN_VALUE;
    private static int budgetUsed = 0;

    private AlertSyncCache() {
    }

    public static boolean shouldSyncAlertData(UUID mobUuid, AlertData newData, long currentTick) {
        SyncRecord prev = LAST_ALERT_SYNC.get(mobUuid);
        if (prev == null) {
            if (isCompletelyIdle(newData)) {
                LAST_ALERT_SYNC.put(mobUuid, new SyncRecord(newData, currentTick));
                return false;
            }
            LAST_ALERT_SYNC.put(mobUuid, new SyncRecord(newData, currentTick));
            return true;
        }

        AlertData oldData = prev.data();
        if (isCompletelyIdle(oldData) && isCompletelyIdle(newData)) {
            return false;
        }

        if (hasMaterialAlertChange(oldData, newData)) {
            LAST_ALERT_SYNC.put(mobUuid, new SyncRecord(newData, currentTick));
            return true;
        }

        if (!isCompletelyIdle(newData) && (currentTick - prev.tick()) >= ACTIVE_HEARTBEAT_TICKS) {
            LAST_ALERT_SYNC.put(mobUuid, new SyncRecord(newData, currentTick));
            return true;
        }

        return false;
    }

    public static void forceRecordAlertSync(UUID mobUuid, AlertData data, long currentTick) {
        LAST_ALERT_SYNC.put(mobUuid, new SyncRecord(data, currentTick));
    }

    public static boolean isCompletelyIdle(AlertData data) {
        return data.state() == AlertData.IDLE
                && !data.canSeeAnyone()
                && !data.willFighting()
                && data.primaryTarget().isEmpty()
                && data.lastKnownPos().isEmpty()
                && data.targetAwareness().isEmpty()
                && data.targetStates().isEmpty()
                && data.targetMemoryTicks().isEmpty();
    }

    public static boolean hasMaterialAlertChange(AlertData oldData, AlertData newData) {
        if (oldData.state() != newData.state()) return true;
        if (oldData.canSeeAnyone() != newData.canSeeAnyone()) return true;
        if (oldData.willFighting() != newData.willFighting()) return true;
        if (!Objects.equals(oldData.primaryTarget(), newData.primaryTarget())) return true;
        if (!Objects.equals(oldData.targetStates(), newData.targetStates())) return true;

        Optional<Vec3> oldLkp = oldData.lastKnownPos();
        Optional<Vec3> newLkp = newData.lastKnownPos();
        if (oldLkp.isPresent() != newLkp.isPresent()) return true;
        if (oldLkp.isPresent() && oldLkp.get().distanceToSqr(newLkp.get()) >= LKP_EPSILON_SQR) return true;

        Map<UUID, Float> oldAw = oldData.targetAwareness();
        Map<UUID, Float> newAw = newData.targetAwareness();
        if (oldAw.size() != newAw.size()) return true;
        for (Map.Entry<UUID, Float> entry : newAw.entrySet()) {
            Float oldVal = oldAw.get(entry.getKey());
            if (oldVal == null) return true;
            float newVal = entry.getValue();
            if ((oldVal <= 0.0F) != (newVal <= 0.0F)) return true;
            if ((oldVal >= 100.0F) != (newVal >= 100.0F)) return true;
            if (Math.abs(newVal - oldVal) >= AWARENESS_EPSILON) return true;
        }
        return false;
    }

    /**
     * Checks whether a mob is allowed to run an expensive A* pathfinding query right now.
     * NEVER allows navDone==true to bypass cooldown/backoff (which was the #1 server-thread killer
     * whenever an LKP was unreachable behind a wall/ledge).
     */
    public static boolean tryAcquireRepathPermit(
            UUID mobUuid,
            double targetX,
            double targetY,
            double targetZ,
            long currentTick,
            boolean navDone,
            boolean navStuck
    ) {
        PathState state = PATH_STATES.get(mobUuid);
        if (state != null) {
            double dx = targetX - state.lastTargetX;
            double dy = targetY - state.lastTargetY;
            double dz = targetZ - state.lastTargetZ;
            double targetMovedSqr = dx * dx + dy * dy + dz * dz;
            long ticksSinceLast = currentTick - state.lastAttemptTick;

            if (targetMovedSqr >= TARGET_MOVE_REPATH_DIST_SQR) {
                // Even if the target moved significantly, enforce a hard floor cooldown
                if (ticksSinceLast < MOVED_TARGET_MIN_COOLDOWN_TICKS) {
                    return false;
                }
            } else {
                // Target hasn't moved much: strictly honor nextAllowedTick (which includes failure backoff)
                if (currentTick < state.nextAllowedTick) {
                    return false;
                }
                // If still actively following a valid path and not stuck, no need to repath yet
                if (!navDone && !navStuck && ticksSinceLast < (BASE_REPATH_COOLDOWN_TICKS * 2L)) {
                    return false;
                }
            }
        }

        // Enforce per-tick global A* budget across all mobs so MSPT cannot spike under mob crowds
        if (!consumeGlobalPathBudget(currentTick)) {
            return false;
        }

        return true;
    }

    public static void recordRepathOutcome(
            UUID mobUuid,
            double targetX,
            double targetY,
            double targetZ,
            long currentTick,
            boolean reachedOrValidPath
    ) {
        PathState prev = PATH_STATES.get(mobUuid);
        int failures;
        long cooldown;
        if (reachedOrValidPath) {
            failures = 0;
            cooldown = BASE_REPATH_COOLDOWN_TICKS;
        } else {
            failures = (prev != null ? prev.consecutiveFailures : 0) + 1;
            // Exponential backoff: 40t (2s) -> 80t (4s) -> 160t (8s)
            long shift = Math.min(2, failures - 1);
            cooldown = Math.min(FAIL_BACKOFF_MAX_TICKS, FAIL_BACKOFF_BASE_TICKS << shift);
        }

        PATH_STATES.put(mobUuid, new PathState(
                targetX,
                targetY,
                targetZ,
                currentTick,
                currentTick + cooldown,
                failures,
                reachedOrValidPath
        ));
    }

    public static int getConsecutivePathFailures(UUID mobUuid) {
        PathState state = PATH_STATES.get(mobUuid);
        return state != null ? state.consecutiveFailures : 0;
    }

    public static boolean hasPathState(UUID mobUuid) {
        return PATH_STATES.containsKey(mobUuid);
    }

    public static void resetPathState(UUID mobUuid) {
        PATH_STATES.remove(mobUuid);
    }

    /**
     * Legacy convenience wrapper kept for test compatibility.
     */
    public static boolean shouldRepath(UUID mobUuid, double targetX, double targetY, double targetZ, long currentTick, boolean navDone) {
        boolean permitted = tryAcquireRepathPermit(mobUuid, targetX, targetY, targetZ, currentTick, navDone, false);
        if (permitted) {
            recordRepathOutcome(mobUuid, targetX, targetY, targetZ, currentTick, true);
        }
        return permitted;
    }

    private static synchronized boolean consumeGlobalPathBudget(long currentTick) {
        if (budgetTick != currentTick) {
            budgetTick = currentTick;
            budgetUsed = 0;
        }
        if (budgetUsed >= MAX_LKP_PATHFINDS_PER_TICK) {
            return false;
        }
        budgetUsed++;
        return true;
    }

    public static void clearMob(UUID mobUuid) {
        LAST_ALERT_SYNC.remove(mobUuid);
        PATH_STATES.remove(mobUuid);
    }

    public static boolean shouldSyncCrawl(UUID playerUuid, boolean crawling) {
        Boolean prev = LAST_CRAWL_STATE.put(playerUuid, crawling);
        return prev == null || prev != crawling;
    }

    public static void clearPlayer(UUID playerUuid) {
        LAST_CRAWL_STATE.remove(playerUuid);
        LAST_SPEED_PACKET_TICK.remove(playerUuid);
        LAST_BREAK_PACKET_TICK.remove(playerUuid);
    }

    public static boolean acceptSpeedPacket(UUID playerUuid, long gameTime) {
        Long prev = LAST_SPEED_PACKET_TICK.put(playerUuid, gameTime);
        return prev == null || prev != gameTime;
    }

    public static boolean acceptBreakPacket(UUID playerUuid, long gameTime) {
        Long prev = LAST_BREAK_PACKET_TICK.put(playerUuid, gameTime);
        return prev == null || prev != gameTime;
    }

    public static void clearAll() {
        LAST_ALERT_SYNC.clear();
        PATH_STATES.clear();
        LAST_CRAWL_STATE.clear();
        LAST_SPEED_PACKET_TICK.clear();
        LAST_BREAK_PACKET_TICK.clear();
        synchronized (AlertSyncCache.class) {
            budgetTick = Long.MIN_VALUE;
            budgetUsed = 0;
        }
    }
}
