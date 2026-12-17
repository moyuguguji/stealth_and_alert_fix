package com.stealthandalertfix.event;

import com.stealthandalertfix.StealthAndAlertFix;
import com.stealthandalertfix.assassination.AssassinationDamageCalculator;
import com.stealthandalertfix.assassination.AssassinationEntityStateTracker;
import com.stealthandalertfix.assassination.AssassinationLockManager;
import com.stealthandalertfix.attribute.FixAttributes;
import com.stealthandalertfix.compat.TwilightForestFixCompat;
import com.stealthandalertfix.network.S2CPlayerCrawlSyncPacket;
import com.stealthandalertfix.perf.AlertSyncCache;
import com.stealthandalertfix.perf.ConditionParseCache;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.ItemAttributeModifierEvent;
import net.neoforged.neoforge.event.entity.EntityAttributeModificationEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingFallEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.rev.stealthandalert.attachment.AlertSoundData;
import net.rev.stealthandalert.attachment.ModAttachments;
import net.rev.stealthandalert.attribute.ModAttributes;
import net.rev.stealthandalert.common.animation.AssassinationManager;
import net.rev.stealthandalert.damagetype.ModDamageTypes;
import net.rev.stealthandalert.event.ModEvents;
import net.rev.stealthandalert.event.StealthSoundEvent;
import net.rev.stealthandalert.event.StealthSoundEvents;
import net.rev.stealthandalert.network.S2CSoundPacket;

import java.lang.reflect.Field;
import java.util.Collection;
import java.util.Map;

public final class FixCommonEvents {
    private FixCommonEvents() {
    }

    @EventBusSubscriber(modid = StealthAndAlertFix.MOD_ID)
    public static final class ModBusEvents {
        @SubscribeEvent
        public static void onEntityAttributeModification(EntityAttributeModificationEvent event) {
            event.add(EntityType.PLAYER, FixAttributes.ASSASSINATION_DAMAGE_MULTIPLIER);
        }
    }

    @EventBusSubscriber(modid = StealthAndAlertFix.MOD_ID)
    public static final class GameBusEvents {
        /**
         * Twilight Forest compatibility: when an equipment item has Emperor's Cloth (twilightforest:emperors_cloth),
         * strip ALL stealth_and_alert:visibility attribute modifiers (both innate/modded modifiers and armor penalties).
         */
        @SubscribeEvent(priority = EventPriority.LOWEST)
        public static void onItemAttributeModifiers(ItemAttributeModifierEvent event) {
            if (TwilightForestFixCompat.hasEmperorsCloth(event.getItemStack())) {
                event.removeAllModifiersFor(ModAttributes.VISIBILITY);
            }
        }

        /**
         * Prevents assassination damage type (which carries bypasses_invulnerability in base mod)
         * from killing creative/spectator players or genuinely invulnerable entities.
         */
        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void onAssassinationIncomingDamage(LivingIncomingDamageEvent event) {
            if (!event.getSource().is(ModDamageTypes.ASSASSINATION)) return;
            LivingEntity target = event.getEntity();
            if (target instanceof Player player && (player.isCreative() || player.isSpectator())) {
                event.setCanceled(true);
                return;
            }
            if (AssassinationEntityStateTracker.wasOriginallyInvulnerable(target)) {
                event.setCanceled(true);
            }
        }

        /**
         * Replaces StealthSoundEvents.onPlayerFall (which inspected player.fallDistance in PlayerTickEvent.Post
         * after Minecraft already reset fallDistance to 0).
         */
        @SubscribeEvent
        public static void onLivingFall(LivingFallEvent event) {
            if (!(event.getEntity() instanceof ServerPlayer player)) return;
            if (player.isCreative() || player.isSpectator()) return;
            float distance = event.getDistance();
            if (distance > 0.9F && distance < 5.0F) {
                StealthSoundEvent sEvent = new StealthSoundEvent(
                        StealthSoundEvent.Type.PLAYER_SELF, player.position(), player, 34.0, 3.0, AlertSoundData.LOW
                );
                NeoForge.EVENT_BUS.post(sEvent);
                PacketDistributor.sendToPlayer(player, new S2CSoundPacket(sEvent.volume));
            } else if (distance >= 5.0F) {
                StealthSoundEvent sEvent = new StealthSoundEvent(
                        StealthSoundEvent.Type.PLAYER_SELF, player.position(), player, 45.0, 6.0, AlertSoundData.LOW
                );
                NeoForge.EVENT_BUS.post(sEvent);
                PacketDistributor.sendToPlayer(player, new S2CSoundPacket(sEvent.volume));
            }
        }

        /**
         * Syncs player crawl state to newly tracking clients in multiplayer.
         */
        @SubscribeEvent
        public static void onStartTracking(PlayerEvent.StartTracking event) {
            Entity target = event.getTarget();
            if (target.level().isClientSide()) return;
            if (target instanceof ServerPlayer trackedPlayer && event.getEntity() instanceof ServerPlayer observer) {
                boolean crawling = trackedPlayer.getData(ModAttachments.CRAWL_DATA).isCrawling();
                if (crawling) {
                    PacketDistributor.sendToPlayer(observer, new S2CPlayerCrawlSyncPacket(trackedPlayer.getId(), true));
                }
            }
        }

        @SubscribeEvent
        public static void onEntityLeave(EntityLeaveLevelEvent event) {
            if (event.getLevel().isClientSide()) return;
            AlertSyncCache.clearMob(event.getEntity().getUUID());
        }

        @SubscribeEvent
        public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
            Player player = event.getEntity();
            cleanupPlayerState(player);
        }

        @SubscribeEvent
        public static void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
            Player player = event.getEntity();
            StealthSoundEvents.activeContainers.remove(player.getUUID());
            AlertSyncCache.clearPlayer(player.getUUID());
        }

        @SubscribeEvent
        public static void onLivingDeath(LivingDeathEvent event) {
            if (event.getEntity().level().isClientSide()) return;
            if (event.getEntity() instanceof Player player) {
                StealthSoundEvents.activeContainers.remove(player.getUUID());
                AssassinationDamageCalculator.endSession(player);
            }
            AlertSyncCache.clearMob(event.getEntity().getUUID());
        }

        @SubscribeEvent
        public static void onServerStopped(ServerStoppedEvent event) {
            AssassinationLockManager.clearAll();
            AssassinationEntityStateTracker.clearAll();
            AssassinationDamageCalculator.clearAll();
            AlertSyncCache.clearAll();
            ConditionParseCache.clearAll();
            StealthSoundEvents.activeContainers.clear();

            clearStaticCollection(AssassinationManager.class, "SERVER_SESSIONS");
            clearStaticMap(ModEvents.class, "LISTENERS");
        }

        private static void cleanupPlayerState(Player player) {
            StealthSoundEvents.activeContainers.remove(player.getUUID());
            AssassinationDamageCalculator.endSession(player);
            AlertSyncCache.clearPlayer(player.getUUID());
        }

        private static void clearStaticMap(Class<?> clazz, String fieldName) {
            try {
                Field f = clazz.getDeclaredField(fieldName);
                f.setAccessible(true);
                if (f.get(null) instanceof Map<?, ?> map) {
                    map.clear();
                }
            } catch (Throwable ignored) {
            }
        }

        private static void clearStaticCollection(Class<?> clazz, String fieldName) {
            try {
                Field f = clazz.getDeclaredField(fieldName);
                f.setAccessible(true);
                if (f.get(null) instanceof Collection<?> col) {
                    col.clear();
                }
            } catch (Throwable ignored) {
            }
        }
    }
}
