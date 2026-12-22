# 代码质量与性能优化实施计划（v1.9.1）

> 适用版本：`v1.9.1`（拟，可按阶段拆到后续小版本）
> 审查基线：`ad71511`（`v1.9.0`）
> 关联审计：[v1.9.0 代码库全面审查报告](../../audits/v1.9.0-review/code-review-report.md)
> 关联规范：[仓库协作与提交规范](../../../AGENTS.md)、[大文件拆分最终实施方案](../../audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md)
> 状态：**阶段 1、2、3.1、3.2、3.4 已于 `v1.9.1` 落地并通过全量门禁**（阶段 3.3 暂缓；阶段 4、5 按需后续排期）

---

## 0. 目标与非目标

### 目标

1. **先做零行为风险的机械拆分**：完成大文件拆分方案中的 P0-2（`DetailComponents.kt`），降低详情页 UI 的回归半径。
2. **修复已确认的正确性/阻塞点**：补齐 3 处 `runCatching` 的取消传播；去掉 `MediaCache.ensureOfflineCoversCached` 的嵌套 `runBlocking`。
3. **低风险性能优化**：个人页历史/收藏由「订阅全量列表取 `size`」改为 `COUNT(*)` 流（关注列表直接复用已有热 `StateFlow`）；清理低风险 Lint 可修复项。
4. **按需评估工程化门禁（较复杂）**：先验证 AGP `9.4.1` + Kotlin `2.3.20` 与 detekt/Kover 的兼容性，并评估 Baseline Profile 冷启动专项。
5. **保持与既有拆分路线图衔接**：P1-1 / P1-3 / P1-4 其余部分 / P1-5 / P1-6 / P1-8 仍按「有改动需求时先问后拆、两笔提交」执行。

### 非目标

- 不做无需求的大文件硬拆（尤其 `MediaCache` 双池/锁边界、`AppLockGate`、`VideoPlayer` 生命周期主体、`DetailScreen` 状态持有者）。
- 不改变应用锁、播放器、离线缓存、跨站探测等核心行为与既有对外签名；不给 `persistProgressNow(blocking = true)` 加超时提前返回（避免破坏 `clearMemoryStagingIfLocked` 顺序不变量）。
- 不在无多语言计划前全量迁移硬编码中文文案到 `strings.xml`；不引入新业务功能；不同时维护 ktlint 与 detekt 两套规则集。
- 不在本轮处理已核对的 Lint 误报（`MissingOnRenderProcessGone`、`RequiresFeature`、`StaticFieldLeak`、`Typos`）及低优先级风格告警（`ModifierParameter`、`ConfigurationScreenWidthHeight`）。
- 不修改 `navigation-compose 2.9.8` 锁版本策略（已有注释说明预测性返回兼容原因）；不直接升级跨度大且涉及安全路径的依赖（如 `biometric 1.1.0 → 1.4.0` 需单列真机验证）。

---

## 1. 已确认事实（基线 `ad71511`）

