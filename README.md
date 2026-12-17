# Stealth and Alert Fix & Rebalance (`stealth_and_alert_fix`)

Minecraft **1.21.1 (NeoForge)** addon mod for [Stealth and Alert](https://github.com/RedGhostRev/Stealth-and-Alert) (`>= 0.1.2-beta.6`).

Provides critical crash & compatibility fixes, an attribute-driven assassination damage rework, client HUD draw-call batching, and server-side pathfinding/sync performance optimizations without altering intended stealth gameplay.

## Key Features

### 1. Attribute-Based Assassination Damage Rework
- Adds a syncable player attribute: `stealth_and_alert_fix:assassination_damage_multiplier` (default `2.0`, range `0.0 ~ 1024.0`).
- Replaces the original `Integer.MAX_VALUE` instant-kill & max-HP percentage split hits with:
  ```text
  Total Damage = (Weapon Attack Damage [with Enchantments & Item Bonuses] + Assassination Damage Attribute) * Assassination Damage Multiplier
  ```
- Fully triggers vanilla & modded weapon enchantments (`EnchantmentHelper.modifyDamage`, `doPostAttackEffectsWithItemSource`, e.g., Sharpness, Smite, Bane of Arthropods, Fire Aspect, Wind Burst) as well as weapon attack hooks & durability.
- Conserves total damage across multi-hit assassination animations and immediately aggros surviving `#seekers` targets.

### 2. Critical Bug, Security & Compatibility Fixes
- **Crash & Compatibility**:
  - Fixes guaranteed NPE in `FightForOwnerCondition` when owner `EVENT_LISTENER_DATA` has no entry yet.
  - Fixes `CuriosCompat` blanket `BuiltInRegistries.ITEM` `ICurio` registration hijacking all other Curios mods (replaced with `CurioAttributeModifierEvent`).
  - Twilight Forest Emperor's Cloth (`twilightforest:emperors_cloth`) compat: strips **all** innate, modded, and armor-penalty `stealth_and_alert:visibility` modifiers from equipment (and Curios items) bearing Emperor's Cloth instead of leaving a `+0%` or innate visibility modifier behind.
  - Fixes dedicated server crashes in `DebugWandItem`, `ConfigChangeHandler`, `S2CSoundPacket`, and `JadeCompat`.
  - Replaces unsynchronized `AssassinationHandler.LOCKED_TARGETS` with thread-safe, dimension-scoped `AssassinationLockManager`.
- **Stealth, Alert & Multiplayer**:
  - Fixes dead-code target clearing in `AlertActionHandler` where mobs never dropped vanilla aggro on de-escalation.
  - Fixes `StealthEngine` primary target competition, unseen-target starvation, and `trackingTicks == 0` lockup.
  - Fixes `StealthEvents` stale `setData()` packet sync, `FIGHTING` target-switch leak, and adds multiplayer crawl pose sync (`S2CPlayerCrawlSyncPacket`).
  - Fixes `C2SAssassinationPacket` unauthorized target unlock exploit & failure-retaliation order; hardens `C2SSpeedPacket`/`C2SBreakPacket` validation; blocks assassinating creative/spectator/originally-invulnerable targets; preserves original `NoAI` & `Invulnerable` flags of targets and mounts.
  - Fixes `StealthSoundEvents` fall sound (`LivingFallEvent`), Ender Chest open/close sound, double `SOUND_MULTIPLIER`, farmland/slab daylight visibility exploit, Nether/End non-monotonic light, `ProtectOthersCondition` missing-entity fallback to `minecraft:pig`, `isWithinFOV` NaN/overhead bugs, Trident animation duration swap, and debug overlay `%d`/`%.1f%%` formatting.

### 3. Client & Server Performance Optimizations
- **Client HUD Batching**: Consolidates `SoundWaveOverlay` (up to 450+ `fill()` draw calls -> **1 draw call**), `AlertIndicatorOverlay` (up to 60~180 `blit()` calls + 2N `flush()` -> **max 2 draw calls, 0 flushes**), and `VisibilityBarOverlay` (10 `blit()` + 2 `flush()` -> **4 batched draw calls, 0 flushes**); caches `AssassinationOverlay` & `MarkOverlay` raycasts at 20 Hz.
- **Server Thread & Network**:
  - Fixes unreachable-LKP every-tick A* pathfinding loop via minimum cooldown, exponential backoff (`40t -> 80t -> 160t`), early Phase-2 fallback, per-tick global A* budget (`4/tick`), and combat AI de-duplication.
  - Deduplicates `StealthSoundEventHandler` double registration, dirty-checks `S2CAlertDataPacket` & `S2CCrawlPacket`, caches condition entity/item parsing & Iron's Spellbooks reflection, staggers idle far-mob LOS scans, and cleans up all static caches on logout/server stop.

## Building from Source

1. Place a compiled `stealth_and_alert-1.21.1-NeoForge-0.1.2-beta.6.jar` (or newer compatible JAR) into the `libs/` directory.
2. Run:
   ```bash
   ./gradlew build
   ```
3. The built JAR will be in `build/libs/`.

## License

MIT
