package com.stealthandalertfix;

import com.stealthandalertfix.assassination.AssassinationDamageCalculator;
import com.stealthandalertfix.attribute.FixAttributes;
import com.stealthandalertfix.perf.AlertSyncCache;
import com.stealthandalertfix.perf.ChunkSafeAccess;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;
import net.rev.stealthandalert.attachment.AlertData;
import net.rev.stealthandalert.common.animation.AssassinationScriptFactory;
import net.rev.stealthandalert.common.animation.script.trident.TridentImpaleDualScript;
import net.rev.stealthandalert.common.animation.script.trident.TridentImpaleScript;
import net.rev.stealthandalert.util.AssassinationHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class AssassinationAndPerfTest {
    @BeforeEach
    void resetCaches() {
        AlertSyncCache.clearAll();
    }

    @Test
    void testAssassinationFormulaDefaultMultiplier() {
        // (weaponDamage 8.5 + assassinationDamage 4.5) * 2.0 = 26.0
        float result = AssassinationDamageCalculator.computeTotalAssassinationDamage(
                8.5F, 4.5F, FixAttributes.DEFAULT_ASSASSINATION_DAMAGE_MULTIPLIER
        );
        assertEquals(26.0F, result, 1.0E-4F);
    }

    @Test
    void testAssassinationFormulaCustomMultiplierAndEdgeCases() {
        assertEquals(45.0F, AssassinationDamageCalculator.computeTotalAssassinationDamage(10.0F, 5.0F, 3.0D), 1.0E-4F);
        assertEquals(0.0F, AssassinationDamageCalculator.computeTotalAssassinationDamage(10.0F, 5.0F, 0.0D), 1.0E-4F);
        assertEquals(0.0F, AssassinationDamageCalculator.computeTotalAssassinationDamage(-5.0F, -2.0F, 2.0D), 1.0E-4F);
        // NaN multiplier falls back to default 2.0
        assertEquals(20.0F, AssassinationDamageCalculator.computeTotalAssassinationDamage(6.0F, 4.0F, Double.NaN), 1.0E-4F);
    }

    @Test
    void testMultiHitSplitNeverExceedsBudgetOrKillsEarly() {
        float total = AssassinationDamageCalculator.computeTotalAssassinationDamage(10.0F, 10.0F, 2.0D); // 40.0
        float dealt = 0.0F;
        float bossHealth = 500.0F;

        // Simulate 4 split hits of 15% each (e.g., DaggerSlitAndStabDualScript)
        for (int i = 0; i < 4; i++) {
            float hit = AssassinationDamageCalculator.computeSplitHitDamage(total, dealt, 0.15F, bossHealth);
            assertTrue(hit > 0.0F);
            dealt += hit;
            bossHealth -= hit;
        }
        // Cumulative split hits must stay <= 60% of total (never percentage of boss max HP!)
        assertTrue(dealt <= total * 0.60F + 1.0E-3F);
        float finishingHit = Math.max(0.0F, total - dealt);
        assertEquals(total, dealt + finishingHit, 1.0E-3F);

        // Low-HP target: split hit must leave at least 1 HP for finishing strike
        float lowHpSplit = AssassinationDamageCalculator.computeSplitHitDamage(40.0F, 0.0F, 0.50F, 5.0F);
        assertEquals(4.0F, lowHpSplit, 1.0E-3F);
    }

    @Test
    void testAlertSyncCacheSuppressesIdleSpamAndEmitsMaterialChanges() {
        UUID mobId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();

        AlertData idle = new AlertData(
                AlertData.IDLE,
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Optional.empty(),
                Optional.empty(),
                0,
                800,
                false,
                false
        );

        // Idle mob should emit 0 packets
        assertFalse(AlertSyncCache.shouldSyncAlertData(mobId, idle, 1L));
        assertFalse(AlertSyncCache.shouldSyncAlertData(mobId, idle, 2L));
        assertFalse(AlertSyncCache.shouldSyncAlertData(mobId, idle, 100L));

        // Transition to SUSPICIOUS with 12.0 awareness triggers immediate sync
        AlertData suspicious = new AlertData(
                AlertData.SUSPICIOUS,
                Map.of(playerId, 12.0F),
                Map.of(playerId, AlertData.AWARE),
                Map.of(playerId, 0),
                Map.of(),
                Optional.empty(),
                Optional.of(playerId),
                0,
                800,
                true,
                false
        );
        assertTrue(AlertSyncCache.shouldSyncAlertData(mobId, suspicious, 101L));

        // Tiny awareness delta (< 0.5) within heartbeat window is suppressed
        AlertData tinyChange = new AlertData(
                AlertData.SUSPICIOUS,
                Map.of(playerId, 12.2F),
                Map.of(playerId, AlertData.AWARE),
                Map.of(playerId, 0),
                Map.of(),
                Optional.empty(),
                Optional.of(playerId),
                0,
                800,
                true,
                false
        );
        assertFalse(AlertSyncCache.shouldSyncAlertData(mobId, tinyChange, 102L));

        // Larger awareness delta (>= 0.5) triggers immediate sync
        AlertData materialChange = new AlertData(
                AlertData.SUSPICIOUS,
                Map.of(playerId, 13.0F),
                Map.of(playerId, AlertData.AWARE),
                Map.of(playerId, 0),
                Map.of(),
                Optional.empty(),
                Optional.of(playerId),
                0,
                800,
                true,
                false
        );
        assertTrue(AlertSyncCache.shouldSyncAlertData(mobId, materialChange, 103L));
    }

    @Test
    void testPathfindAndPacketThrottling() {
        UUID mobId = UUID.randomUUID();
        // Initial path succeeds -> 20t cooldown even if navDone becomes true next tick
        assertTrue(AlertSyncCache.tryAcquireRepathPermit(mobId, 10, 64, 10, 100L, true, false));
        AlertSyncCache.recordRepathOutcome(mobId, 10, 64, 10, 100L, true);
        assertFalse(AlertSyncCache.tryAcquireRepathPermit(mobId, 10.2, 64, 10.2, 101L, true, false));
        assertFalse(AlertSyncCache.tryAcquireRepathPermit(mobId, 10.2, 64, 10.2, 119L, true, false));
        assertTrue(AlertSyncCache.tryAcquireRepathPermit(mobId, 10.2, 64, 10.2, 120L, true, false));

        // Exponential backoff on unreachable target: 40t -> 80t -> 160t
        AlertSyncCache.recordRepathOutcome(mobId, 10.2, 64, 10.2, 120L, false);
        assertEquals(1, AlertSyncCache.getConsecutivePathFailures(mobId));
        assertFalse(AlertSyncCache.tryAcquireRepathPermit(mobId, 10.2, 64, 10.2, 159L, true, true));
        assertTrue(AlertSyncCache.tryAcquireRepathPermit(mobId, 10.2, 64, 10.2, 160L, true, true));

        AlertSyncCache.recordRepathOutcome(mobId, 10.2, 64, 10.2, 160L, false);
        assertEquals(2, AlertSyncCache.getConsecutivePathFailures(mobId));
        assertFalse(AlertSyncCache.tryAcquireRepathPermit(mobId, 10.2, 64, 10.2, 239L, true, true));
        assertTrue(AlertSyncCache.tryAcquireRepathPermit(mobId, 10.2, 64, 10.2, 240L, true, true));

        // Global per-tick A* budget caps at 4 pathfinds per tick across all mobs
        long crowdedTick = 500L;
        for (int i = 0; i < 4; i++) {
            assertTrue(AlertSyncCache.tryAcquireRepathPermit(UUID.randomUUID(), i, 64, i, crowdedTick, true, false));
        }
        assertFalse(AlertSyncCache.tryAcquireRepathPermit(UUID.randomUUID(), 99, 64, 99, crowdedTick, true, false));
        // Next tick refreshes budget
        assertTrue(AlertSyncCache.tryAcquireRepathPermit(UUID.randomUUID(), 99, 64, 99, crowdedTick + 1, true, false));

        UUID playerId = UUID.randomUUID();
        assertTrue(AlertSyncCache.acceptSpeedPacket(playerId, 50L));
        assertFalse(AlertSyncCache.acceptSpeedPacket(playerId, 50L));
        assertTrue(AlertSyncCache.acceptSpeedPacket(playerId, 51L));
    }

    @Test
    void testChunkSegmentTraversalCoversAllIntersectedChunks() {
        // Same chunk
        Set<Long> same = new HashSet<>();
        assertTrue(ChunkSafeAccess.visitChunksAlongSegment(2.5, 3.5, 14.9, 15.1,
                (cx, cz) -> same.add((((long) cx) << 32) | (cz & 0xFFFFFFFFL))));
        assertEquals(Set.of(0L), same);

        // Horizontal across 3 chunks including negative coordinates
        Set<Long> horiz = new HashSet<>();
        assertTrue(ChunkSafeAccess.visitChunksAlongSegment(-20.0, 5.0, 20.0, 5.0,
                (cx, cz) -> horiz.add((((long) cx) << 32) | (cz & 0xFFFFFFFFL))));
        assertEquals(Set.of(
                (((long) -2) << 32),
                (((long) -1) << 32),
                0L,
                (((long) 1) << 32)
        ), horiz);

        // Exact chunk corner crossing (0,0) -> (32,32) must probe both orthogonal neighbors (1,0) and (0,1)
        Set<Long> corner = new HashSet<>();
        assertTrue(ChunkSafeAccess.visitChunksAlongSegment(8.0, 8.0, 24.0, 24.0,
                (cx, cz) -> corner.add((((long) cx) << 32) | (cz & 0xFFFFFFFFL))));
        assertTrue(corner.contains(0L));
        assertTrue(corner.contains((((long) 1) << 32)));
        assertTrue(corner.contains(1L));
        assertTrue(corner.contains((((long) 1) << 32) | 1L));

        // Early abort when encountering an unloaded chunk
        Set<Long> aborted = new HashSet<>();
        assertFalse(ChunkSafeAccess.visitChunksAlongSegment(1.0, 1.0, 64.0, 1.0, (cx, cz) -> {
            aborted.add((((long) cx) << 32) | (cz & 0xFFFFFFFFL));
            return cx != 2;
        }));
        assertFalse(aborted.contains((((long) 3) << 32)));
        assertFalse(aborted.contains((((long) 4) << 32)));
    }

    @Test
    void testMultiplierAttributeAndAllCommonMixinsApplyCleanly() throws Exception {
        // Verify new attribute is registered, syncable, default 2.0, and attached to Player
        assertNotNull(FixAttributes.ASSASSINATION_DAMAGE_MULTIPLIER.get());
        assertEquals(2.0D, FixAttributes.ASSASSINATION_DAMAGE_MULTIPLIER.get().getDefaultValue(), 1.0E-6D);
        assertTrue(FixAttributes.ASSASSINATION_DAMAGE_MULTIPLIER.get().isClientSyncable());
        assertEquals(
                2.0D,
                DefaultAttributes.getSupplier(EntityType.PLAYER).getBaseValue(FixAttributes.ASSASSINATION_DAMAGE_MULTIPLIER),
                1.0E-6D
        );

        // Verify Mixin-transformed classes load cleanly through ModLauncher + SpongeMixin
        String[] mixinTargetClasses = {
                "net.rev.stealthandalert.util.AlertActionHandler",
                "net.rev.stealthandalert.util.AssassinationHandler",
                "net.rev.stealthandalert.common.animation.AssassinationScriptFactory",
                "net.rev.stealthandalert.event.AssassinationServerEvents",
                "net.rev.stealthandalert.common.animation.AssassinationSession",
                "net.rev.stealthandalert.network.C2SAssassinationPacket",
                "net.rev.stealthandalert.util.CommonUtils",
                "net.rev.stealthandalert.config.ConfigChangeHandler",
                "net.rev.stealthandalert.item.custom.DebugWandItem",
                "net.rev.stealthandalert.common.alert.condition.FightForOwnerCondition",
                "net.rev.stealthandalert.attribute.GlobalVisibilityModifier",
                "net.rev.stealthandalert.common.alert.condition.ItemWearingCondition",
                "net.rev.stealthandalert.event.ModEvents",
                "net.rev.stealthandalert.network.NetworkHandler",
                "net.rev.stealthandalert.common.alert.condition.ProtectOthersCondition",
                "net.rev.stealthandalert.network.S2CSoundPacket",
                "net.rev.stealthandalert.util.StealthEngine",
                "net.rev.stealthandalert.event.StealthEvents",
                "net.rev.stealthandalert.ai.StealthLookAroundGoal",
                "net.rev.stealthandalert.event.StealthSoundEvents",
                "net.rev.stealthandalert.util.StealthUtils",
                "net.rev.stealthandalert.common.animation.script.trident.TridentImpaleScript",
                "net.rev.stealthandalert.common.animation.script.trident.TridentImpaleDualScript"
        };
        for (String className : mixinTargetClasses) {
            assertNotNull(Class.forName(className), "Failed to transform/load " + className);
        }

        // Verify concrete Mixin behavior changes live in JVM
        assertEquals(20L, new TridentImpaleScript(AssassinationHandler.AssassinateHand.RIGHT_HAND).getTotalTicks());
        assertEquals(23L, new TridentImpaleDualScript(AssassinationHandler.AssassinateHand.DUAL_HAND).getTotalTicks());
        assertNull(AssassinationScriptFactory.createScript(null, AssassinationHandler.AssassinateHand.RIGHT_HAND));
    }
}