| 项 | 实测结果 |
| --- | --- |
| 主源码规模 | 195 个 `.kt`、77,261 行、3,414,904 B（约 3.26 MiB / 十进制 3.41 MB） |
| 测试规模 | 122 个单元测试文件 + 34 个 androidTest 文件 |
| 工具链 | AGP `9.4.1`、Kotlin `2.3.20`、KSP `2.3.12`、`compileSdk = 37`、`targetSdk = 36`、`minSdk = 26` |
| Lint | 0 Error / 97 Warning（`UnusedResources` 28、`UseKtx` 15、`GradleDependency` 12、`ModifierParameter` 12、`NewerVersionAvailable` 7、`MissingOnRenderProcessGone` 6、`ConfigurationScreenWidthHeight` 4、`AndroidGradlePluginVersion` 2、`ConstantLocale` 2、`OldTargetApi` 2、`RequiresFeature` 2、`DiscouragedApi` 1、`EmptySuperCall` 1、`ObsoleteSdkInt` 1、`StaticFieldLeak` 1、`Typos` 1） |
| 待拆分大文件（P0/P1/P2-3） | `DetailComponents.kt` 85,391 B / 2056 行；`DetailViewModel.kt` 75,358 B / 1669 行；`CategoryRepository.kt` 77,917 B / 1658 行；`DetailRepository.kt` 58,535 B / 1234 行；`MediaCacheIndex.kt` 54,234 B / 1340 行；`MediaCache.kt` 97,806 B / 2274 行；`VideoPlayer.kt` 70,306 B / 1560 行；`CrossSiteActressResolver.kt` 75,639 B / 1614 行（其余 ≥40 KiB 文件见审查报告 §1） |
| 高状态页面（`remember { mutableStateOf }`） | **无 VM**：`ProfileScreen`（17）、`StorageDetailScreen`（16）、`DownloadsScreen`（8）、`StorageScreen`（6）；**有 VM 但 UI 状态仍多**：`ChannelScreen`（10，`ChannelViewModel`）、`FollowedScreen`（8，`FollowedViewModel` / `FollowedScreen.kt:123`）、`FavoritesScreen`（8，`FavoritesViewModel` / `FavoritesScreen.kt:99`）。注：`ChannelsScreen` 已有 `ChannelsViewModel`（`ChannelsScreen.kt:84`）；`DiagnosticsScreen` 仅 3 个 |
| 既有测试约束 | `DetailProgressWriteOrderingTest` 明确断言 `onCleared` 阻塞写需等待队列排空；`MediaCacheTest`（androidTest）直接调用 `MediaCache.ensureOfflineCoversCached`；`StorageCodeFormatTest` 断言 `formatAvailableSpaceNotice` 的中文文案；`app/src/main/res/` 仅含 `values/` 与 `values-night/`（无多语言目录） |

---

## 2. 阶段总览

| 阶段 | 优先级 | 内容 | 预计提交数 | 风险 |
| --- | --- | --- | --- | --- |
| **阶段 0** | — | 审查报告与本计划落盘、文档索引更新 | 1（文档） | 无 |
| **阶段 1** | **P0（先做）** | 拆分 `DetailComponents.kt` → `DetailOfflineSheet.kt`（大文件拆分 P0-2） | 1（纯机械拆分）+ 1（拆分方案文档同步） | 极低 |
| **阶段 2** | **P1（先做）** | 2.1 三处 `runCatching` 取消传播；2.2 去除 `MediaCache` 嵌套 `runBlocking`；2.3 `persistProgressNow` 仅补 KDoc 护栏（不改语义） | 2 | 低 |
| **阶段 3** | **P2（先做 / 精简）** | 3.1 个人页历史/收藏计数 Flow 化（关注复用热 `StateFlow`）；3.2 低风险 Lint 清理；3.4 小项加固（含 `video!!`、`StatFs` 移出组合、`sizeBytes()` 防抖）；3.3 中文文案全量收敛标记为**非必需** | 2~3 | 低 |
| **阶段 4** | **P1（较复杂，按需）** | 其余大文件拆分（随功能迭代，先问后拆） | 按需 | 中（须两笔提交） |
| **阶段 5** | **P2（较复杂，独立排期）** | Baseline Profile、detekt（先验 AGP 9/Kotlin 2.3 兼容性）、覆盖率、依赖分批更新（`biometric 1.4.0` 单独真机验证） | 3~4 | 中~高（工具链/安全路径） |

---

## 3. 阶段 1（P0）：拆分 `DetailComponents.kt`

### 3.1 范围

- 源文件：`app/src/main/java/com/av123/video/ui/screens/detail/DetailComponents.kt`（85,391 B / 2056 行）。
- 目标：新建 `DetailOfflineSheet.kt`（同包），迁出详情页离线下载弹层相关声明：
  - `DetailOfflineOption`
  - `OfflineCacheSheet`（含其 `@OptIn` 注解）
  - `OfflineActiveTaskCard`
  - `OfflineModePickerSection`
  - `OfflineModeOptionCard`
- 保留：`DetailOfflineUiState`（`:1015`）与 `resolveDetailOfflineUiState`（`:1024`）留在原文件；`DetailCacheActionRow`（`:1049`）如需同批第二步拆至 `DetailCacheActions.kt`，常量 `DETAIL_ACTION_BUTTON_HEIGHT` / `DETAIL_ACTION_BUTTON_PADDING`（`:513–514`）因被 `DetailVersionSwitchButton`（`:483–512`）共用，按拆分方案二选一（留在原文件改 `internal`，或连同 `483–514` 一并迁出）。
- 可见性：`DetailOfflineOption`（`:1376`）为 `private enum class`，与 `OfflineActiveTaskCard`（`:1734`）、`OfflineModePickerSection`（`:1846`）、`OfflineModeOptionCard`（`:2008`）搬入 `DetailOfflineSheet.kt` 后仍保持 `private` 即可；仅 `OfflineCacheSheet`（`:1385`）需保持 `internal`（被 `DetailScreen.kt:1177` 引用），避免搬运时误改多余可见性。
- 行号可能随基线变化，实施时以**符号名**定位，不硬套旧行号。

