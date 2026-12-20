# Stealth and Alert Fix & Rebalance (`stealth_and_alert_fix`)

[中文](#中文简介) | [English](#english)

---

## 中文简介

适用于 **Minecraft 1.21.1 (NeoForge)** 的 [Stealth and Alert](https://github.com/RedGhostRev/Stealth-and-Alert)（`>= 0.1.2-beta.6`）附属修复与平衡性调整模组。

在不改变原有潜行玩法意图的前提下，提供关键崩溃与兼容性修复、基于属性的暗杀伤害重做、客户端 HUD 合批渲染以及服务端寻路/同步性能优化。

### 核心功能
1. **基于属性的暗杀伤害重做**：
   - 新增可同步玩家属性 `stealth_and_alert_fix:assassination_damage_multiplier`（默认 `2.0`，范围 `0.0 ~ 1024.0`）。
   - 将原本的 `Integer.MAX_VALUE` 秒杀与按最大生命值百分比拆分替换为：
     ```text
     总伤害 = (武器攻击伤害 [含附魔与物品加成] + 暗杀伤害属性) * 暗杀伤害倍率
     ```
   - 完整触发原版与模组武器附魔、攻击钩子及耐久损耗，并在多段暗杀动画间保持总伤害守恒。
2. **关键 Bug、安全与兼容性修复**：
   - 修复 `FightForOwnerCondition` 空指针崩溃、`CuriosCompat` 劫持其他 Curios 物品问题、专用服务端崩溃问题。
   - **暮色森林皇帝新衣（`twilightforest:emperors_cloth`）兼容**：移除附带皇帝新衣的装备与饰品上的**全部**原生、模组及护甲惩罚 `stealth_and_alert:visibility` 属性修饰符。
   - 修复警报降级后怪物不脱战、`StealthEngine` 主目标竞争与锁死、多人匍匐姿态同步、数据包校验漏洞及多种声音/光照/视野计算问题。
3. **客户端与服务端性能优化**：
   - 对 `SoundWaveOverlay`、`AlertIndicatorOverlay`、`VisibilityBarOverlay` 进行合批绘制，大幅减少 Draw Call 与 flush 次数，并对射线检测做 20Hz 缓存。
   - 修复不可达 LKP 的每 tick A* 寻路死循环，引入退避冷却、每 tick 全局预算（`4/tick`）、脏检查同步包与静态缓存清理。
   - **杜绝区块边缘主线程同步阻塞加载（v1.0.5）**：重构 `isFullyHiddenByEnvironment` / `calculateVisibility`（先对脚下 `center` 短路、消除 `BlockPos[]` 分配并使用 `getChunkNow` 跳过未加载邻近区块），同时加固 `reactToSound`（区块缓存 + 非阻塞读）、`CommonUtils#isLineClear`（2D DDA 线段区块加载检查）与 `AlertActionHandler#getDownBlockPos`，并修复 `ModEvents#onEntityJoin` 重复注册时的监听器泄漏。

### 从源码构建
1. 将编译好的 `stealth_and_alert-1.21.1-NeoForge-0.1.2-beta.6.jar`（或更高兼容版本）放入 `libs/` 目录。
2. 运行 `./gradlew build`，产物位于 `build/libs/`。

### 许可证
MIT License

---

## English

Minecraft **1.21.1 (NeoForge)** addon mod for [Stealth and Alert](https://github.com/RedGhostRev/Stealth-and-Alert) (`>= 0.1.2-beta.6`).

Provides critical crash & compatibility fixes, an attribute-driven assassination damage rework, client HUD draw-call batching, and server-side pathfinding/sync performance optimizations without altering intended stealth gameplay.

### Key Features

#### 1. Attribute-Based Assassination Damage Rework
- Adds a syncable player attribute: `stealth_and_alert_fix:assassination_damage_multiplier` (default `2.0`, range `0.0 ~ 1024.0`).
- Replaces the original `Integer.MAX_VALUE` instant-kill & max-HP percentage split hits with:
  ```text
  Total Damage = (Weapon Attack Damage [with Enchantments & Item Bonuses] + Assassination Damage Attribute) * Assassination Damage Multiplier
  ```
- Fully triggers vanilla & modded weapon enchantments (`EnchantmentHelper.modifyDamage`, `doPostAttackEffectsWithItemSource`, e.g., Sharpness, Smite, Bane of Arthropods, Fire Aspect, Wind Burst) as well as weapon attack hooks & durability.
- Conserves total damage across multi-hit assassination animations and immediately aggros surviving `#seekers` targets.

#### 2. Critical Bug, Security & Compatibility Fixes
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

#### 3. Client & Server Performance Optimizations
- **Client HUD Batching**: Consolidates `SoundWaveOverlay` (up to 450+ `fill()` draw calls -> **1 draw call**), `AlertIndicatorOverlay` (up to 60~180 `blit()` calls + 2N `flush()` -> **max 2 draw calls, 0 flushes**), and `VisibilityBarOverlay` (10 `blit()` + 2 `flush()` -> **4 batched draw calls, 0 flushes**); caches `AssassinationOverlay` & `MarkOverlay` raycasts at 20 Hz.
- **Server Thread & Network**:
  - Fixes unreachable-LKP every-tick A* pathfinding loop via minimum cooldown, exponential backoff (`40t -> 80t -> 160t`), early Phase-2 fallback, per-tick global A* budget (`4/tick`), and combat AI de-duplication.
  - Deduplicates `StealthSoundEventHandler` double registration, dirty-checks `S2CAlertDataPacket` & `S2CCrawlPacket`, caches condition entity/item parsing & Iron's Spellbooks reflection, staggers idle far-mob LOS scans, and cleans up all static caches on logout/server stop.
  - **Eliminates Synchronous Chunk-Load Main-Thread Stalls (v1.0.5)**: Replaces `isFullyHiddenByEnvironment` / `calculateVisibility` neighbor reads with zero-allocation `center`-first short-circuiting and non-blocking `getChunkNow` lookups (fixing 31%–40% spikes during chunk traversal); hardens `reactToSound` (chunk-cached non-blocking raymarch), `CommonUtils#isLineClear` (2D DDA chunk-loaded check), and `AlertActionHandler#getDownBlockPos`; removes stale `DynamicGameEventListener` entries on duplicate `ModEvents#onEntityJoin`.

### Building from Source
1. Place a compiled `stealth_and_alert-1.21.1-NeoForge-0.1.2-beta.6.jar` (or newer compatible JAR) into the `libs/` directory.
2. Run:
   ```bash
   ./gradlew build
   ```
3. The built JAR will be in `build/libs/`.

### License
MIT
