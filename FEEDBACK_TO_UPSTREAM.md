# Stealth-and-Alert 修复与优化反馈汇总

> 适用原模组版本：`Stealth-and-Alert 1.21.1-NeoForge-0.1.2-beta.6`（`RedGhostRev/Stealth-and-Alert`）  
> 参考修复实现：[stealth_and_alert_fix](https://github.com/moyuguguji/stealth_and_alert_fix)（`v1.0.5`）

本文档汇总了在排查与编写修复附属 `stealth_and_alert_fix`（`v1.0.0` ~ `v1.0.5`）过程中发现并修复的全部性能问题、崩溃/泄漏/兼容性问题、核心玩法 Bug、联机安全校验问题，以及可选的平衡性调整建议，方便直接作为 Issue 或反馈提交给原模组作者。

---

## 一、严重性能问题（主要瓶颈）

### 1. 【主线程 31%–40% 尖刺】`isFullyHiddenByEnvironment` 在区块边界触发同步阻塞加载
- **涉及位置**：
  - `StealthUtils#isInLargeTallGrassPatch` / `is2x2TallGrassBlock`
  - `StealthUtils#isInLargeShortGrassPatch` / `is2x2ShortGrassBlock`
- **实测数据（Spark）**：
  - `profile-2026-12-21_05.28.48.sparkprofile`（总采样 `20692.0ms`）：**`31.08%`（`6432.0ms`）**
  - `profile-2026-12-21_05.31.05.sparkprofile`（总采样 `16412.0ms`）：**`39.70%`（`6516.0ms`）**
  - 调用栈：
    ```text
    StealthEvents.onPlayerTick
     └─ StealthUtils.calculateVisibility
         └─ StealthUtils.isFullyHiddenByEnvironment
             └─ StealthUtils.isInLargeTallGrassPatch
                 └─ StealthUtils.is2x2TallGrassBlock
                     └─ Level.getBlockState
                         └─ ServerChunkCache.getChunk (同步阻塞等待区块加载)
                             └─ ServerChunkCache$MainThreadExecutor.managedBlock
    ```
- **原因**：每 tick 扫描玩家周围 `3×3` 水平范围时直接调用 `level.getBlockState(...)`，未检查邻近区块是否已加载；同时每次创建多个 `BlockPos[]` 数组，且不先短路检查脚下 `center`，重复查询重叠格子。
- **修复建议**：
  1. 先检查脚下 `center` 自身，不满足条件立即返回（覆盖绝大多数 tick）。
  2. 复用 `BlockPos.MutableBlockPos` 并按需懒查邻格，每格最多读取一次。
  3. 改用 `level.getChunkSource().getChunkNow(cx, cz)` 获取区块，未加载时直接跳过，避免触发 `ServerChunkCache.getChunk` 同步等待。
- **同类未防护读区块点**：
  - `StealthUtils#reactToSound`：步进 `level.getBlockState(mutablePos)` 未检查区块加载状态（且可缓存上一个 `LevelChunk` 减少重复查询）。
  - `CommonUtils#isLineClear`：`level.clip(context)` 跨区块时未提前校验线段涉及区块是否均已加载（可用 2D DDA 预检）。
  - `AlertActionHandler#getDownBlockPos`：顺序写反（先调用 `getBlockState(mutable)`，后检查 `hasChunk`）。
  - `StealthUtils#calculateVisibility`：`level.getBrightness(...)` 未先检查脚部/眼部区块已加载。

### 2. 【主线程 ~20%】不可达 LKP 导致每 tick 执行 worst-case A* 寻路
- **涉及位置**：`AlertActionHandler#investigateLkp`、`AlertActionHandler#execute`
- **实测现象**：多怪警觉战斗状态下 `GroundPathNavigation.createPath` 占服务端主线程约 **`20%`**。
- **原因**：目标不可达时 `nav.isDone()` 恒为 `true`，导致每 tick 重新跑完整 A*；且 `FIGHTING` 状态下仍与原版攻击 AI 争抢 `PathNavigation`。
- **修复建议**：
  1. 在 `nav.isDone()` 时同样强制冷却，并对失败/卡住/部分路径执行指数退避（如 `40t → 80t → 160t`）。
  2. 连续失败 2 次后提前切换至本地搜寻阶段，避免持续 800 tick 反复寻路。
  3. 增加每 tick 全局 A* 寻路预算（如 `4/tick`），控制最坏情况 MSPT。
  4. `FIGHTING` 且原版战斗 AI 已持有存活 `mob.getTarget()` 时跳过 `investigateLkp`。
  5. 随机搜寻路点生成前校验区块已加载且非窒息方块。

### 3. 【客户端 HUD 渲染瓶颈】海量零碎 Draw Call 与每帧射线检测
- **`SoundWaveOverlay#drawSoundWave`**：单帧最多 **`450+`** 次独立 `GuiGraphics.fill()` 调用（每次触发 `flushIfUnmanaged` → `glUseProgram` / `glBufferData` / `glDrawElements`）。预计算 56 条波形参数并合批为单次 `POSITION_COLOR` draw call 后，Spark 占比降至 `0.45%–0.79%`。
- **`AlertIndicatorOverlay#render`**：逐图标 `blit()` + 多次 `flush()`。合批后最多 2 次 draw call、0 次 flush。
- **`VisibilityBarOverlay#render`**：移除多余的 2 次 `flush()` 并合批为单次 `POSITION_TEX_COLOR` draw call。
- **`AssassinationOverlay#render` & `MarkOverlay#render`**：原版每渲染帧（144–240Hz）执行射线与条件检测，建议按游戏 tick（20Hz）缓存结果，并缓存翻译后的提示 `Component` 及宽度。

### 4. 其他服务端 / 网络 / 反射热路径
- **`StealthUtils#processStealthTick`**：
  - 使用 `level.players()` 替代 `getEntitiesOfClass` 区块实体扫描。
  - 空闲且无记忆/声音/范围内玩家时快速退出；远处（> 8 格）完全空闲怪 10Hz 错峰扫描。
  - 复用本 tick 已计算的 `canSee` 结果，避免对 `primaryPlayer` 重复做 7 射线检测。
- **`S2CAlertDataPacket` / `S2CCrawlPacket`**：缺少脏检查，空闲状态下也会高频发包。增加脏检查后空闲 `S2CAlertDataPacket` 可降至 0。
- **`StealthSoundEvents#onPlayerEatOrDrink`**：从每 tick 降频至每 4 tick，并跳过创造/旁观者。
- **`ProtectOthersCondition` / `ItemWearingCondition`**：缓存解析后的实体/物品与标签，避免每 tick 创建 `HashSet` 与解析 `ResourceLocation` / `TagKey`。
- **`IronsSpellbooksCompat#getOwnerUuid`**：缓存 `SummonManager#summonToOwner` 反射 `Field`，避免渲染帧高频反射。
- **`StealthSoundClientEvents#onPlayerBreak`**：`destroyBlockPosField` 每 tick 被重置为 `null`，导致反射缓存失效。

---

## 二、崩溃、内存泄漏与兼容性问题

### 1. 专用服务端崩溃（错误引用客户端类）
- **`DebugWandItem#use`**：在服务端直接操作 `ClientConfigs`（同时会劫持局域网房主配置）。
- **`ConfigChangeHandler`**：未在 `FMLEnvironment.dist.isClient()` 保护下调用 `ClientMarkManager.clear()`。
- **`S2CSoundPacket#handle`**：直接引用客户端 `SoundWaveOverlay` 类。

### 2. 空指针 / 类型转换崩溃
- **`FightForOwnerCondition#test`**：主人 `EVENT_LISTENER_DATA` 尚无 `FightForOwnerCondition.ID` 条目时必崩 NPE。
- **`AssassinationScriptFactory#createScript`**：传入未知或空动画 `ResourceLocation` 时 NPE。
- **`AssassinationSession#abort`**：`player` 或 `target` 为 `null` 时 NPE。
- **`S2CAssassinationPacketClientHandler#handle`**：实体 ID 解析为非 `LivingEntity` 时 `ClassCastException`，且客户端尚未加载目标时会遗留 `isAssassinating = true`。
- **`JadeCompat#getJadeOverlayBottomY`**：`OverlayRenderer.rect` 缺少判空导致渲染线程 NPE。

### 3. 兼容性问题
- **`CuriosCompat#registerCurios`（严重）**：对 `BuiltInRegistries.ITEM` 全量注册 `ICurio` capability，会劫持并破坏其他所有 Curios 饰品模组。建议改用官方 `CurioAttributeModifierEvent` 应用 `curios_assassination_modifier` DataMap。
- **暮色森林皇帝布帛（`twilightforest:emperors_cloth`）**：建议 `GlobalVisibilityModifier#onArmorVisibilityAttribute` 在物品带有 `twilightforest:emperors_cloth` 时跳过添加冗余的 `+0.0` 修饰符（附属同时在 `ItemAttributeModifierEvent` `LOWEST` 优先级和 Curios 事件中移除了该装备上的全部 `stealth_and_alert:visibility` 修饰符）。
- **`AssassinationClientEvents#onItemTooltip`**：当第三方属性模组（如 Apothic Attributes）重排攻击伤害行时，暗杀伤害 tooltip 会消失。

### 4. 内存泄漏与线程安全
- **`AlertSymbolRenderer#onRenderLevelStage`**：`RENDER_QUEUE` 为空时 `cleanLastSeenTicks()` 不可达，且不会清理已切换 `ClientLevel` 的旧 `Mob` 引用，导致严重内存泄漏。
- **`ModEvents#onEntityJoin`**：同一 `Mob` 重复触发时会直接覆盖 `LISTENERS` Map 中的旧 `DynamicGameEventListener` 而未先执行 `remove(level)`。
- **`AssassinationHandler.LOCKED_TARGETS`**：使用非线程安全的 `HashMap` 且未区分维度（建议改为线程安全、按维度隔离的锁管理器）。

---

## 三、核心玩法、状态机与表现 Bug

### 1. 警报脱战与主目标状态机
- **`AlertActionHandler#execute`**：清理原版仇恨的逻辑存在死代码（`if (primary instanceof Player)` 恒真分支），导致怪物降级为 `IDLE`/`SEARCHING` 后不会清除 `mob.getTarget()`。
- **`StealthEngine#updateGlobalContext`**：
  1. 警觉度相等且更近的候选目标未写回 `nextPrimary`。
  2. 不可见但警觉度更高的玩家会清空 `nextPrimary`，导致另一个正被看到的玩家丢失主目标锁定。
  3. `trackingTicks == 0` 时怪物可能永久卡死在 `FIGHTING` 状态。
- **`StealthLookAroundGoal`**：在怪物前往 LKP 搜索路点途中（`isSearchingAround && isMoving`）会打断寻路。
- **`StealthEvents#onMobTarget`**：缺少客户端判空保护，且在战斗中允许原版 AI 切换到隐藏/未追踪的可探测玩家。
- **`StealthEvents#onSeekersHurt` / `onProtectedHurt`**：误将 `setData()` 返回的旧 `AlertData` 发给客户端。
- **`StealthUtils#processStealthTick`**：`targetMemoryTicks` 未并入 `trackedPlayers`，导致远程攻击 `PROTECTED`/幼年生物后下一 tick 记忆被清空。

### 2. 光照、视野与条件判断
- **`StealthUtils#calculateVisibility`**：站在耕地、灵魂沙、土径、下半砖等非完整方块上时，白天光照会被错误算成 `0`（建议取脚部与眼部光照最大值）；下界/末地光照在微弱光源附近非单调递增（建议改用 `Math.max`）。
- **`CommonUtils#isWithinFOV`**：`Math.asin` 未做 `clamp` 存在 `NaN` 风险；正上方/正下方水平方向向量为零导致计算异常；360° 视野存在浮点死区。
- **`ProtectOthersCondition#test`**：找不到模组实体 ID 时 `BuiltInRegistries.get()` 会静默回退成 `minecraft:pig`；且 `lastTime == -1` 在新世界前 19 tick 会误判。
- **`ConfigChangeHandler`**：配置加载/重载后未刷新 `StealthUtils.VISIBILITY_THRESHOLD`。

### 3. 声音系统
- **`StealthSoundEvents#onPlayerFall`**：基于 tick 的跌落判定损坏（附属已改用 `LivingFallEvent`）。
- **`StealthSoundEvents#onPlayerOpen` / `onPlayerClose`**：`EnderChestBlockEntity` 不继承 `ChestBlockEntity`，导致末影箱开合无声；副手会重复触发 `RightClickBlock`。
- **`StealthUtils#reactToSound` / `dealWithVisualAndSound`**：未过滤和平模式、创造/旁观者与玩家宠物。
- **`S2CSoundPacket#handle`**：客户端再次乘以 `SOUND_MULTIPLIER`（服务端发包前已乘过一次，导致双重倍率）。

### 4. 动画、UI 与多人同步
- **`TridentImpaleScript` / `TridentImpaleDualScript`**：单手（`20t`）与双手（`23t`）动画时长与 `assassinate_trident.json` 写反了。
- **`ModClientEvents#onKeyInput`**：匍匐按键建议改用 `KeyMapping#consumeClick()`（支持鼠标按键与组合键）。
- **`ModClientEvents#onClientTick`**：打开界面时未重置 `bossbarShown`。
- **`ModClientEvents#onRenderNameTag`**：调试警觉值直接使用 `%.1f` 传给 `Component.translatable`（Minecraft 只支持 `%s`，需先格式化为字符串）。
- **`SoundWaveOverlay` / `VisibilityBarOverlay`**：
  - BossBar/Jade 偏移误读配置（`SOUND_WAVE_INDICATOR` 读成了 `VISIBILITY_INDICATOR`）。
  - 缩放偏移公式错误，`EditHudsScreen` 下重复渲染。
  - `VisibilityBarOverlay` 插值未按帧 delta 归一化，且暂停时闪烁。
- **`EditHudsScreen`**：拖动时按 ESC 关闭未保存 HUD 位置与缩放。
- **`AssassinationClientEvents#onScreenOpen`**：暗杀途中玩家意外死亡时拦截了 `DeathScreen`。
- **多人匍匐姿态同步**：缺少向追踪客户端广播玩家匍匐状态的同步包（附属新增 `S2CPlayerCrawlSyncPacket`）。

---

## 四、安全漏洞与联机校验

- **`C2SAssassinationPacket#handle`**：
  - 验证失败时会误解锁其他玩家正在锁定的目标。
  - 成功率失败反击逻辑位于距离/动画条件校验之前，导致空中/超距按键也会误触发反击。
  - `S2CAssassinationPacket` 发给了全服跨维度玩家，建议改用 `sendToPlayersTrackingEntityAndSelf`。
- **`AssassinationSession`**：目标切换维度或被传送超过 12 格未中止会话；结束/中止包发给了全服而非追踪玩家。
- **`NetworkHandler`**：
  - `C2SCrawlPacket`：未校验旁观者/暗杀中状态。
  - `C2SSpeedPacket`：未过滤 `NaN`/`Infinity`/负值、创造/旁观者与频率限制（最多 1/tick）。
  - `C2SBreakPacket`：未校验距离（`<= 10`）、区块已加载、创造/旁观者与频率限制（最多 1/tick）。
- **`AssassinationHandler`**：
  - 缺少对旁观者攻击者、创造/旁观者目标、自锁目标、原本无敌目标的拦截；服务端缺少全武器距离校验。
  - 开始/结束暗杀时未保存并还原目标及坐骑原本的 `NoAI` 与 `Invulnerable` 状态。
- **`AssassinationServerEvents#onPlayerDamage`**：暗杀期间的无敌拦截了 `/kill` 和虚空伤害（`BYPASSES_INVULNERABILITY`）。
- **`ModEvents#onLivingDamagePost`**：2 tick 延迟额外伤害未校验目标是否创造/旁观/原本无敌、是否已移除或切换维度。

---

## 五、平衡性调整（非 Bug，供作者参考）

附属中将暗杀伤害从原本的 `Integer.MAX_VALUE` 秒杀与按最大生命值百分比拆段，重做为基于可同步玩家属性 `stealth_and_alert_fix:assassination_damage_multiplier`（默认 `2.0`，范围 `0.0 ~ 1024.0`）的结算公式：

```text
总伤害 = (武器攻击伤害 [含附魔与物品加成] + 暗杀伤害属性) * 暗杀伤害倍率
```

同时完整触发原版及模组武器附魔（`EnchantmentHelper.modifyDamage`、`doPostAttackEffectsWithItemSource`）、攻击后钩子与耐久损耗，并在多段动画间保证总伤害守恒。