### 3.2 提交与验证

1. **提交 1（纯机械拆分）**：仅代码搬运、可见性调整（`private` → `internal` 仅限跨文件被调用者）；公开签名与运行时行为 100% 不变。
2. 验证命令：
   ```powershell
   .\gradlew.bat :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug --console=plain
   ```
3. 规范自查：
   ```bash
   git grep -n -E "(^|[^A-Za-z0-9_])(AlertDialog|ModalBottomSheet|DropdownMenu|ExposedDropdownMenu|TooltipBox|Dialog|Popup)\s*\(" app/src/main/java
   ```
   确认无新增原生弹窗调用（除 `AppLockGate.kt` 与 `AppModalOverlays.kt`）。
4. 真机冒烟：详情页打开离线缓存弹层，验证模式切换、暂停/续传/取消/删除。
5. **提交 2（文档同步）**：更新 `docs/audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md` 的基线表与「已完成拆分归档」（写明版本、commit、拆分后各文件体量/行数、验证范围）。

### 3.3 验收标准

- `DetailComponents.kt` 降至约 55~57 KB / 约 1370 行（减重约 33%）。
- `DetailOfflineSheet.kt` 独立可读，无循环依赖；全量门禁通过；`git grep` 弹窗规范无新增违规。

---

## 4. 阶段 2（P1）：正确性与阻塞点

### 4.1 任务 2.1：统一取消传播（`runCatching` → `runCatchingCancellable`）

| 文件:行 | 包裹内容 | 修改 |
| --- | --- | --- |
| `ui/screens/detail/DetailViewModel.kt:595` | `enqueuePersist` 中 `runCatching { task() }`（`task` 为 `suspend`） | 改为 `runCatchingCancellable { task() }` |
| `ui/screens/detail/DetailViewModel.kt:941` | `restoreDefaultCover` 中 `runCatching { videoRepository.refreshDetail(...) }` | 改为 `runCatchingCancellable` |
| `ui/screens/storage/StorageDetailScreen.kt:1401` | `runCatching { resolver.applyCachedCovers(probes) }` | 改为 `runCatchingCancellable` |

- 实施要点：
  - `DetailViewModel.kt` 与 `StorageDetailScreen.kt` 引入 `com.av123.video.data.runCatchingCancellable`（注意其为 `internal`，同模块可用）。
  - `DetailViewModel.kt:378` 的 `persistScope` **已使用** `SupervisorJob()`；且 Kotlin 协程中子协程抛出 `CancellationException` 本来就不会取消父 `Job`，单个子任务取消不会波及后续写入。`DetailViewModel.kt:569` 的外层 `runCatching { runBlocking { ... } }` 位于非挂起 `onCleared` 路径，无需替换。
  - 新增/补充测试：
    - 在 `DetailProgressWriteOrderingTest`（或新增 `DetailCancellationPropagationTest`）注入 `hasHistoryEntry`/`updateHistory` 抛出 `CancellationException` 的 sink，断言该次写入被取消且不影响后续新写入；
    - `StorageDetailScreen` 的 `withLocal123Covers` 若难以单测，至少保证既有 `StorageCodeFormatTest` 等全绿并补一个直接调用该内部扩展函数、`applyCachedCovers` 抛 `CancellationException` 的协程测试（若函数为 `internal` 可直接测）。
- 验收：三处替换完成；`DetailProgressWriteOrderingTest`、`DetailProgressPersistAsyncTest` 及 detail 包全部单测通过。

### 4.2 任务 2.2：去除 `MediaCache.ensureOfflineCoversCached` 嵌套 `runBlocking`

