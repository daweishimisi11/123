# 深度代码审计与修复报告（当前分支）

- 审计对象：`com.av123.video`（工作目录 `C:\test_code\123_android`）
- 历史审计基线：`main @ 0081013`（`v1.7.2-test.8`）
- 当前已同步主线：`main @ 31d4e86`（含 `v1.8.0` 及后续关注页名称解析优化）
- 工作分支：`audit/deep-review-fixes`（已合并同步 `main @ 31d4e86`）
- 审计方式：7 名子 Agent 并行只读审阅 + 跨层链路反证 + 分级 TDD 修复 + 复审增补修复与 `v1.8.0` 主线同步 + 全量门禁验收

---

## 一、执行摘要

### 1. 基线 vs 修复后

| 指标 | 基线（`0081013`） | 初轮审计分支（`1cd1b3b`） | 同步 `v1.8.0` 后 | 复审集成门禁后（当前） | 变化（vs 基线） |
| --- | --- | --- | --- | --- | --- |
| Debug 单元测试类数 | 74 | 95 | 96 | 103 | +29 |
| Debug 单元测试用例数 | 400 | 500 | 522 | 560 | +160 |
| 失败/错误/跳过 | 0 / 0 / 0 | 0 / 0 / 0 | 0 / 0 / 0 | 0 / 0 / 0 | 全绿 |
| `assembleDebug` | 通过 | 通过 | 通过 | 通过 | — |
| `compileDebugAndroidTestKotlin` | 通过 | 通过 | 通过 | 通过 | — |
| `compileReleaseKotlin` | 通过 | 通过 | 通过 | 通过 | — |
| `lintDebug` | 0 Error / 102 Warning | 0 Error / 96 Warning | 0 Error / 95 Warning | 0 Error / 93 Warning | Warning -9 |
| 红线文件（`app/schemas/` 等）改动 | — | 无 | 无 | 无 | 通过 |

全量门禁命令：

```powershell
.\gradlew.bat lintDebug testDebugUnitTest assembleDebug compileDebugAndroidTestKotlin compileReleaseKotlin --console=plain --max-workers=2
```

结果：`BUILD SUCCESSFUL`（103 个测试类 / 560 个用例全绿，0 失败 / 0 错误 / 0 跳过，`assembleDebug`、`compileDebugAndroidTestKotlin` 与 `compileReleaseKotlin` 全部通过，Lint `0 Error / 93 Warning`，无新增 Lint Error，`FrequentlyChangingValue` 与 `UseOfNonLambdaOffsetOverload` 已清零；AppLock 浮层 `git grep` 规范检查通过）。

> 说明：Lint 的 `MissingOnRenderProcessGone` 从 12 条降至 6 条，剩余 6 条仍指向已实现 `onRenderProcessGone` 的匿名 `WebViewClient`（含销毁用的安全空客户端），属 Lint 检测器对 Kotlin 匿名对象回调的误报，已人工核对回调存在且返回 `true`。当前 93 条 Warning 已完成分级：需排期处理项见红名单 R24~R25 及 P3 保留项，已核对为误报或无需改动的项不再单列。

### 2. 分级结果统计

- **自动修复（绿名单）**：33 项基础审计修复（已裁剪 `e3bbee1`/`d2448f3` 异步启动竞态并加固 `0d57155` 与 `e8eeafc`）+ `v1.8.0` 复审增补修复（`4e8ddef`、`8ea74fe`、`655de7c`、`1fd9966`）+ 本轮队列修复 8 项（R14、R15、R19、R21a、R10、R21b、R17、R22），全部通过门禁验证。
- **手动决策（红名单）**：P0 0 项、P1 0 项、P2 0 项（原 P2 8 项已全部修复并移入绿名单；其中 R15 的“删除全部无确认”已在 `v1.8.0` 解决）、P3 3 项（合并列出）、P4 2 项（R18、R23，仅折叠屏/多窗口场景触发，当前暂不排期）。
- **回滚/裁剪说明**：① 合并至 `main` 并同步回本分支时，裁剪了原 `e3bbee1` + `d2448f3` 中导致冷启动配置竞态与缓存静默未命中的 `SiteConfigStore(hydrateAsync = true)` 与 `PlaybackCache(loadSynchronously = false)` 改动（仅保留索引进度异步防抖与切版本非阻塞落盘，对应同步移除 `SiteConfigAsyncHydrationTest` 与 `PlaybackCacheWarmupTest`）；② `0d57155` 进一步收紧前导零八进制 IPv4 正则（`29b0133`）；③ `e8eeafc` 将 `OfflineDownloadTaskCoordinator` 磁盘 I/O 移出 `synchronized(lock)` 锁外（`b735805`）。

