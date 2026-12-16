# 深度代码审计与修复报告（当前分支）

- 审计对象：`com.av123.video`（工作目录 `C:\test_code\123_android`）
- 历史审计基线：`main @ 0081013`（`v1.7.2-test.8`）
- 当前已同步主线：`main @ 31d4e86`（含 `v1.8.0` 及后续关注页名称解析优化）
- 工作分支：`audit/deep-review-fixes`（已合并同步 `main @ 31d4e86`）
- 审计方式：7 名子 Agent 并行只读审阅 + 跨层链路反证 + 分级 TDD 修复 + 复审增补修复与 `v1.8.0` 主线同步 + 全量门禁验收

---

## 一、执行摘要

### 1. 基线 vs 修复后

| 指标 | 基线（`0081013`） | 初轮审计分支（`1cd1b3b`） | 同步 `v1.8.0` 后（当前） | 变化（vs 基线） |
| --- | --- | --- | --- | --- |
| Debug 单元测试类数 | 74 | 95 | 96 | +22 |
| Debug 单元测试用例数 | 400 | 500 | 522 | +122 |
| 失败/错误/跳过 | 0 / 0 / 0 | 0 / 0 / 0 | 0 / 0 / 0 | 全绿 |
| `compileDebugAndroidTestKotlin` | 通过 | 通过 | 通过 | — |
| `compileReleaseKotlin` | 通过 | 通过 | 通过 | — |
| `lintDebug` | 0 Error / 102 Warning | 0 Error / 96 Warning | 0 Error / 95 Warning | Warning -7 |
| 红线文件（`app/schemas/` 等）改动 | — | 无 | 无 | 通过 |

全量门禁命令：

```bash
./gradlew :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug --console=plain
```

结果：`BUILD SUCCESSFUL`（96 个测试类 / 522 个用例全绿，0 失败 / 0 错误 / 0 跳过，`compileDebugAndroidTestKotlin` 与 `compileReleaseKotlin` 通过，Lint `0 Error / 95 Warning`，无新增 Lint Error）。

> 说明：Lint 的 `MissingOnRenderProcessGone` 从 12 条降至 6 条，剩余 6 条仍指向已实现 `onRenderProcessGone` 的匿名 `WebViewClient`（含销毁用的安全空客户端），属 Lint 检测器对 Kotlin 匿名对象回调的误报，已人工核对回调存在且返回 `true`。其余 96 条 Warning 已完成分级：需排期处理项见红名单 R22~R25，已核对为误报或无需改动的项不再单列。

### 2. 分级结果统计

- **自动修复（绿名单）**：33 项基础审计修复（已裁剪 `e3bbee1`/`d2448f3` 异步启动竞态并加固 `0d57155` 与 `e8eeafc`）+ `v1.8.0` 复审增补修复（`4e8ddef`、`8ea74fe`、`655de7c`、`1fd9966`），全部通过全量门禁验证。
- **手动决策（红名单）**：P0 0 项、P1 0 项、P2 8 项（含 R21 拆分升级的 R21a/R21b 与仅剩二跳离屏兜底的 R14；其中 R15 的“删除全部无确认”已在 `v1.8.0` 解决）、P3 3 项（合并列出）、P4 2 项（R18、R23，仅折叠屏/多窗口场景触发，当前暂不排期）。
- **回滚/裁剪说明**：① 合并至 `main` 并同步回本分支时，裁剪了原 `e3bbee1` + `d2448f3` 中导致冷启动配置竞态与缓存静默未命中的 `SiteConfigStore(hydrateAsync = true)` 与 `PlaybackCache(loadSynchronously = false)` 改动（仅保留索引进度异步防抖与切版本非阻塞落盘，对应同步移除 `SiteConfigAsyncHydrationTest` 与 `PlaybackCacheWarmupTest`）；② `0d57155` 进一步收紧前导零八进制 IPv4 正则（`29b0133`）；③ `e8eeafc` 将 `OfflineDownloadTaskCoordinator` 磁盘 I/O 移出 `synchronized(lock)` 锁外（`b735805`）。

### 3. Top 5 系统性风险

1. **主线程同步磁盘/索引读写与写放大**：`MediaCache`/`MediaCacheIndex` 的同步落盘、`PlaybackCache` 首次同步加载、`SiteConfigStore` 构造期读文件、播放器 5s 周期进度写入触发整份索引 JSON 重写、详情页多处 `runBlocking`，是卡顿/ANR 与掉帧的最大来源。
2. **播放器与详情页生命周期/进度落盘竞态**：`VideoPlayer` 的 keep-alive detach 与切集、`DetailViewModel` 的 `persistScope` 与阻塞落盘并存、`WatchTimeAccumulator` 仅在 `onCleared` 刷盘，存在旧进度覆盖新进度、续播位置回退、切集丢进度等时序问题。
3. **WebView 抓流与页面解析的异步竞态**：`retryResolve` 与 `captureEpoch` 的旧页面回调归属、解析器对脏 DOM/非法 URL 的容错边界，容易在弱网/站点改版时表现为“重试无效/串集/解析失败”。
4. **启动期与缓存写入异常逃逸**：`appScope` 内未捕获异常（设置收集、旧数据迁移）、`PageCacheStore.put*` 抛出的 Room/磁盘异常从 `onSuccess` 逃逸、离线下载任务替换竞态，可能直接导致进程崩溃或数据回滚。
5. **40KB+ 巨型文件阻碍并发演进**：`MediaCache.kt`（87KB）、`DetailComponents.kt`（85KB）、`DetailScreen.kt`（82KB）、`ChannelScreen.kt`（77KB）、`CategoryRepository.kt`（77KB）、`VideoPlayer.kt`（66KB）、`DetailRepository.kt`（65KB）、`CrossSiteActressResolver.kt`（63KB）等集中了过多职责，回归半径大、合并冲突高。

---

## 二、绿名单：自动修复清单（33 项）