- 位置：`data/playback/MediaCache.kt:980`（函数签名）、`:1023-1028`（`runBlocking(Dispatchers.IO)` 查询 `coverMappingDao`）。
- 方案（推荐）：将 `ensureOfflineCoversCached` 改为 `suspend fun`，内部直接 `VideoHubDatabase.get(appContext).coverMappingDao().get(effectiveCode)`（或通过已注入的挂起查询）替换 `runBlocking`。
- 需同步更新的调用点（共 4 处生产 + 1 处测试）：
  1. `MediaCache.kt:964`（**`pinVideo`** 内部，已在 `withContext(Dispatchers.IO)` 中，可直接调用；注意 `promoteStagingToOffline` 位于 `:1547`）；
  2. `data/playback/OfflineDownloadManager.kt:213`（在 IO 协程内）；
  3. `ui/screens/detail/DetailViewModel.kt:852`（在 `withContext(Dispatchers.IO)` 内）；
  4. `ui/screens/detail/DetailViewModel.kt:1004`（在 `withContext(ioDispatcher)` 内）；
  5. `app/src/androidTest/.../MediaCacheTest.kt:382`（测试方法内调用，需包一层 `runBlocking { ... }`；`isManualCover=true` 早退路径不受影响）。
- 风险与回退：若 `suspend` 化导致调用链出现非挂起上下文（编译报错即暴露），可退一步保留原函数签名，将 DB 查询改为通过调用方传入的 `coverMappingDao` 结果参数；**禁止**在函数内新增其他 `runBlocking`。
- 验收：全仓无 `runBlocking(Dispatchers.IO)` 于 `MediaCache.kt`；`MediaCacheTest`（androidTest 编译）与全部单测通过；`OfflineCoverStoreUpgradeTest` 回归通过。

### 4.3 任务 2.3：`persistProgressNow(blocking = true)` 保留语义、仅补 KDoc 护栏

- 位置：`ui/screens/detail/DetailViewModel.kt:558-579`，唯一 `blocking = true` 调用点为 `onCleared`（`:628`）。
- 现状与约束：
  1. `DetailViewModel.kt:627-629` 明确依赖 `persistProgressNow(blocking = true)` 完成后才调用 `MediaCache.clearMemoryStagingIfLocked(...)`；若改为 `withTimeoutOrNull(500)` 提前返回，后台进度写会与暂存清理并发竞态，存在丢分片进度风险。
  2. `DetailProgressWriteOrderingTest` 也明确断言 `onCleared` 返回前排空此前队列写入。
- 结论：**本轮不改阻塞语义，也不加超时提前返回**；仅在 KDoc 注明唯一主线程调用点为 `onCleared` 且禁止新增主线程阻塞调用点。

---

## 5. 阶段 3（P2）：低风险优化与清理

### 5.1 任务 3.1：个人页计数 Flow 化（精简版）

- 现状：`ProfileScreen.kt:100-104` 订阅 `historyRepository.records`、`favoriteRepository.favorites`、`followedActressRepository.actresses`，仅取 `.size`（`:250-252`、`:272`、`:290`）。前两者为冷 Flow 且每次变更全表反序列化 JSON；`actresses` 已是 `SharingStarted.Eagerly` 的热 `StateFlow`（`FollowedActressRepository.kt:49-56`）。
- 改动：
  1. `data/db/Daos.kt`：
     - `HistoryDao` 新增 `@Query("SELECT COUNT(*) FROM watch_history") fun observeCount(): Flow<Int>`；
     - `FavoriteDao.observeCount(): Flow<Int>` 已存在（`Daos.kt:100`），直接复用；
     - **不新增** `FollowedActressDao.observeCount()`（避免多一条 Room 失效监听）。
  2. `HistoryRepository` 暴露 `val recordCount: Flow<Int> = historyDao.observeCount().distinctUntilChanged()`；
     `FavoriteRepository` 暴露 `val favoriteCount: Flow<Int> = favoriteDao.observeCount().distinctUntilChanged()`；
     `FollowedActressRepository` 直接从共享 `actresses` 派生 `val actressCount: Flow<Int> = actresses.map { it.size }.distinctUntilChanged()`。
  3. `ProfileScreen` 改用三个计数 Flow 的 `collectAsStateWithLifecycle(initialValue = 0)`。
- 验收：个人页不再订阅全量历史/收藏列表；现有 `FollowedViewModelTest`、`FollowedActressRepositoryTest`、`HistoryRepository` 相关测试全绿；无 DB Schema 变更（不新增迁移/不升版本）。

### 5.2 任务 3.2：低风险 Lint 清理批次