### 3. Top 5 系统性风险

1. **主线程同步磁盘/索引读写与写放大**：`MediaCache`/`MediaCacheIndex` 的同步落盘、`PlaybackCache` 首次同步加载、`SiteConfigStore` 构造期读文件、播放器 5s 周期进度写入触发整份索引 JSON 重写、详情页多处 `runBlocking`，是卡顿/ANR 与掉帧的最大来源。
2. **播放器与详情页生命周期/进度落盘竞态**：`VideoPlayer` 的 keep-alive detach 与切集、`DetailViewModel` 的 `persistScope` 与阻塞落盘并存、`WatchTimeAccumulator` 仅在 `onCleared` 刷盘，存在旧进度覆盖新进度、续播位置回退、切集丢进度等时序问题。
3. **WebView 抓流与页面解析的异步竞态**：`retryResolve` 与 `captureEpoch` 的旧页面回调归属、解析器对脏 DOM/非法 URL 的容错边界，容易在弱网/站点改版时表现为“重试无效/串集/解析失败”。
4. **启动期与缓存写入异常逃逸**：`appScope` 内未捕获异常（设置收集、旧数据迁移）、`PageCacheStore.put*` 抛出的 Room/磁盘异常从 `onSuccess` 逃逸、离线下载任务替换竞态，可能直接导致进程崩溃或数据回滚。
5. **40KB+ 巨型文件阻碍并发演进**：`MediaCache.kt`（87KB）、`DetailComponents.kt`（85KB）、`DetailScreen.kt`（82KB）、`ChannelScreen.kt`（77KB）、`CategoryRepository.kt`（77KB）、`VideoPlayer.kt`（66KB）、`DetailRepository.kt`（65KB）、`CrossSiteActressResolver.kt`（63KB）等集中了过多职责，回归半径大、合并冲突高。

---