| # | Commit | 级别 | 位置（文件:行号） | 根因 | 新增复现测试 / 验证 |
| --- | --- | --- | --- | --- | --- |
| 1 | `0d57155`、`29b0133` | P1 | `data/source/HostAllowlist.kt:83-130` | 动态媒体白名单仅用严格 IPv4 正则识别 IP，`127.1`、`2130706433`、`0x7f000001`、`0177.0.0.1` 等非规范 IPv4 被当作普通域名放行；`29b0133` 进一步收紧 `IPV4_REGEX` 拒绝 `012.0.0.1` 等带前导零八进制歧义格式 | `HostAllowlistTest`（含 `012.0.0.1` / `127.0.0.01` 用例）：红→绿 |
| 2 | `38f682d` | P1 | `data/playback/MediaCacheIndex.kt:150,688,1154` | 索引加载失败后，只要本会话再写入新记录，`videos` 非空即绕过孤儿分片守卫，可能误删用户离线池分片 | `OrphanCacheKeyReconcileTest.corrupted index with a new record still never deletes pre-existing pool keys`：红→绿 |
| 3 | `925e7cd` | P1 | `data/crosssite/CrossSiteVersionResolver.kt:128-156,204,278,303` | 详情探测瞬时异常被 `runCatching` 吞掉后仍写入空结果 TTL 缓存，后续版本解析长时间拿不到对端版本 | `CrossSiteVersionProbeCacheTest.transient detail failure does not cache empty probe result`：红→绿 |
| 4 | `0fa7b4e` | P1 | `data/source/JsoupDetailParser.kt:108-134` | 详情页剧集地址未绝对化，`//host/e/2`、`/e/3` 直接进入 `PlaybackResolver` 后被白名单拒绝 | `JsoupParserTest.parseDetailDocument_resolvesProtocolRelativeAndRelativeEpisodeUrls`：红→绿 |
| 5 | `3f73a49` | P1 | `data/diagnostics/DiagnosticLogStore.kt:60-84,155-159,290,307` | 排查日志导出/记录未脱敏 `Cookie/Authorization/Token` 等请求头及 URL 敏感查询参数，且摘要长度无上限 | `DiagnosticLogStoreTest.recordAndFormatForCopy_redactsSensitiveHeadersAndQueryParams`：红→绿 |
| 6 | `d3f88fd` | P2 | `data/source/SiteUrls.kt:42` | `pathAndQuery` 直接 `URI(url)`，页面脏链接含空格/非法字符时抛 `URISyntaxException`，中断详情/列表解析 | `SiteUrlsTest`（2 用例）：红→绿 |
| 7 | `d744b4e` | P1 | `data/source/SiteConfigStore.kt:228-235` | `markChecked` 回写缓存失败（磁盘满/临时路径被占）异常直接逃出 `refreshFromNetwork`，启动期可致崩溃 | `SiteConfigStoreTest.refresh_304_writeFailureDoesNotCrashAndStillUpdatesState`：红→绿 |
| 8 | `a2e5bec` | P1 | `data/playback/MediaCacheIndex.kt:1198-1222` | `persistLocked` 在写盘前就清掉 `dirty` 且吞掉异常，写失败后索引永不重试，重启后分片变孤儿 | `MediaCacheIndexTest.failed persist keeps dirty so later flush can retry writing index`：红→绿 |
| 9 | `2c3079d` | P2 | `data/crosssite/CrossSiteCoverResolver.kt:353` | 123av 标准编号条目 `coverUrl` 为空时，即使命中正向缓存映射也因 `sameResizableCoverOrEqual("", ...)` 为 false 而不回填封面 | `CrossSiteCoverResolverTest.standard 123av slug with blank cover applies cached positive cover without network`：红→绿 |
| 10 | `be84d20` | P2 | `data/crosssite/CrossSiteRateLimiter.kt:45-66` | 限流器 `scope` 已取消时 `launch` 不执行协程体，`created` 永不完成，`inFlight` 泄漏且后续同 key 调用永久挂起 | `CrossSiteRateLimiterTest.dedup does not hang when limiter scope is already cancelled`：红→绿 |
| 11 | `65b4210` | P2 | `MainActivity.kt:515-522` | 退出 PiP 回全屏时只清 `pipDismissedOnStop` 未清 `wasInPip`，之后普通 Home 离开被误判为 PiP 关闭 | `PipDismissDetectionTest.退出 PiP 回全屏后再次 Home 离开不误判为 PiP 关闭`：红→绿 |
| 12 | `084d8bb` | P1 | `ui/screens/detail/DetailViewModel.kt:1122-1135` | `onPlaybackReady` 取消看门狗但未清 `playbackFromCache`，后续 `markPlaybackStarted` 会重新武装看门狗，把已验证缓存当作过期地址作废 | `DetailPlaybackCacheStateTest.onPlaybackReady clears cached flag so watchdog does not rearm`：红→绿 |
| 13 | `aa76bd2` | P1 | `ui/components/player/PlayerViewModel.kt:126-135`、`ui/screens/detail/DetailScreen.kt:287,1013` | 切版本/低内存直接 `persistProgressNow(blocking=true)`，未先让播放器上报当前帧，落盘的是最多 5s 前的轮询位置 | 无新增单测（Compose/ExoPlayer 联动）；`compileDebugKotlin` 与全量门禁通过 |
| 14 | `8a6b3b6` | P1 | `ui/screens/detail/PlaybackResolver.kt:128,398`、`RelatedResolver.kt:29,162` | 两个无头 WebView 未实现 `onRenderProcessGone`，渲染进程崩溃/OOM 时应用被系统连带杀死；销毁替换客户端同样缺少保护 | 编译 + Lint 验证；`MissingOnRenderProcessGone` 12→6（剩余为检测器误报） |
| 15 | `f95c905` | P1 | `data/repository/CacheManager.kt:264-300,465-474` | `clearMediaVideo` 对非下载条目一律走自动池清理，钉住缓存位于 `offline-media`，返回 `true` 却未真正删除，界面提示已清理但占用仍在 | `CacheManagerClearRouteTest`（3 用例）：红（编译）→绿 |
| 16 | `f943050` | P2 | `res/xml/backup_rules.xml`、`res/xml/data_extraction_rules.xml` | 仅排除 `root` 域且旧规则仍 `include sharedpref`，未覆盖 `file/database/sharedpref/external/device_*` 等私有域 | `BackupRulesConfigTest`（2 用例）：红→绿 |
| 17 | `669925d` | P1 | `ui/screens/channels/ChannelsScreen.kt:246` | 分组列表键仅用 `siteId + title`，多个无标题下拉组都兜底为“更多”时产生重复键，`LazyColumn` 直接抛异常崩溃 | 无新增单测（Compose 键）；`compileDebugKotlin` 通过 |
| 18 | `8e1eada` | P1 | `ui/screens/favorites/FavoritesSelection.kt:10-28`、`FavoritesScreen.kt:181,184,208` | 多选与搜索过滤叠加时：全选态用 `selectedIds.size == visibleRecords.size` 误判；全选会清掉隐藏已选项；删除只从 `visibleRecords` 收集记录，撤销无法恢复被搜索隐藏的已删项 | `FavoritesSelectionTest`（3 用例）：红（编译）→绿 |
| 19 | `9549486` | P2 | `data/playback/MediaCacheIndex.kt:469-482` | `isCoverStillPinned` 只把 `pinned/pinnedEpisodes` 当保护态，忽略 `kind=download` 条目，清理其他条目时可能误删仍被手动下载使用的离线封面 | `MediaStorageIsolationTest.manual download entry keeps its cover alive for other deletions`：红→绿 |
| 20 | `ef5108b` | P1 | `.github/workflows/ci.yml:33-34` | CI 仅运行 `lintDebug testDebugUnitTest assembleDebug`，PR 不编译 androidTest 与 release 专用代码，测试代码或 release 破坏不会在合并前暴露 | `CiWorkflowConfigTest`（1 用例）：红→绿；`compileDebugAndroidTestKotlin`、`compileReleaseKotlin` 通过 |
| 21 | `5f268ac` | P2 | `ui/screens/channels/ChannelScreen.kt:178-183,535-630` | TPDB 搜索/编号反查每次点击各自 `viewModelScope.launch`，旧请求晚到会覆盖新查询的 `tpdbSheetState`；重置面板也不取消在途请求 | `ChannelTpdbSearchTest`（4 用例：旧搜索晚到不覆盖新候选、旧失败不覆盖新成功、编号反查旧响应不覆盖、打开面板取消在途搜索）：红→绿 |
| 22 | `bc741fb` | P2 | `ui/screens/detail/DetailViewModel.kt:247-253,514-520,625-643,1195-1220` | 无静态推荐时依赖 `RelatedExtractWebView` 收尾，但 `sourcePageUrl` 空白时 WebView 不会挂载，`relatedLoading` 永久 true；回调缺少完成态幂等守卫，迟到/重复 html 会重复解析 | `DetailRelatedLoadingTest`（4 用例：空白地址快速收尾、非空地址继续等待、空白与完成后迟到 html 忽略、重复相同 html 仅解析一次）：红→绿 |
| 23 | `f738b58` | P2 | `data/source/SiteConfigStore.kt:42-48,156-204,275-335` | v1 单站 `accept` 合并后 `bundle.version = max(当前, site.version)`，等版本时缓存与内置版本相同，冷启动 `hydrateFromCache` 走 `==` 分支选内置配置，远程单站更新被丢弃 | `SiteConfigStoreTest` 新增 5 用例（等版本单站更新跨冷启动保留、保留其他内置站、多次单站更新累积、旧缓存站点不回滚新内置、无标记同版本缓存仍回退 BUNDLED）：红→绿 |
| 24 | `957c816` | P1 | `data/repository/PageCacheStore.kt:72-89,130-137,144-197,243-263` | `putFeed`/`putList`/`putDetail`/`prune*`/`clearAll` 直接调用 DAO，磁盘满/SQLite 异常从仓库 `onSuccess` 回调逃逸并导致进程崩溃 | `PageCacheStoreWriteFailureTest`（12 用例：各写入口 DAO 抛异常不逃逸、空页删除分支、prune 返回 0、CancellationException 仍向上传播）：红→绿 |
| 25 | `689840e` | P1 | `VideoHubApp.kt:173-208,326-390`、`data/db/LegacyDataMigrator.kt:19-36` | 启动期 `appScope.launch` 内迁移/设置限额收集/配置刷新/DataStore 写入缺少异常收敛，非取消异常冒泡为未捕获异常致崩溃；迁移失败无诊断且重试语义未显式收敛 | `StartupCoroutineSafetyTest`（6 用例：非取消异常被捕获记录、取消继续传播且不报业务失败、appScope 兜底 handler、迁移失败返回 false 且下次重试成功、成功返回 true、迁移取消传播）：红→绿 |
| 26 | `7534deb` | P1 | `ui/lock/AppLockGate.kt:169-192,416,477,543,601-691`、`MainActivity.kt:463-475`、`res/values/strings.xml` | 应用锁开启后若用户在系统设置移除锁屏密码/生物识别，`canAuthenticateAppLock` 恒为 false 且界面无可用出口，应用被永久锁死 | `AppLockPolicyTest.resolveAppLockUnavailableAction covers enabled unlocked credential and prompt matrix`：红→绿 |
| 27 | `7df7453` | P1 | `ui/screens/detail/DetailViewModel.kt:115-160,231-232,385,959-988`、`DetailScreen.kt:287,321-325,883-884,1031`、`ui/components/player/VideoPlayer.kt:195,220,675`、`PlayerViewModel.kt:129`、`PlayerUiModels.kt:50` | 切集命中缓存时直接替换 `_playback`，旧实例仅在 `onDispose` 上报进度且与新集初始化顺序不定，旧集进度可能丢失或覆盖新集；回调缺少选集代次校验 | `DetailEpisodeSwitchProgressTest`（5 用例：缓存命中切集先报旧集进度、缓存未命中仍落盘旧集、快速连续切集拒绝过期代次、旧实例迟到进度不覆盖新集/不写错集、状态机先上报再递增代次）：红（编译）→绿 |
| 28 | `a973f50` | P1 | `ui/screens/detail/DetailViewModel.kt:149-152,1172,1281,1324-1329`、`DetailScreen.kt:1071-1075`、`PlaybackResolver.kt:136-141,181-308,500`、`M3U8CaptureWebView.kt:20-48` | `retryResolve` 在刷新详情完成后才递增 `_captureEpoch`，期间旧抓流 WebView 尚未 dispose，旧页面回调可覆盖新地址或回写失败态；回调缺少 epoch 且异步校验期间不校验代次 | `DetailCaptureEpochTest`（6 用例：epoch 门控兼容、旧代次成功回调丢弃、旧代次失败回调丢弃、当前代次成功落库、异步校验跨代次丢弃、retryResolve 启动即递增代次）：红（编译）→绿 |
| 29 | `9ff3fb1`（裁剪 `e3bbee1`） | P1 | `data/playback/MediaCacheIndex.kt`、`ui/screens/detail/DetailViewModel.kt`、`DetailScreen.kt` | 播放进度每 5s 回调在调用线程同步全量序列化并写索引；详情页低内存/切版本用 `runBlocking` 阻塞主线程。**裁剪**：仅保留索引异步防抖与非阻塞切版本/低内存落盘；剔除 `SiteConfigStore(hydrateAsync = true)` 与 `PlaybackCache(loadSynchronously = false)`（及 `d2448f3`），维持启动配置与缓存同步加载以避免冷启动竞态 | `MediaCacheIndexAsyncPersistTest`、`DetailProgressPersistAsyncTest`：红→绿 |
| 30 | `e8eeafc`、`b735805` | P1 | `data/playback/OfflineDownloadManager.kt`、`data/playback/OfflineDownloadTaskCoordinator.kt` | 下载任务基线键、回滚意图、状态更新与 finally 清理按 taskKey 共享导致替换竞态；`b735805` 进一步将 `onPromote` 与 `onRollback` 的磁盘/索引 I/O 移出 `synchronized(lock)` 锁外执行 | `OfflineDownloadReplacementRaceTest`（含锁外并发测试）：红→绿 |
| 31 | `3c3148f` | P2 | `data/repository/FavoriteRepository.kt:49,102-129,228-255`、`data/repository/FollowedActressRepository.kt:121,179-180,224-226,381-406`、`data/repository/HistoryRepository.kt:28,39-87,112-120`、`data/repository/SearchHistoryRepository.kt:16,26-37`、`data/repository/ActressOverrideRepository.kt:204,337-707`、`data/db/DbTransactionRunner.kt:1-22`、`VideoHubApp.kt:219,285,308-321` | 多表/多步写入缺少事务包裹，中途异常或进程被杀会留下半写状态（收藏恢复只写主表、关注取关跨三表、历史 upsert+trim 等）；现通过可注入的 `DbTransactionRunner`（生产走 `RoomDatabase.withTransaction`）统一包裹 | `RepositoryTransactionRollbackTest`（10 用例：收藏 restore/replaceVideoGroups、关注 unfollow/followWithGroups/replaceActressGroups、历史 addRecord/addPlayTime、搜索历史 add、创作者覆盖 merge/saveCustomAvatar 故障注入回滚）：红（编译）→绿 |
| 32 | `e9dbb87` | P2 | `ui/components/player/PlayerViewModel.kt:37-115,198-202`、`ui/components/player/VideoPlayer.kt:642-661` | 保活返回时同实例仍按 1.5s 容差用旧历史 `startPositionMs` 重复 seek，覆盖实际播放位置；新增 `initialSeekAllowed` 标记与 `resolvePlayerResumeAction` 纯决策，保活接回跳过历史 seek，仅新建实例首次挂载应用初始进度 | `PlayerKeepAliveResumeTest`（10 用例：新实例首次挂载/历史晚到仍 seek、保活在播/暂停/容差内/外不重复 seek、超容差不 seek、锁屏不续播不 seek、释放重建重置、requestRelease 清理、resume 只消费一次）：红（编译）→绿 |
| 33 | `4e937c2` | P2 | `ui/screens/detail/DetailViewModel.kt:341,400-429,455-464,530-568` | 非阻塞写入进入单线程 `persistScope` 队列，阻塞写入却另起 `Dispatchers.IO` 的 `runBlocking` 并发执行，阻塞写先完成后队列中旧位置随后覆盖新位置；`savePlaybackProgress`/`commitHistoryNow` 也绕过队列直接写历史。现将所有进度/历史落盘统一入队 `enqueuePersist`（单线程 `persistScope`），阻塞/挂起路径 join 等待队列排空，并用递增版本号丢弃队列中过期旧快照 | `DetailProgressWriteOrderingTest`（4 用例：非阻塞旧写+阻塞新写最终新位置、阻塞旧写+非阻塞新写最终最新、挂起写等待队列排空、onCleared 阻塞写等待队列且最终位置正确）：红→绿 |