| 项 | 数量 | 处理 |
| --- | --- | --- |
| `UnusedResources` | 28 | 删除未引用字符串/颜色（如 `followed_unfollow_confirm`、`player_seek_preview`、`splash_logo_tint`、`ic_launcher_background` 等），逐条 `git grep` 确认无动态引用或 XML 引用后删除 |
| `UseKtx` | 15 | `String.toUri`（`androidx.core.net.toUri`）、`Int.toDrawable`、`Bitmap.scale`、`createBitmap` 替换 |
| `ObsoleteSdkInt` | 1 | 将 `res/mipmap-anydpi-v26/` 合并到 `res/mipmap-anydpi/` |
| `ConstantLocale` | 2 | `ui/util/TimeFormat.kt:12-13`：改为按调用时 `Locale.getDefault()` 解析（或按 locale 缓存），确保运行中切换语言生效 |
| `EmptySuperCall` | 1 | 删除 `DetailViewModel.kt:626` 的 `super.onCleared()` |
| `DiscouragedApi` | 1 | **暂不替换**：原拟使用的 `PowerManager.getMaximumScreenBrightnessSetting()` 属于 **`@hide` 隐藏系统 API，无法通过 SDK 编译**；保持 `PlayerHelpers.kt:135` 的 `getIdentifier` 兜底（如需消告警仅加 `@SuppressLint("DiscouragedApi")` 与注释） |

- 说明：`ModifierParameter`（12）、`ConfigurationScreenWidthHeight`（4）为低优先级风格告警，无改动需求暂不清理；`MissingOnRenderProcessGone`（6）、`RequiresFeature`（2）、`StaticFieldLeak`（1，`DetailViewModel.kt:199` 已存 `applicationContext`）、`Typos`（1，`strings.xml:245` 作者名）已核对为误报。
- 验收：`lintDebug` 的 Error 仍为 0，上述可清理项清零（目标 Warning ≤ 50，计算为 `97 - (28 + 15 + 1 + 2 + 1) = 50`；若再为 `DiscouragedApi` 加 `@SuppressLint` 则为 49；剩余为依赖更新、`OldTargetApi`、风格告警及已核对误报）；`ObsoleteSdkInt` 变更后 `assembleDebug` 资源合并通过。

### 5.3 任务 3.3：硬编码中文文案收敛（**降级为：非必需，暂缓**）

- 复核结论：
  1. `app/src/main/res/` 仅含 `values/` 与 `values-night/`，**当前无多语言目录**（`app/build.gradle.kts:117` 的 `localeFilters` 仅裁剪三方依赖语言包）；
  2. 排除 `AppChangelog.kt` 后，`ui/` 下实测非注释中文字符串 **144 行 / 23 个文件**（含注释匹配约 168 行 / 30 个文件，视匹配口径略有浮动），其中大量为 `AppLog` 诊断日志或已注释刻意直出中文的纯函数（如 `formatWatchDurationMs` 定义在 `TimeFormat.kt:49`，`:47` 注释说明直出原因）。
- 决策：**本轮不执行全量迁移**，避免无收益改动与破坏 `StorageCodeFormatTest`；后续仅在新增或修改用户可见 UI 文案时顺手使用 `stringResource`。

### 5.4 任务 3.4：小项加固

1. `DetailScreen.kt:973/1019/1079/1084/1101/1105` 的 `video!!`（共 **6 处**）：在 `when` 分支内提取局部非空引用 `val currentVideo = video; currentVideo != null ->` 或改为局部非空变量，消除委托属性强解包。
2. `StorageComponents.kt:224` 与 `StorageDetailScreen.kt:132` 调用的 `readAvailableStorageSpace`（定义在 `StorageComponents.kt:135`）：从 `remember` 同步调用移到 `LaunchedEffect` + `withContext(Dispatchers.IO)`，组合阶段不执行 `StatFs`。
3. `Daos.kt:190/197` `LIKE 'det:%'` / `LIKE '%:det:%'`：记录为已知低影响项，不改（`page_cache` 有条数上限）。
4. `ProfileScreen` `LaunchedEffect(resumeTick, offlineRevision)` 全盘 `sizeBytes()`：加 300ms 节流/合并（`snapshotFlow` + `debounce` 或 `remember` 上一次时间戳），避免下载完成/批量清理连续触发多次全盘扫描。

- 验收：相关页面编译通过；`compileDebugAndroidTestKotlin` 通过；无新增 Lint 告警。

---