## 二、绿名单：自动修复清单（41 项）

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
| 34 | `6fcb53a`、`69634d3`、`110dff3` | P2 | `VideoHubApp.kt:92-97,178-179`、`PlayerViewModel.kt:278` | 二跳离屏时 `DetailScreen` 已 `onDispose` 注销 `ComponentCallbacks2`，保活中的 `PlayerViewModel` 仍持有硬件解码器，`onTrimMemory` 无人调用 `releaseIfIdle()`；复审发现 `compileSdk 37 / targetSdk 36` 下 Android 14+ 不再派发已废弃的 `TRIM_MEMORY_COMPLETE`，`69634d3` 与 `110dff3` 将 `VideoHubApp` 与 `PlayerViewModel.onTrimMemory` 阈值统一调整为 `TRIM_MEMORY_BACKGROUND`（并补 `onLowMemory()` 兜底），仅释放已 `detach` 空闲实例 | `TrimMemoryReleaseTest`（5 用例：含 `UI_HIDDEN` 不释放、`BACKGROUND`/`MODERATE`/`COMPLETE` 及 `PlayerViewModel.onTrimMemory` 触发释放、播放中不释放）：红（编译）→绿 |
| 35 | `6dffd79`、`69634d3` | P1 | `data/playback/OfflineCoverStore.kt:39-40,447-568` | `fetchFromCoilOrHttp` 对 Coil 本地快照 `readBytes()` 与 HTTP `response.body.bytes()` 均无长度上限且不校验图片格式，损坏文件/异常大响应可致 OOM 并把 HTML 错误页写入离线封面；`6dffd79` 施加 `MAX_COVER_BYTES = 8MB` 硬上限、流式限长读取与 `inJustDecodeBounds` 校验，`69634d3` 进一步加固空白 `normCode` 分支并发锁、`.tmp` `finally` 清理、防整型溢出与 `contentLength == 0L` 快速返回 | `OfflineCoverFetchBoundsTest`（10 用例：超大本地文件、超大 HTTP 响应含/不含 Content-Length、零字节响应、非图片/非法/空载荷、合法图片与空白编号边界）：红（编译）→绿；回归 `OfflineCoverStoreUpgradeTest` 通过 |
| 36 | `db40b58`、`126f0ae` | P1 | `data/repository/BackupRepository.kt:76-119,203,261-291` | 导入未命中 `localAvatarData` 时仍以 `avatarFileExists` 放行备份 JSON 自带的 `file://` 路径，且 `followedActresses.avatarUrl` / `tpdbAvatarUrl` / `ActressMappingEntity.avatarUrl` 清洗不完整；`126f0ae` 改为先解码并追踪新旧文件（事务成功后删旧、失败清新生文件），统一清洗 `tpdbAvatarUrl` 与手工映射 `avatarUrl`，无 `appContext` 导出亦清理 `file://` `customAvatarUrl`，关注列表补充 `normalizedJapaneseName` 兜底匹配 | `BackupImportSanitizationTest`（5 用例：override `customAvatarUrl` / `tpdbAvatarUrl` / 映射头像清洗、合法 `https://` 保留、`localAvatarData` 事务安全还原新 `file://` 路径、followed 头像清洗与日文规范名回填）：红（编译）→绿；回归 `BackupCodecTest` 通过 |
| 37 | `ed1db65`、`126f0ae` | P2 | `ui/screens/detail/DetailViewModel.kt:530-533,557-560`、`WatchTimeAccumulator.kt:23,37,43` | 观看时长每累计满 30s 才写库，不足阈值的增量仅在内存，`watchTime.flushNow()` 仅在 `onCleared` 调用，切后台/低内存走 `persistProgressNow` 时只落进度不刷时长；`ed1db65` 在 `persistProgressNow()` / `persistProgressNowSuspend()` 入口同步刷盘并加同步保护，`126f0ae` 移除 `onCleared()` 内冗余二次 `flushNow()` | `WatchTimePersistFlushTest`（5 用例：未满 30s 时 `persistProgressNow` 落盘、重复调用与 `onCleared` 不重复累计、无播放进度时 `persistProgressNow` / `persistProgressNowSuspend` 仍刷盘）：红→绿；回归 `WatchTimeAccumulatorTest` 等 detail 包单测通过 |
| 38 | `a03a366`、`126f0ae` | P2 | `data/tpdb/TpdbClient.kt:46-71,91-129,131-166,195-197` | `searchPerformersMultiVariant` 首轮 `collected.isNotEmpty()` 即停，且 `japaneseName` 排在拼写回退词之后、未按匹配度排序；`126f0ae` 进一步修复 `foldedWords` 小写变体挤占 `MAX_VARIANT_REQUESTS = 4` 预算槽位的问题，保留首字母大写、支持从 `name` 括号提取日文变体、改用 `Normalizer.Form.NFKC` 覆盖全角/半角并补充空白 token 早退 | `TpdbClientMultiVariantTest`（5 用例：模糊首轮继续请求、首轮精确命中提前停止、首轮 >= 5 条提前停止、最大轮次与变体顺序、首字母大写与 NFKC 匹配）：红→绿；回归 `TpdbClientTest` 通过 |
| 39 | `e838acd`、`69634d3` | P2 | `data/playback/MediaCache.kt:207-217,259-349,777-786` | `pendingOfflineUnpinKeys`/`pendingAutoCleanupKeys` 与紧邻 `activeManualDownloadGenerations` 在 `getOrPut` 后异步写入，与并发 `remove` 交错会丢失或残留孤立桶；`e838acd` 与 `69634d3` 统一改用 `ConcurrentHashMap.compute`/`computeIfPresent` 将建桶写入、移除清理与整桶提取收敛为原子步骤，`deleteVideo` 改用 `cancelPendingOfflineUnpin` | `MediaCachePendingBucketConcurrencyTest`（6 用例：offline unpin/auto cleanup 并发写入与 release/cancel 交错、drain 语义、以及 `activeManualDownloadGenerations` 8,000 轮并发回归）：红→绿；回归 `MediaCacheRoutingAndGuardTest` 通过 |
| 40 | `10d69b7`、`840a737` | P2 | `data/repository/FollowedActressRepository.kt:124-140`、`ui/screens/channels/ChannelComponents.kt:83-91,112-280,521-677`、`ChannelScreen.kt`、`ChannelVideoComponents.kt`、`ui/screens/followed/FollowedScreen.kt`、`FollowedViewModel.kt` | 列表/详情卡片每次重组新建 `isFollowed` Flow 重启收集；分组弹层位于 Lazy item 内易丢失；`FollowedScreen` 用 `viewModel(key = activeSiteId)` 切站残留旧 VM。`10d69b7` 共享 `StateFlow`、提升弹层并改为单实例 `FollowedViewModel`；`840a737` 将 `ChannelScreen` 分组弹层状态合并为原子 `FollowPickerState` 取消重复点击协程并隔离生命周期、`FollowedViewModel` 改为订阅已共享 `actresses` 避免重复富化及退关后僵尸回写 | `FollowedViewModelActiveSiteTest`（2 用例：`preferredSiteAndPath` 与 `FOLLOW_CURRENT` 切站补拉/复用缓存回归）：红（编译）→绿；回归 `FollowedViewModelTest`、`FollowedActressRepositoryTest`、`RepositoryTransactionRollbackTest` 通过 |
| 41 | `10d69b7` | P2 | `ui/screens/home/HomeScreen.kt:747-775`、`ui/navigation/AppBottomBar.kt:141`、`androidTest/.../RotationNoStretchTest.kt:69` | 首页轮播在组合阶段读取高频 `pagerState.currentPage`/`currentPageOffsetFraction` 计算 scale/alpha，滑动每帧触发重组；底栏指示器与旋转测试使用非 lambda `Modifier.offset(x, y)` 重载。现将轮播 `offset/scale/alpha` 下沉到 `Modifier.graphicsLayer { ... }`、`currentActualPage` 读取移入 `onClick`，两处 `offset` 改用 lambda 重载将读取下沉到放置阶段 | Lint `FrequentlyChangingValue` 与 `UseOfNonLambdaOffsetOverload` 告警清零（`lintDebug` 0 Error / 93 Warning，较基线 -9）；`RotationNoStretchTest` 断言未改动，`compileDebugAndroidTestKotlin` 通过 |