### 二之一、`v1.8.0` 复审与缺口同步修复（已合并自 `main @ 1fd9966`）

| Commit | 领域 | 主要内容与验证 |
| --- | --- | --- |
| `4e8ddef` | UI / 关注与收藏 / 图标 | ① `FavoriteRepository` 分组名称上限提至 `30` 字符并在 `FavoritesSheets` / `FavoritePickerSheet` 补单行省略号；② `FollowedScreen` 调整 `FollowedActressChip` 为第 1 行英文、第 2 行日文且顶部对齐，新增 `formatJapaneseNameForCompactDisplay` 精简括号别名；③ `CategoryRepository` / `FeedRepository` / `FollowedActressRepository` / `ChannelScreen` 补齐 `japaneseDisplayName` 优先展示；④ `LauncherIconManager` 增加 `MATCH_DISABLED_COMPONENTS` 探测与双包名回退。已补单测及更新 `FollowedChipAlignmentTest` |
| `8ea74fe` | 播放器 / 应用锁 / PiP / 单槽协调 | ① 修复竖屏隐藏控制栏横滑 `PortraitMiniSeekBar` 下 `SeekTimeBubble` 不显示目标时间的回归（同步显示目标时间 + 差值并对齐全宽轨道几何）；② `AppLockGate` 改用 `rememberRealLandscape()`、`ACTION_SCREEN_OFF` 同步更新 `FLAG_SECURE`、生物识别 `onError` 实时重检系统凭据；③ `VideoPlayer` 在 `pipHidden` 时改用 `ExitTransition.None`、PiP 关闭清理 `wasPlayingOnPause`、旋转过渡屏蔽 `pipLayoutListener`；④ 新增 `ActivePlayerCoordinator` 挂载至 `VideoHubApp`，避免跨详情页保留多个活跃 `ExoPlayer` 实例 |
| `655de7c` | 离线隔离 / 存储 UI / 跨站缓存 | ① `OfflineDownloadManager` 开下前冲刷目标分集 `memoryStaging`、`DynamicAutoOrStagingDataSource` 下载期并发播放直写 `offlineCache`、`removeAutoOriginals` 遇活跃播放延后删除、`MediaManifestSnapshot` 追踪 `auxiliaryKeys`（`initSeg`/`keyUri`）；② `StorageDetailScreen(DOWNLOADS)` 新增多选批量删除与 `AppAlertDialog` 二次确认（同步解决 R15 “删除全部无确认”）及 `StatFs` 可用空间 / `< 1 GB` 预警；③ `CrossSiteVersionResolver` 与 `DetailRepository` 将探测拿到的对端详情写回 `pageCacheStore.putDetail(...)` 并回填 `japaneseDisplayName` |
| `1fd9966` | 发版文档 | 同步 `AppChangelog.kt`（`v1.8.0`）与 `README.md` |
| `7d1fe95`、`31d4e86` | 关注页名称解析优化 | 放开内页次要名称日文字符限制（英文与其他语言正常显示），优化 `FollowedScreen` 紧凑名扫描并在主名重复时回退展示括号首别名；`FollowedCompactNameTest` 补充多别名/重复主名回归用例 |