## 6. 阶段 4（P1）：其余大文件拆分（随功能迭代）

以下项不在本计划强制排期，**仅在对应模块出现功能改动/Bug 修复需求时**按 `AGENTS.md`「先问后拆、两笔提交」执行，并同步更新 [大文件拆分最终实施方案](../../audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md)：

| 编号 | 文件 | 第一步（纯搬运） |
| --- | --- | --- |
| P1-1 | `DetailViewModel.kt`（75.4 KB） | `DetailPlaybackPolicy.kt`（超时常量、`PlaybackProgressSink`、`resolvePersistedPosition`、`EpisodeSwitchStateMachine` 等） |
| P1-3 | `CategoryRepository.kt`（77.9 KB） | `CategoryPageMappers.kt` |
| P1-4 | `DetailRepository.kt`（58.5 KB） | `DetailMergeUtils.kt` |
| P1-5 | `MediaCacheIndex.kt`（54.2 KB） | `MediaCacheIndexModels.kt` + `MediaCacheCoverage.kt` |
| P1-6 | `MediaCache.kt`（97.8 KB） | `MediaCacheKeyAndEviction.kt` + `OfflineCoverCoordinator` |
| P1-8 | `VideoPlayer.kt`（70.3 KB） | 底部叶节点覆盖层并入 `PlayerOverlays.kt` |
| P2-3 | `CrossSiteActressResolver.kt`（75.6 KB） | 按匹配打分/映射缓存/手动绑定拆分（仅大改解析器时） |

---

## 7. 阶段 5（工程化门禁与依赖评估——偏复杂，按需排期）

> 注意：当前工程使用 **AGP `9.4.1` + Kotlin `2.3.20` + KSP `2.3.12`**。引入静态分析与覆盖率插件前必须先验证对该组合的兼容性，避免工具链阻塞构建。

### 7.1 任务 5.1：接入 detekt（不并行引入 ktlint）

- 在 `gradle/libs.versions.toml` 增加支持 Kotlin 2.3.x / AGP 9 的 detekt 插件版本；根 `build.gradle.kts` 配置 `detekt` 任务与 `config/detekt/detekt.yml`。
- 先运行生成基线 `detektBaseline`（`config/detekt/baseline.xml`），避免存量问题阻塞 CI；新代码不得新增违规。
- 关键阈值建议：单文件行数 ≤ 1200（仅对新增文件生效）、函数长度 ≤ 80 行、复杂度 ≤ 15、禁止通配符导入。
- 没必要同时维护 detekt 与 ktlint 两套规则集。
- 在 `.github/workflows/ci.yml` 的 checks job 增加 `./gradlew detekt`。
- 验收：`detekt` 通过；CI 绿灯。

### 7.2 任务 5.2：覆盖率统计

- 先确认 Kover 或 JaCoCo 与 AGP `9.4.1` / Kotlin `2.3.20` 兼容性，再在 `testDebugUnitTest` 后生成 XML/HTML 报告；CI 上传 artifact（先只报告不阻塞）。
- 验收：本地产出报告；CI 可下载。

### 7.3 任务 5.3：Baseline Profile

- 基于现有 `benchmark` 模块新增 BaselineProfile 生成器（或独立 `baselineprofile` 模块），覆盖冷启动 → 首页 → 详情页 → 播放器关键路径；生成 `app/src/main/baseline-prof.txt`。
- 在 `app/build.gradle.kts` 接入 `androidx.profileinstaller`（或 AGP 9 的 baseline profile 配置）；CI 设备工作流补充生成/校验步骤。
- 验收：`StartupBenchmark` 冷启动 P50 有可量化改善（记录前后对比到 `docs/baselines/`）；APK 内包含 `baseline-prof.txt`。

### 7.4 任务 5.4：依赖分批评估与更新（独立提交）

- **补丁/小版本批**：`core-ktx 1.19.1 → 1.20.0`、`lifecycle 2.11.0 → 2.11.1`、`activity-compose 1.13.0 → 1.13.1`、`fragment 1.9.1 → 1.9.2`、`uiautomator 2.4.0 → 2.4.1`。
- **需专项回归批**：`compose-bom 2026.09.00 → 2026.12.00`、`webkit 1.17.1 → 1.18.0`（影响无头抓流）、`datastore 1.2.1 → 1.3.0`、`AGP 9.4.1 → 9.5.3`（确认 Gradle Wrapper 兼容）。
- **高风险安全路径单独评估**：`biometric 1.1.0 → 1.4.0` 跨越多个次版本且直接影响应用锁生物识别与回退流程，须单独提交并完成真机回归，勿混入常规补丁升级。
- 每升级一批跑全量门禁；出现行为回归则回退该项并记录原因。
- 不升级 `navigation-compose`（保持 `2.9.8`）。