### 二之一、`v1.8.0` 复审与缺口同步修复（已合并自 `main @ 1fd9966`）

| Commit | 领域 | 主要内容与验证 |
| --- | --- | --- |
| `4e8ddef` | UI / 关注与收藏 / 图标 | ① `FavoriteRepository` 分组名称上限提至 `30` 字符并在 `FavoritesSheets` / `FavoritePickerSheet` 补单行省略号；② `FollowedScreen` 调整 `FollowedActressChip` 为第 1 行英文、第 2 行日文且顶部对齐，新增 `formatJapaneseNameForCompactDisplay` 精简括号别名；③ `CategoryRepository` / `FeedRepository` / `FollowedActressRepository` / `ChannelScreen` 补齐 `japaneseDisplayName` 优先展示；④ `LauncherIconManager` 增加 `MATCH_DISABLED_COMPONENTS` 探测与双包名回退。已补单测及更新 `FollowedChipAlignmentTest` |
| `8ea74fe` | 播放器 / 应用锁 / PiP / 单槽协调 | ① 修复竖屏隐藏控制栏横滑 `PortraitMiniSeekBar` 下 `SeekTimeBubble` 不显示目标时间的回归（同步显示目标时间 + 差值并对齐全宽轨道几何）；② `AppLockGate` 改用 `rememberRealLandscape()`、`ACTION_SCREEN_OFF` 同步更新 `FLAG_SECURE`、生物识别 `onError` 实时重检系统凭据；③ `VideoPlayer` 在 `pipHidden` 时改用 `ExitTransition.None`、PiP 关闭清理 `wasPlayingOnPause`、旋转过渡屏蔽 `pipLayoutListener`；④ 新增 `ActivePlayerCoordinator` 挂载至 `VideoHubApp`，避免跨详情页保留多个活跃 `ExoPlayer` 实例 |
| `655de7c` | 离线隔离 / 存储 UI / 跨站缓存 | ① `OfflineDownloadManager` 开下前冲刷目标分集 `memoryStaging`、`DynamicAutoOrStagingDataSource` 下载期并发播放直写 `offlineCache`、`removeAutoOriginals` 遇活跃播放延后删除、`MediaManifestSnapshot` 追踪 `auxiliaryKeys`（`initSeg`/`keyUri`）；② `StorageDetailScreen(DOWNLOADS)` 新增多选批量删除与 `AppAlertDialog` 二次确认（同步解决 R15 “删除全部无确认”）及 `StatFs` 可用空间 / `< 1 GB` 预警；③ `CrossSiteVersionResolver` 与 `DetailRepository` 将探测拿到的对端详情写回 `pageCacheStore.putDetail(...)` 并回填 `japaneseDisplayName` |
| `1fd9966` | 发版文档 | 同步 `AppChangelog.kt`（`v1.8.0`）与 `README.md` |
| `7d1fe95`、`31d4e86` | 关注页名称解析优化 | 放开内页次要名称日文字符限制（英文与其他语言正常显示），优化 `FollowedScreen` 紧凑名扫描并在主名重复时回退展示括号首别名；`FollowedCompactNameTest` 补充多别名/重复主名回归用例 |