---

## 三、红名单：手动决策清单（按 P0 → P1 → P2 → P3 → P4）

> 以下问题均涉及架构/状态机重写、跨模块业务取舍、需要真机/动态验证或改动高风险公共契约，以及需排期处理的 Lint Warning，未自动修改。

### P0

- 无。

### P1

- 无（R1~R5 已全部修复并移入绿名单）。

### P2

#### R10. TPDB 多变体检索首轮非空即停
- **定位**：`data/tpdb/TpdbClient.kt:64`
- **根因与触发**：注释要求“主名命中足够多高置信候选才停止，少量结果时补充变体”，实现却是 `if (index == 0 && collected.isNotEmpty()) break`，首轮 1 条低置信结果也会终止后续变体查询。
- **影响**：创作者匹配召回不足。
- **修复方案**：① 改用 **OR 提前终止条件**：任意一轮命中精确候选（`name`/`japaneseName`/`aliases` 与目标原名、倒序名或日文名忽略大小写与多余空白后精确匹配，1 条即可）或首轮去重候选达到足量阈值（如 `>= 5`）才提前 `break`，既避免首轮 1 条模糊错配即截断后续变体，也避免要求“精确命中 >= 3”导致已精确找到目标却仍浪费配额；② 增加单次多变体检索的最大请求轮次上限（如最多 4 个核心变体）并保留 `collected.size >= 10` 封顶，防止冷门词连续请求触发 429 限流（注意 `buildSearchVariants` 当前将 `japaneseName` 放在末尾，截断上限前需将 `japaneseName` 提前至低优先级拼写回退词之前，避免日文变体被截掉）；③ 返回前按匹配度排序（精确命中置顶），避免首轮模糊错配排在首位被 UI 默认选中。
- **回归验证**：MockWebServer 测试：首轮仅返回 1 条非精确候选时继续请求后续变体并将精确命中置顶；首轮命中精确候选（即使仅 1 条）或达到足量阈值时提前停止；达到最大请求轮次上限后停止继续请求。

