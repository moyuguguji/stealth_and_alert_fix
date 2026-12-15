package com.stealthandalertfix.perf;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.rev.stealthandalert.StealthAndAlert;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Caches parsed entity types/tags and item types/tags for ProtectOthersCondition & ItemWearingCondition,
 * eliminating per-tick HashSet allocations and fixing BuiltInRegistries.get() silently falling back to minecraft:pig.
 */
public final class ConditionParseCache {
    public record EntityFilter(Set<EntityType<?>> exactTypes, Set<TagKey<EntityType<?>>> tagTypes) {
        public boolean matches(EntityType<?> type) {
            if (exactTypes.contains(type)) return true;
            for (TagKey<EntityType<?>> tag : tagTypes) {
                if (type.is(tag)) return true;
            }
            return false;
        }
    }

    public record ItemFilter(Set<Item> exactItems, Set<TagKey<Item>> tagItems) {
        public boolean matches(ItemStack stack) {
            if (exactItems.contains(stack.getItem())) return true;
            for (TagKey<Item> tag : tagItems) {
                if (stack.is(tag)) return true;
            }
            return false;
        }
    }

    private static final ConcurrentHashMap<List<String>, EntityFilter> ENTITY_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<List<String>, ItemFilter> ITEM_CACHE = new ConcurrentHashMap<>();

    private ConditionParseCache() {
    }

    public static EntityFilter getEntityFilter(List<String> rawEntries) {
        List<String> key = List.copyOf(rawEntries);
        return ENTITY_CACHE.computeIfAbsent(key, entries -> {
            Set<EntityType<?>> exact = new HashSet<>();
            Set<TagKey<EntityType<?>>> tags = new HashSet<>();
            for (String entry : entries) {
                if (entry == null || entry.isEmpty()) continue;
                if (entry.startsWith("#")) {
                    ResourceLocation rl = ResourceLocation.tryParse(entry.substring(1));
                    if (rl != null) {
                        tags.add(TagKey.create(Registries.ENTITY_TYPE, rl));
                    } else {
                        StealthAndAlert.LOGGER.warn("[stealth_and_alert_fix] Invalid entity tag in condition: {}", entry);
                    }
                } else {
                    ResourceLocation rl = ResourceLocation.tryParse(entry);
                    if (rl != null && BuiltInRegistries.ENTITY_TYPE.containsKey(rl)) {
                        exact.add(BuiltInRegistries.ENTITY_TYPE.get(rl));
                    }
                }
            }
            return new EntityFilter(Set.copyOf(exact), Set.copyOf(tags));
        });
    }

    public static ItemFilter getItemFilter(List<String> rawEntries) {
        List<String> key = List.copyOf(rawEntries);
        return ITEM_CACHE.computeIfAbsent(key, entries -> {
            Set<Item> exact = new HashSet<>();
            Set<TagKey<Item>> tags = new HashSet<>();
            for (String entry : entries) {
                if (entry == null || entry.isEmpty()) continue;
                if (entry.startsWith("#")) {
                    ResourceLocation rl = ResourceLocation.tryParse(entry.substring(1));
                    if (rl != null) {
                        tags.add(TagKey.create(Registries.ITEM, rl));
                    } else {
                        StealthAndAlert.LOGGER.warn("[stealth_and_alert_fix] Invalid item tag in condition: {}", entry);
                    }
                } else {
                    ResourceLocation rl = ResourceLocation.tryParse(entry);
                    if (rl != null && BuiltInRegistries.ITEM.containsKey(rl)) {
                        exact.add(BuiltInRegistries.ITEM.get(rl));
                    }
                }
            }
            return new ItemFilter(Set.copyOf(exact), Set.copyOf(tags));
        });
    }

    public static void clearAll() {
        ENTITY_CACHE.clear();
        ITEM_CACHE.clear();
    }
}