### 二之二、复审加固与集成补充（4 笔复审提交 + 1 笔测试去竞态修复）

| Commit | 复审范围 | 核心加固与定向验证 |
| --- | --- | --- |
| `69634d3` | R14 / R15 / R21b（playback） | ① 将 `VideoHubApp.onTrimMemory` 释放空闲播放器阈值由已废弃的 `TRIM_MEMORY_COMPLETE` 下调至 `TRIM_MEMORY_BACKGROUND`（适配 Android 14+ 并补 `onLowMemory()` 兜底）；② `OfflineCoverStore` 空白 `normCode` 分支补齐 `indexLock` 二次检查与 `runCatching`，`writeAtomically` 增加 `finally` 清理 `.tmp`，`readLimitedBytes` 防整型溢出、`contentLength == 0L` 快速返回；③ `MediaCache.activeManualDownloadGenerations` 同步改用 `compute`/`computeIfPresent` 消除并发摘桶竞态。定向 6 个测试类 31 用例全绿 |
| `110dff3` | `PlayerViewModel.onTrimMemory` 对齐 | 复用 `shouldReleaseIdlePlayerOnTrimMemory(level)`，同步将 `PlayerViewModel.onTrimMemory` 释放阈值对齐至 `TRIM_MEMORY_BACKGROUND`，保留 `TRIM_MEMORY_RUNNING_LOW` 先落盘逻辑。定向 4 个测试类 22 用例全绿 |
| `126f0ae` | R19 / R10 / R21a（data） | ① `BackupRepository` 改为先解码并追踪新旧头像文件（事务成功后删旧、失败清新生文件），统一清洗 `ActressOverrideEntity.tpdbAvatarUrl` 与 `ActressMappingEntity.avatarUrl`，无 `appContext` 导出亦清理 `file://` 路径，关注列表补充 `normalizedJapaneseName` 兜底匹配；② `TpdbClient` 修复小写 `foldedWords` 挤占 4 槽请求预算，保留首字母大写、支持括号提取日文变体并改用 `Normalizer.Form.NFKC`；③ 移除 `DetailViewModel.onCleared()` 冗余二次 `watchTime.flushNow()`。定向 9 个测试类 37 用例全绿 |
| `840a737` | R17 + R22（UI） | ① `ChannelScreen` 合并分组弹层为原子 `FollowPickerState`，取消并发重复点击协程并以 `key(targetSiteId, target.path)` 隔离状态；`ChannelVideoComponents` 为 `isFollowed` 加 `remember` 并取消重复切换协程；② `FollowedViewModel` 订阅已共享 `actresses` 避免每次变更重复富化，并在 `updateFeedState` 增加在关注守卫防止取关后回调回写僵尸条目；补强 `FOLLOW_CURRENT` 切站单测。定向 7 个测试类 27 用例全绿，`compileDebugAndroidTestKotlin` 与 `lintDebug` 通过 |
| `2af7c1c` | `VersionDedupKeyTest` 去调度竞态 | 确认生产代码 `CrossSiteRateLimiter.dedup` 无竞态；将 `VersionDedupKeyTest` 并发探测用例由 `runBlocking` + `Dispatchers.Default`/`Unconfined` 改为 `runTest` + `StandardTestDispatcher(testScheduler)` + `runCurrent()` 显式调度同步，消除第 2 协程尚未进入 `inFlight` 时第 1 协程即完成移键的调度竞态。连续 5 轮定向测试及全量门禁均全绿 |

---

## 三、红名单：手动决策清单（按 P0 → P1 → P2 → P3 → P4）