#### R14. 二跳离屏保活期间低内存兜底未触达（已基本解决，仅剩收尾）
- **定位**：`VideoHubApp.kt:76-89`、`ui/screens/detail/DetailScreen.kt:286-302`、`ui/components/player/ActivePlayerCoordinator.kt:53`（注：原报告定位的 `VideoPlayer.kt` 已无 `ComponentCallbacks2`，监听已上移至 `DetailScreen`）
- **根因与触发**：`DetailScreen` 虽已挂载 `ComponentCallbacks2`，但当用户从详情页继续跳往演员/下载等二级页时，`DetailScreen` 离开组合触发 `onDispose` 注销回调，而 `PlayerViewModel` 仍在返回栈保活并持有硬件解码器（`ActivePlayerCoordinator` 单槽处于 idle detached 态）；此时系统触发 `onTrimMemory(TRIM_MEMORY_COMPLETE)` 无人回调 `releaseIfIdle()`。
- **影响**：二级页或切后台遇到极端内存压力时，保活的 `ExoPlayer` 解码器未能及时释放；且 `ActivePlayerCoordinator` 已有 `evictByCoordinator()` 保存恢复快照机制，释放后返回详情页仍可无缝续播。
- **修复方案**：在 `VideoHubApp` 中重写 `onTrimMemory(level)`（主线程回调，符合 `ExoPlayer.release()` 线程要求），当 `level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE` 时调用 `activePlayerCoordinatorOrNull()?.releaseIfIdle()`（约 6 行改动即可闭环）。
- **回归验证**：单测验证 `ActivePlayerCoordinator.releaseIfIdle()` 触发 `evictByCoordinator` 保存进度/快照并释放播放器；真机/模拟器 `am send-trim-memory` 验证二跳离屏后可释放。

#### R15. 离线封面读取无上限（删除全部无确认已在 `v1.8.0` 修复）
- **定位**：`data/playback/OfflineCoverStore.kt:443,452`（`ui/screens/storage/StorageDetailScreen.kt` 批量删除与全部删除均已接入 `AppAlertDialog` 二次确认）
- **根因与触发**：`OfflineCoverStore.fetchFromCoilOrHttp` 中不仅 Coil 磁盘快照 `src.readBytes()` 无上限，HTTP 兜底的 `response.body.bytes()` 同样一次性将整份响应体读入内存，损坏文件或异常大响应体可致 OOM，且未校验实际解码边界。
- **影响**：极端损坏文件或异常响应下存在内存峰值/OOM 及写入非图片脏数据风险。
- **修复方案**：在字节读入内存**前**施加硬上限（如 `MAX_COVER_BYTES = 8MB`）：① Coil 本地文件先判 `src.length() in 1..MAX_COVER_BYTES` 并采用流式限长读取（超出即中止返回 `null`）；② HTTP 响应先拒掉 `contentLength() > MAX_COVER_BYTES`，并用限长缓冲流读取（禁止直接 `response.body.bytes()`）；③ 落盘前用 `BitmapFactory.Options(inJustDecodeBounds = true)` 校验确为合法图片且宽高非零（可选设最大边长上限），防止把 HTML/错误页写入离线封面。
- **回归验证**：单测覆盖 Coil 超大本地文件、`MockWebServer` 超大响应体（带与不带 `Content-Length`）及非图片载荷均返回 `null` 且不 OOM。

#### R17. Compose 稳定性与副作用细节
- **定位**：`data/repository/FollowedActressRepository.kt:166` 及调用方 `ChannelComponents.kt:492-494` / `ChannelVideoComponents.kt:122`（列表/详情卡片每次重组创建 Flow 并重启收集）、`ChannelComponents.kt:495-496,649-680`（Lazy item 内托管 `showGroupPicker` 与分组收集）、`FollowedScreen.kt:142`（`viewModel(key = activeSiteId)` 切站残留旧 VM 实例）、`HomeScreen.kt:750-757`（组合期读取高频 Pager 值，与 R22 联动）、`VideoPreviewDialog.kt:200-221,248`（3 路独立入场动画与组合期读取 `scrimAlpha`）
- **根因与触发**：列表卡片每次重组新建 `isFollowed` Flow 触发协程反复退订重订；Lazy item 内部持有的弹窗状态在滚出视口回收后直接丢失（`rememberSaveable` 也无法跨 Lazy item 回收恢复弹窗）；`FollowedScreen` 切站用不同 `key` 构造 VM 导致旧实例常驻 `NavBackStackEntry`。
- **影响**：列表滚动掉帧、切站后多余协程持续收集、长列表操作分组弹层时状态异常丢失。
- **修复方案**：① `FollowedActressRepository.actresses` 暴露/共享为 `StateFlow`，在列表外层（如 `ChannelScreen`）统一收集一次并下传或按列表状态比对（避免 20 张卡片同时开 20 条 Flow 收集协程，也比 `remember` 单卡 Flow 更省）；② `ChannelComponents` 中 `ActressCard` 的 `showGroupPicker` / `pickerInitialGroups` 状态与 `FollowGroupPickerSheet` 整体提升到 Lazy 列表外层宿主；③ `FollowedScreen.kt:142` 去掉 `key = activeSiteId` 改为单实例 `viewModel()` 并在 VM 内响应 `activeSiteId`；④ `HomeScreen` 轮播合并至 R22 处理；`VideoPreviewDialog` 可选合并为单 `Animatable`/绘制期读取（低优先级）。
- **回归验证**：Compose Lint 清零对应 warning + 列表滚动/切站/分组弹窗 UI 测试。