---

## 8. 验证命令与提交规范

### 8.1 每阶段通用门禁

```powershell
# 全量校验（CI 等价）
.\gradlew.bat lintDebug testDebugUnitTest assembleDebug :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin --console=plain

# 仅阶段 1/2 定向
.\gradlew.bat :app:testDebugUnitTest --tests "*Detail*" --tests "*Storage*" --tests "*MediaCache*" --console=plain
```

### 8.2 提交规范（遵守 `AGENTS.md`）

- 提交信息全部使用简体中文（Conventional Commits 描述部分亦中文），例如：
  - `refactor(详情): 拆分离线缓存弹层到独立文件`
  - `fix(详情): 进度落盘与封面恢复统一使用可取消 runCatching`
  - `perf(个人页): 历史/收藏/关注计数改为 COUNT 流`
  - `chore(lint): 清理未使用资源与 KTX 告警`
  - `ci(质量): 接入 detekt 静态检查与基线`
- 作者固定为 `daweishimisi11 <360553218+daweishimisi11@users.noreply.github.com>`，仅推 `origin`。
- 机械拆分与功能/修复必须分两笔提交；文档同步（拆分方案、README、Changelog、`docs/README.md`）单独成笔或随阶段收尾提交。
- 发版前：按规范更新 `AppChangelog.kt`（应用内自然表述）与 `README.md`（徽章、特性、技术栈、项目结构）。

---

## 9. 风险与回滚

| 风险 | 缓解 | 回滚 |
| --- | --- | --- |
| 阶段 1 搬运导致可见性/引用遗漏 | 仅改 `private` → `internal`；编译 + androidTest 编译 + lint 全跑 | 单独 revert 拆分提交，无行为变更 |
| 阶段 2.1 改动取消语义影响持久化队列 | `persistScope` 已使用 `SupervisorJob`，取消不扩散；补取消传播单测；全量 detail 测试回归 | revert 对应提交 |
| 阶段 2.2 `suspend` 化波及调用链 | 编译期即暴露；4 处生产调用点均在挂起上下文；androidTest 包 `runBlocking` | revert 或退回传入 DAO 结果的非挂起版本 |
| 阶段 3.1 计数流与现有 `StateFlow` 重复订阅 | 关注计数直接复用热 `actresses` 派生 `map { it.size }.distinctUntilChanged()`；不新增 Schema | revert 单文件 |
| 阶段 5 工具链引入构建失败 | 先验证 AGP `9.4.1` + Kotlin `2.3.20` 兼容性并出 detekt 基线；覆盖率只报告不阻塞；依赖分批升级（`biometric 1.4.0` 单独真机验证） | revert 配置提交或关闭 CI 步骤 |
| Baseline Profile 需真机/模拟器 | 复用现有 emulator 工作流；先本地生成验证 | 移除 profile 文件与配置，不影响功能 |

---

## 10. 实施顺序建议（最小闭环）

1. **先做**：阶段 1（`DetailComponents.kt` → `DetailOfflineSheet.kt`，P0，零行为风险，先拿收益）。
2. **先做**：阶段 2.1 + 2.2（取消传播 + 去嵌套 `runBlocking`）与阶段 2.3（仅补 KDoc 护栏，不改语义）。
3. **先做**：阶段 3.1 + 3.2（历史/收藏计数流 + 关注复用热流 + 低风险 Lint 清理）与阶段 3.4（6 处 `video!!`、`StatFs` 移出组合、`sizeBytes()` 防抖）。
4. **按需排期（较复杂）**：阶段 5（Baseline Profile → detekt → 覆盖率 → 依赖分批升级）与阶段 4（其余大文件随功能迭代确认后拆分）。
5. **不做 / 暂缓**：任务 3.3 全量中文文案迁移、`FollowedActressDao.observeCount()`、`persistProgressNow` 超时提前返回、`PowerManager.getMaximumScreenBrightnessSetting()`、ktlint 与 detekt 并行维护。