> 以下问题均涉及架构/状态机重写、跨模块业务取舍、需要真机/动态验证或改动高风险公共契约，以及需排期处理的 Lint Warning，未自动修改。

### P0

- 无。

### P1

- 无（R1~R5 已全部修复并移入绿名单）。

### P2

- 无（R10、R14、R15、R17、R19、R21a、R21b、R22 已全部修复并移入绿名单）。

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

## 四、跨层架构风险

### 1. 跨层链路反证结论

| 链路 | 结论 | 备注 |
| --- | --- | --- |
| A：DetailScreen/ViewModel → PlaybackResolver → VideoPlayer → MediaCache | 已修 `onPlaybackReady` 缓存标记、切版本当前帧上报、WebView 渲染崩溃、切集进度竞态、主线程索引/缓存写、进度/历史写入串行队列、竖屏 Seek 目标时间、单槽播放器协调 | 播放器与详情状态耦合在 80KB 级文件中 |
| B：DetailViewModel → DetailRepository → CrossSite*Resolver → Room | 已修版本探测瞬时失败负缓存、标准封面缓存回填、封面存活保护、URL 解析容错、配置回写异常、`PageCacheStore` 写异常收敛、多表事务回滚、对端详情缓存双写与日文展示名回填 | 跨站解析器多为 60KB+，需拆分 |
| C：PlaybackResolver/RelatedResolver → WebViewSecurity → HostAllowlist → HttpClient | 已修非规范 IPv4 绕过（含前导零八进制）、渲染进程崩溃、日志脱敏、抓流代次门控；`HostAllowlist` 其余重定向/编码边界经反证未发现可绕过路径 | 建议补充 fuzz/边界单测 |
| D：MainActivity → AppLockGate → VideoPlayer → WatchTimeAccumulator | 已修 PiP 关闭误判、AppLock 凭据移除锁死与实时重检、息屏同步加固与真实横屏判断、PiP 渐隐尾帧、观看时长随进度落盘刷出（R21a） | 主状态机改动需真机验证 |
| E：StorageScreen → CacheManager → MediaCache/OfflineDownloadManager/CoverCacheManager | 已修钉住缓存假删除、索引损坏守卫、落盘失败重试、下载封面保护、下载任务替换竞态与锁外 I/O、下载路由与活跃播放延迟删除、批量/全部删除二次确认与剩余空间提示、离线封面限长读取与图片校验（R15） | 存储语义最复杂，建议先补状态机单测 |

> 说明：原「大文件热点与增量拆分路线图（按风险/收益排序）」及实施原则已抽离并归档至 `docs/audits/v1.8.2-大文件拆分/大文件拆分报告1-草案.md`，配套评审分析见 `docs/audits/v1.8.2-大文件拆分/大文件拆分报告2-草案.md`（均为历史草案），最终综合实施方案见 `docs/audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md`。

---

## 附注

- 审计开始前的本地未提交改动（`.gitignore` 修改、`docs/guru-analysis.md`、`docs/guru-fixtures/`）已保存在 `git stash@{0}`（`pre-audit WIP snapshot (gitignore + guru analysis)`），未纳入审计分支，也未丢失。
- 报告单独提交（`docs: add deep code audit report`），不计入 19 个业务修复提交。
- 本轮队列修复共 7 个业务修复提交覆盖 8 项（R14、R15、R19、R21a、R10、R21b，以及 R17+R22 合并 1 个）与对应 6 个 `docs: 更新审计报告（…）` 提交，外加 1 个最终门禁报告提交；随后复审集成阶段追加 4 笔复审加固提交（`69634d3`、`110dff3`、`126f0ae`、`840a737`）、1 笔测试去竞态修复（`2af7c1c`）及 `v1.8.1` 发版文档更新，且已于 `2af7c1c` 通过完整 Phase 2 全量门禁验证（103 测试类 / 560 用例全绿、`lintDebug` `0 Error / 93 Warning`、`assembleDebug` / `compileDebugAndroidTestKotlin` / `compileReleaseKotlin` 及 AppLock 浮层规范全绿）；均未触碰 `git stash@{0}`。
- 队列修复期间工作区出现 `AGENTS.md`（新增“大文件增量拆分规范”）与 `.agents/skills/android-ci-release/SKILL.md`（分级本地校验与非交互推送更新）未提交改动，已在集成阶段核对后提交至本分支（`c7f2596`）。