#### R19. 备份导入/导出边界不一致与本地头像路径未限制
- **定位**：`data/repository/BackupRepository.kt:88-106,158-163,221-242`
- **根因与触发**：导出时已将本地裁剪头像转为 `localAvatarData`（Base64）并清空 `customAvatarUrl` 与 `followedActresses.avatarUrl` 中的 `file://` 路径，不存在“只导路径不导 Base64”的历史格式；但导入未命中 `localAvatarData` 时仍以 `avatarFileExists` 放行 JSON 中自带的 `file://` 路径，且 `normalizedActresses` 未清理 `followedActresses.avatarUrl` 中的非 HTTP(S) 路径。
- **影响**：外部/手工修改的备份恢复后可能写入指向任意本地文件的 `file://` 路径，且导出/导入校验不对称。
- **修复方案**：直接将导入侧限制加死，不再信任备份 JSON 自带的本地文件路径：① `actressOverrides.customAvatarUrl` 仅在命中 `localAvatarData` 时解码还原为应用私有 `actress-avatars/` 下的新 `file://` 路径；未命中时非空地址仅放行合法 `http://`/`https://` 链接（复用 `isValidCustomAvatarUrl`），所有 `file://`、`content://` 或非法 scheme 一律置空（空串保持为空）；② `normalizedActresses` 同步清理 `followedActresses.avatarUrl` 中的非 `http://`/`https://` 路径，真实本地裁剪头像统一由 `restoredCustomByPath` 回填刚解码生成的新 `file://` 路径。
- **回归验证**：`BackupCodecTest` / `BackupRepositoryTest` 增加 `customAvatarUrl` 与 `followedActresses.avatarUrl` 携带 `file://`、路径穿越及非法 scheme 时被置空、合法 `https://` 与 `localAvatarData` 正常还原的用例。

#### R21a. 观看时长仅 `onCleared` 刷盘，后台被杀会丢失统计
- **定位**：`ui/screens/detail/DetailViewModel.kt:530-558,597`、`ui/screens/detail/WatchTimeAccumulator.kt:14-54`
- **根因与触发**：观看时长每累计满 30 秒才写库，不足阈值的增量仅留在内存；`watchTime.flushNow()` 仅在 `DetailViewModel.onCleared()` 调用，而切后台 `ON_STOP` / 低内存走 `persistProgressNow()` 时只持久化播放进度、不刷出观看时长。
- **影响**：用户在详情页按 Home 切后台后若被系统回收进程，最后不到 30 秒的观看时长统计丢失。
- **修复方案**：在 `persistProgressNow()` / `persistProgressNowSuspend()` 入口（`latestPlaybackProgress ?: return` 早退前）同步调用 `watchTime.flushNow()`，将内存中的待落盘观看时长一并写入数据库（通过统一持久队列/事务或现有 `sink.addPlayTime` 路径），并确保 `WatchTimeAccumulator` 线程安全或仅在主线程调用。
- **回归验证**：`DetailViewModel` / `WatchTimeAccumulator` 单测验证 `persistProgressNow()` 触发未满 30s 的观看时长落盘且不重复累计。

#### R21b. `MediaCache` 待删分片集合并发读写/移除竞态
- **定位**：`data/playback/MediaCache.kt:209-240,259-296,724-728`
- **根因与触发**：`pendingOfflineUnpinKeys` 与 `pendingAutoCleanupKeys`（`ConcurrentHashMap<String, MutableSet<String>>`）在 `queuePending*` 里先 `getOrPut` 再 `synchronized(bucket)` 写入，但 `onPlayerReleased`、`cancelPending*`、`deleteVideo` 会并发从 Map 中 `remove(videoId)` 或清空空桶；若 `remove` 发生在 `getOrPut` 与 `synchronized(bucket)` 之间，新写入的待删 key 会落入已从 Map 摘除的孤立桶中丢失或残留。
- **影响**：正在播放的视频并发解除锁定/删除/释放播放器时，可能出现延迟清理漏删或统计过滤失真。
- **修复方案**：使用 `ConcurrentHashMap.compute` / `computeIfPresent` 将“获取或创建桶 + 写入/摘除 key + 整桶提取/清理”收敛为同一个原子步骤（或统一在同一把分段/对象锁下维护两个待删映射），消除 `getOrPut` 与 `remove` 之间的窗口期。
- **回归验证**：并发单测模拟 `queuePendingOfflineUnpin`、`cancelPendingOfflineUnpin` 与 `onPlayerReleased` 交错执行，断言无 key 丢失。

#### R22. Lint 性能类告警：高频状态读取与非 lambda offset 重载
- **定位**：`ui/screens/home/HomeScreen.kt:750-757,771-775`（`FrequentlyChangingValue`，与 R17 联动）、`ui/navigation/AppBottomBar.kt:141`、`androidTest/.../RotationNoStretchTest.kt:68`（`UseOfNonLambdaOffsetOverload`）
- **根因与触发**：`HomeScreen` 轮播在组合阶段直接读取连续变化的 `pagerState.currentPageOffsetFraction` 与 `currentPage` 计算 `scale`/`alpha`，导致滑动期间每帧触发组合；`AppBottomBar` 与 `RotationNoStretchTest` 使用 `Modifier.offset(x, y)` 非 lambda 重载，动画每帧触发重新组合与布局。
- **影响**：首页轮播与底栏动画滚动时可能掉帧，属于性能与体验问题，不影响正确性。
- **修复方案**：① `HomeScreen` 将 `offset`/`scale`/`alpha` 计算整块下沉到 `Modifier.graphicsLayer { ... }` 内部（连续浮点值下沉绘制/图层阶段，不要用 `derivedStateOf`），并把 `currentActualPage` 读取移入 `onClick` 回调中；② `AppBottomBar.kt:141` 与 `RotationNoStretchTest.kt:68` 改用 `.offset { IntOffset(...) }` lambda 重载，将动画读取下沉到放置（placement）阶段。
- **回归验证**：对应 Compose Lint Warning（`FrequentlyChangingValue` 与 `UseOfNonLambdaOffsetOverload`）清零 + `RotationNoStretchTest` 等相关 UI 测试通过。

### P3

- **R21（P3 保留项）**：`MainActivity.kt:253-277` PiP 进入失败时 `notifyPipEnterFailed()` 已复位 `isEnteringPipMode` 与 `isInPip`、不会卡在 PiP 形态，仅 `VideoPlayer.kt:460-464` 的 `isControllerVisible` 未主动恢复（点屏即可唤出）；`PlayerViewModel` 运行期修改 `backBufferSize` 未下发；`CrossSiteActressResolver` 预算耗尽写入 12h 负缓存、部分路径归一化仅剥离 `?` 未剥离 `#`、头像负缓存上限非严格；`ChannelScreen` 刷新/头像补全等回调并发细节；`HomeScreen`/`ChannelScreen` 其他可访问性/稳定性细节。（注：原 R21 中观看时长后台刷盘与 `MediaCache` 待删分片竞态已提升至 P2 的 R21a/R21b；`FollowedScreen` 残留 ViewModel 已归入 R17；`OfflineCoverStore` 经核对无负缓存机制。）
- **R24（P3）依赖与 targetSdk 升级**：`GradleDependency` 9 条、`NewerVersionAvailable` 7 条、`AndroidGradlePluginVersion` 2 条、`OldTargetApi` 2 条（`gradle/libs.versions.toml`、`app/build.gradle.kts:55`）。**影响**：不升级不影响当前构建与功能，但会错过依赖安全修复与新系统兼容适配；`targetSdk` 落后时新系统可能启用兼容模式。**方案**：单独开升级分支，分批升级 AGP/Kotlin/Compose BOM/AndroidX 与 `targetSdk`，每批跑全量门禁并做真机回归。（注：当前版本栈已较新，且 `navigationCompose = "2.9.8"` 因 2.10+ 预测性返回退化而刻意锁定，暂不建议盲目升级。）
- **R25（P3）低风险 Lint 清理批次**：`UnusedResources` 28 条（未使用资源，仅包体/维护噪音）、`UseKtx` 14 条、`ModifierParameter` 12 条、`DiscouragedApi` 1 条（`PlayerHelpers.kt:135` 资源反射）、`ConstantLocale` 2 条（`TimeFormat.kt:12-13` 类加载时固定 Locale）、`Typos` 1 条、`EmptySuperCall` 1 条、`ObsoleteSdkInt` 1 条；`RequiresFeature` 2 条（`PlaybackResolver.kt:327,566`）已有 `webMessageSupported` 判断，可顺手补显式 Feature 守卫。**影响**：基本无运行时风险，主要是代码整洁、包体与可维护性。**方案**：按资源清理、KTX/Compose 规范、零散修复分小步提交，每步跑单测与 `lintDebug` 对比 Warning 数。
- **无需处理（已核对误报/非问题）**：`MissingOnRenderProcessGone` 6 条（匿名 `WebViewClient` 已实现回调）、`StaticFieldLeak` 1 条（持有 `applicationContext`，不泄漏 Activity）。
- **统一建议**：按“纯逻辑提取 → 单测覆盖 → 小步提交”处理，不与 P1 修复混在同一提交。

### P4（暂不排期：仅折叠屏/多窗口场景触发）

> 因 `WindowSize.kt:32-36` 已通过 `smallestScreenWidthDp >= 600` 门控将普通手机横竖屏排除在展开态之外，且当前无折叠屏目标用户，以下两项降级为 P4 留档，后续如有折叠屏/分屏适配计划再启用。

- **R18（P4）紧凑/展开外壳切换重建 NavController 丢返回栈**：`ui/navigation/VideoHubNavigation.kt:110-177,238-374`。宽度跨 840dp 断点时紧凑态单 NavHost 与展开态双 NavHost 分支重建，`rememberNavController` 重新创建，导致折叠屏展开/分屏拖拽跨越断点时跳回首页。**后续方案**：将两套 NavController 提升到稳定层级并保存/恢复路由栈，或结合 `ExpandedBackStackOrder` 做断点迁移与真机验证。
- **R23（P4）窗口宽度读取使用 `Configuration.screenWidthDp` 而非容器尺寸**：`ui/screens/detail/DetailComponents.kt:570-571`、`ui/util/WindowSize.kt:34`、`androidTest/.../ActressHeroCardTest.kt:104`（`ConfigurationScreenWidthHeight` 4 条）。在折叠屏展开、分屏、小窗下 `screenWidthDp` 与窗口容器实际宽度可能不一致（注：`DetailScreen` 的 PiP 小窗布局已改用 `BoxWithConstraints` 约束，不受此项影响）。**后续方案**：统一改用 `LocalWindowInfo.current.containerSize` 或 `BoxWithConstraints` 计算容器尺寸，注意联动验证 `MainActivity` 启动期 `createConfigurationContext` 配置覆盖逻辑。

---

## 四、跨层架构风险与 40KB+ 大文件重构路线图

### 1. 跨层链路反证结论

| 链路 | 结论 | 备注 |
| --- | --- | --- |
| A：DetailScreen/ViewModel → PlaybackResolver → VideoPlayer → MediaCache | 已修 `onPlaybackReady` 缓存标记、切版本当前帧上报、WebView 渲染崩溃、切集进度竞态、主线程索引/缓存写、进度/历史写入串行队列、竖屏 Seek 目标时间、单槽播放器协调 | 播放器与详情状态耦合在 80KB 级文件中 |
| B：DetailViewModel → DetailRepository → CrossSite*Resolver → Room | 已修版本探测瞬时失败负缓存、标准封面缓存回填、封面存活保护、URL 解析容错、配置回写异常、`PageCacheStore` 写异常收敛、多表事务回滚、对端详情缓存双写与日文展示名回填 | 跨站解析器多为 60KB+，需拆分 |
| C：PlaybackResolver/RelatedResolver → WebViewSecurity → HostAllowlist → HttpClient | 已修非规范 IPv4 绕过（含前导零八进制）、渲染进程崩溃、日志脱敏、抓流代次门控；`HostAllowlist` 其余重定向/编码边界经反证未发现可绕过路径 | 建议补充 fuzz/边界单测 |
| D：MainActivity → AppLockGate → VideoPlayer → WatchTimeAccumulator | 已修 PiP 关闭误判、AppLock 凭据移除锁死与实时重检、息屏同步加固与真实横屏判断、PiP 渐隐尾帧；仍存观看时长落盘时机（R21a） | 主状态机改动需真机验证 |
| E：StorageScreen → CacheManager → MediaCache/OfflineDownloadManager/CoverCacheManager | 已修钉住缓存假删除、索引损坏守卫、落盘失败重试、下载封面保护、下载任务替换竞态与锁外 I/O、下载路由与活跃播放延迟删除、批量/全部删除二次确认与剩余空间提示；仍存离线封面读取上限（R15） | 存储语义最复杂，建议先补状态机单测 |

### 2. 大文件热点与增量拆分路线图（按风险/收益排序）

| 优先级 | 文件 | 大小 | 主要风险 | 增量拆分方案 |
| --- | --- | --- | --- | --- |
| 1 | `data/playback/MediaCache.kt` | 87KB | 主线程 I/O、缓存池/索引/暂存/封面职责混杂，任何改动影响离线播放 | 拆为 `MediaCache`（门面，保持公开签名）→ `MediaCacheAutoPool` / `MediaCacheOfflinePool`（SimpleCache 与 key 归属）→ `MediaCacheManifest`（HLS 解析/预取）→ `MediaCacheStaging`（内存暂存与提交）→ `MediaCacheCover`（离线封面联动）；先提取纯函数与单测 |
| 2 | `ui/screens/detail/DetailComponents.kt` | 85KB | 详情页 50+ 组件/弹层集中，重组与状态互相牵连 | 按区域拆文件：`DetailHeaderComponents`、`DetailInfoComponents`、`DetailRelatedComponents`、`DetailOfflineSheet`、`DetailDialogs`；纯展示组件先行，状态提升到 Screen/VM |
| 3 | `ui/screens/detail/DetailScreen.kt` | 82KB | 巨型 Composable + 多副作用 + 进度/版本/离线/收藏逻辑交织 | 拆出 `DetailStateHolders`（remember/LaunchedEffect 聚合）、`DetailActions`（收藏/缓存/切版本回调）、`DetailPlaybackSection`；目标 Screen < 30KB |
| 4 | `ui/screens/channels/ChannelScreen.kt` | 77KB | TPDB 搜索/匹配、频道列表、演员卡片、弹层同文件 | 拆 `ChannelTpdbController`（可单测搜索状态机）、`ChannelListSections`、`ChannelMatchSheet` |
| 5 | `data/repository/CategoryRepository.kt` | 77KB | 列表分页/缓存/跨站增强/解析耦合，单测难覆盖 | 拆 `CategoryPageLoader`、`CategoryCacheWriter`、`CategoryCrossSiteEnricher`；页面状态 reducer 提取纯函数 |
| 6 | `ui/components/player/VideoPlayer.kt` | 66KB | 播放器生命周期/手势/轨道/进度/控制器耦合，真机回归成本高 | 拆 `PlayerLifecycleEffects`、`PlayerProgressReporter`、`PlayerTrackController`、`PlayerGestureLayer`；保持单一 ExoPlayer 所有权 |
| 7 | `data/repository/DetailRepository.kt` | 65KB | 详情抓取/解析/缓存/跨站/语种标题混合 | 拆 `DetailFetcher`、`DetailParserAdapter`、`DetailCacheWriter`、`DetailEnricher`；缓存写统一走 `PageCacheStore` 安全封装 |
| 8 | `data/crosssite/CrossSiteActressResolver.kt` | 63KB | 名称变体、TPDB 查询、负缓存/预算、限流交织 | 拆 `ActressNameVariants`、`ActressMappingCache`、`TpdbPerformerSearch`、`ActressResolutionBudget`；先为匹配/负缓存补纯逻辑单测 |
| 9 | `ui/screens/profile/ProfileScreen.kt` / `ProfileComponents.kt` | 62KB / 55KB | 个人页分区多、状态多 | 按 Tab/区块拆组件文件，ViewModel 状态按 section 暴露 |
| 10 | `ui/screens/detail/DetailViewModel.kt` | 59KB | 详情状态机、进度、版本、推荐、缓存多职责 | 拆 `DetailProgressController`（可测状态机）、`DetailVersionController`、`DetailRelatedController`，ViewModel 仅做编排 |
| 11 | `data/playback/MediaCacheIndex.kt` | 53KB | 索引读写/汇总/清理/封面/孤儿对账集中 | 拆 `MediaCacheIndexStore`（持久化）→ `MediaCacheSummaryBuilder`、`MediaCacheCleanupPolicy`、`OrphanKeyReconciler`（纯逻辑+单测） |
| 12 | `ui/icons/AppIcons.kt` | 50KB | 图标集中但变更风险低 | 低优先级；可按业务域拆或保留 |
| 13 | `ui/screens/storage/StorageDetailScreen.kt` | 49KB | 列表/弹窗/删除/置顶逻辑 | 拆 `StorageMediaList`、`StorageDeleteActions`、`StorageSummary` |
| 14 | `data/source/LtxJavParsers.kt` | 48KB | 多页面解析器 + 名称/路径工具 | 拆 `LtxListParsers`、`LtxDetailParsers`、`LtxPathUtils`；解析器输出纯数据便于 fixture 测试 |
| 15 | `ui/screens/downloads/DownloadsScreen.kt` / `PlayerHelpers.kt` / `StorageScreen.kt` / `PlayerControls.kt` | 44/43/43/40KB | 中等 | 按“纯工具先行、UI 区块随后”的同一策略逐步拆分 |
| 16 | `HomeScreen.kt` / `FollowedViewModel.kt` / `AppLockGate.kt` / `PlayerControlComponents.kt` / `FollowedScreen.kt` | 37-39KB | 含 R17 等状态机问题 | 与对应红名单项一起重构，避免二次返工 |

**实施原则**：每一步只做“移动 + 可见性调整 + 保持公开 API/行为不变”，先提取纯逻辑并补单测，再拆 UI/副作用；每个提交独立通过 `:app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug`；不触碰 `app/schemas/` 与历史 Migration。

---

## 附注

- 审计开始前的本地未提交改动（`.gitignore` 修改、`docs/guru-analysis.md`、`docs/guru-fixtures/`）已保存在 `git stash@{0}`（`pre-audit WIP snapshot (gitignore + guru analysis)`），未纳入审计分支，也未丢失。
- 报告单独提交（`docs: add deep code audit report`），不计入 19 个业务修复提交。
