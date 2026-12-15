# 深度代码审计与修复报告（当前分支）

- 审计对象：`com.av123.video`（工作目录 `C:\code\123_android`）
- 基线提交：`main @ 0081013`（`v1.7.2-test.8`）
- 工作分支：`audit/deep-review-fixes`（`main` 未做任何修改）
- 审计方式：7 名子 Agent 并行只读审阅 + 跨层链路反证 + 分级 TDD 修复 + 全量门禁验收

---

## 一、执行摘要

### 1. 基线 vs 修复后

| 指标 | 基线（main @ 0081013） | 修复后（audit/deep-review-fixes） | 变化 |
| --- | --- | --- | --- |
| Debug 单元测试类数 | 74 | 80 | +6 |
| Debug 单元测试用例数 | 400 | 422 | +22 |
| 失败/错误/跳过 | 0 / 0 / 0 | 0 / 0 / 0 | 全绿 |
| `compileDebugAndroidTestKotlin` | 通过 | 通过 | — |
| `compileReleaseKotlin` | 通过 | 通过 | — |
| `lintDebug` | 0 Error / 102 Warning | 0 Error / 96 Warning | Warning -6 |
| 红线文件（`app/schemas/` 等）改动 | — | 无 | 通过 |

全量门禁命令（串行、`--max-workers=2`）：

```bash
./gradlew :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug --console=plain --max-workers=2
```

结果：`BUILD SUCCESSFUL`（约 2m30s，无新增 Lint Error）。

> 说明：Lint 的 `MissingOnRenderProcessGone` 从 12 条降至 6 条，剩余 6 条仍指向已实现 `onRenderProcessGone` 的匿名 `WebViewClient`（含销毁用的安全空客户端），属 Lint 检测器对 Kotlin 匿名对象回调的误报，已人工核对回调存在且返回 `true`。

### 2. 分级结果统计

- **自动修复（绿名单）**：19 项，全部独立 Commit、独立回归测试或编译/Lint 验证通过。
- **手动决策（红名单）**：P0 0 项、P1 8 项、P2 12 项、P3 若干（合并列出），仅输出方案，未自动修改。
- **回滚降级**：本轮无业务修复因编译失败或既有测试变红而回滚（所有绿名单修复均在 1~2 轮内收敛）。仅对 `onRenderProcessGone` 参数可空性做过一次消除 Lint 误报的尝试，确认无效后已回滚，不涉及业务逻辑。

### 3. Top 5 系统性风险

1. **主线程同步磁盘/索引读写与写放大**：`MediaCache`/`MediaCacheIndex` 的同步落盘、`PlaybackCache` 首次同步加载、`SiteConfigStore` 构造期读文件、播放器 5s 周期进度写入触发整份索引 JSON 重写、详情页多处 `runBlocking`，是卡顿/ANR 与掉帧的最大来源。
2. **播放器与详情页生命周期/进度落盘竞态**：`VideoPlayer` 的 keep-alive detach 与切集、`DetailViewModel` 的 `persistScope` 与阻塞落盘并存、`WatchTimeAccumulator` 仅在 `onCleared` 刷盘，存在旧进度覆盖新进度、续播位置回退、切集丢进度等时序问题。
3. **WebView 抓流与页面解析的异步竞态**：`retryResolve` 与 `captureEpoch` 的旧页面回调归属、解析器对脏 DOM/非法 URL 的容错边界，容易在弱网/站点改版时表现为“重试无效/串集/解析失败”。
4. **启动期与缓存写入异常逃逸**：`appScope` 内未捕获异常（设置收集、旧数据迁移）、`PageCacheStore.put*` 抛出的 Room/磁盘异常从 `onSuccess` 逃逸、离线下载任务替换竞态，可能直接导致进程崩溃或数据回滚。
5. **40KB+ 巨型文件阻碍并发演进**：`MediaCache.kt`（87KB）、`DetailComponents.kt`（85KB）、`DetailScreen.kt`（82KB）、`ChannelScreen.kt`（77KB）、`CategoryRepository.kt`（77KB）、`VideoPlayer.kt`（66KB）、`DetailRepository.kt`（65KB）、`CrossSiteActressResolver.kt`（63KB）等集中了过多职责，回归半径大、合并冲突高。

---

## 二、绿名单：自动修复清单（19 项）

| # | Commit | 级别 | 位置（文件:行号） | 根因 | 新增复现测试 / 验证 |
| --- | --- | --- | --- | --- | --- |
| 1 | `0d57155` | P1 | `data/source/HostAllowlist.kt:83-130` | 动态媒体白名单仅用严格 IPv4 正则识别 IP，`127.1`、`2130706433`、`0x7f000001`、`0177.0.0.1` 等非规范 IPv4 被当作普通域名放行，系统解析后指向回环/私网，绕过白名单 | `HostAllowlistTest.dynamicMedia_blocksNonCanonicalIpv4LoopbackAndPrivateForms`：红→绿 |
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

---

## 三、红名单：手动决策清单（按 P0 → P1 → P2 → P3）

> 以下问题均涉及架构/状态机重写、跨模块业务取舍、需要真机/动态验证或改动高风险公共契约，未自动修改。

### P0

- 无。

### P1

#### R1. AppLock 在系统凭据被移除后无法逃逸
- **定位**：`ui/lock/AppLockGate.kt:98,382-404,577-598`
- **根因与触发**：`appLockEnabled` 持久化为 `true`，但用户随后在系统设置移除锁屏密码/生物识别，`canAuthenticateAppLock` 变为 false，`authenticateAppLock` 无法完成，`AppLockGate` 仍保持锁定遮罩，应用无法进入也无法关闭应用锁。
- **影响**：用户被永久锁在门外，只能清数据/重装。
- **修复方案**：在 `AppLockGate` 增加“凭据不可用”兜底态：检测到 `enabled && !canAuthenticateAppLock` 时展示说明并提供“重新验证设备凭据/关闭应用锁（需一次成功认证或引导到系统设置）”出口；同时在设置页开启应用锁时记录凭据可用性并在 `onResume` 复检。
- **回归验证**：补充纯逻辑单测（`resolveAppLockUnavailableAction` 状态矩阵）+ 真机/模拟器手工验证：开启应用锁→移除系统密码→冷启动/回前台。

#### R2. 切集命中缓存时旧集进度丢失/回退
- **定位**：`ui/screens/detail/DetailViewModel.kt:893-928`、`ui/components/player/VideoPlayer.kt:170,510-595`
- **根因与触发**：`switchEpisode` 命中缓存后直接替换 `_playback`，播放器 `remember(player/url)` 重建时旧实例在 `onDispose` 才上报进度，新集初始化与旧集 `onDispose` 顺序不确定，旧集进度可能被新集位置覆盖或丢失。
- **影响**：多集影片切集后“继续观看”位置错乱。
- **修复方案**：切集前先同步 `playerViewModel.reportCurrentProgress()` 并把旧集 `episodeIndex` 绑定到进度写入；播放器进度回调携带实例身份/选集代次，`DetailViewModel.savePlaybackProgress` 拒绝过期代次写入；将切集流程抽成可测状态机。
- **回归验证**：新增 `DetailEpisodeSwitchProgressTest`（缓存命中/未命中、快速连续切集、旧集 onDispose 晚到）；真机验证切集后退出再进入。

#### R3. `retryResolve` 未门控与旧页面抓流回写
- **定位**：`ui/screens/detail/DetailViewModel.kt:1201-1235`、`ui/screens/detail/DetailScreen.kt:1048-1060`
- **根因与触发**：重试期间旧抓流 WebView 尚未 dispose，旧页面仍可能回调 `onPlaybackCaptured`/`onResolveFailed`；`captureEpoch` 递增与 WebView 重建存在一帧窗口，旧结果可能被当成新地址落库。
- **影响**：重试后播放旧签名地址、失败态闪回或重复抓流。
- **修复方案**：`PlaybackResolver` 回调携带 `epoch`，ViewModel 侧只接受当前 `captureEpoch`；`retryResolve` 先递增代次并 dispose 旧 resolver，再刷新详情；`captureEpoch` 作为 WebView `key` 与回调校验双保险。
- **回归验证**：纯逻辑测试 epoch 过滤；模拟弱网/慢页面真机验证重试。

#### R4. 主线程同步磁盘/索引读写与 5s 全量索引写放大
- **定位**：`data/playback/MediaCacheIndex.kt:1198-1222`、`data/playback/MediaCache.kt`（多处 `getIndexStore`/同步读）、`data/repository/PlaybackCache.kt:64-100`、`data/source/SiteConfigStore.kt:243-284`、`ui/screens/detail/DetailViewModel.kt:447-470`、`ui/screens/detail/DetailScreen.kt:287`
- **根因与触发**：索引全量序列化 + 写临时文件发生在调用线程；进度周期写入触发全量 JSON；`PlaybackCache` 首次 `get` 同步读文件；`SiteConfigStore` 构造期 `hydrateFromCache` 在主线程读文件；详情页低内存/切版本 `runBlocking(Dispatchers.IO)`。
- **影响**：播放中卡顿、冷启动白屏、低内存时主线程阻塞甚至 ANR。
- **修复方案**：索引写改为单线程 IO 队列 + 增量/节流落盘；`PlaybackCache`/`SiteConfigStore` 提供异步预热与内存快照，构造期只读轻量标记；移除主线程 `runBlocking`，改用可等待的挂起落盘并在导航前 `withContext(IO)`；以 Macrobenchmark 基线验证。
- **回归验证**：`MediaCacheIndex` 写入线程断言测试 + 现有单测全绿 + `benchmark` 模块冷启动/滚动帧率对比。

#### R5. 离线下载任务替换竞态导致回滚新下载
- **定位**：`data/playback/OfflineDownloadManager.kt:360-372,412-472`
- **根因与触发**：`activeJobs.put(key, job)?.cancel()` 后旧任务 `finally` 仍执行 `jobBaselineKeys`/`rollbackManualKind` 清理，可能把新任务的基线键或已升格状态回滚。
- **影响**：重新下载同一集时新任务被旧任务回滚，下载完成但索引仍为普通缓存或被清理。
- **修复方案**：任务身份令牌（generation/jobId）贯穿 `finally`，仅当 `activeJobs[key] === currentJob` 才允许清理/回滚；取消旧任务后等待其终态再启动新任务。
- **回归验证**：用可控 `CoroutineDispatcher` 构造“取消旧任务后立即启动新任务”单测，断言新任务索引保持 `download`。

#### R6. 页面缓存写入异常逃逸导致进程崩溃
- **定位**：`data/repository/DetailRepository.kt:1119`、`data/repository/FeedRepository.kt:240-267`、`data/repository/CategoryRepository.kt:370-396,765-822,884-921`、`data/crosssite/CrossSiteCoverResolver.kt:325,639`
- **根因与触发**：`PageCacheStore.put*` 内部 `dao.upsert` 未捕获异常，仓库层在 `Result.onSuccess { pageCacheStore.putDetail(...) }` 中直接调用，磁盘满/SQLite 异常会从协程抛出并杀死进程（非 CancellationException）。
- **影响**：缓存写失败时应用闪退。
- **修复方案**：在 `PageCacheStore` 写入口统一 `runCatchingCancellable` 并记录诊断日志（保留 `CancellationException` 重抛），或在仓库层用 `runCatchingCancellable` 包裹缓存写入；统一收敛到 `PageCacheStore` 一处。
- **回归验证**：新增 Fake DAO 抛 `SQLiteException` 的单测，断言详情/列表加载仍成功且不抛异常。

#### R7. 启动期 `appScope` 未捕获异常
- **定位**：`VideoHubApp.kt:291-349`（设置/限额收集、迁移协程）、`LegacyDataMigrator`
- **根因与触发**：`appScope.launch` 内 `collect`/迁移/配置写缓存无 `try/catch`，单次异常沿 `SupervisorJob` 子协程冒泡为未捕获异常导致进程崩溃（`SiteConfigStore.markChecked` 已修，其余仍在）。
- **影响**：冷启动偶发崩溃。
- **修复方案**：为启动期每个长期协程加 `CoroutineExceptionHandler` 或 `runCatchingCancellable`，保留取消传播；迁移失败记录诊断并可重试。
- **回归验证**：注入抛异常的 settings/migrator 单测 + 启动冒烟。

#### R8. CI 门禁缺口
- **定位**：`.github/workflows/ci.yml`（仅 `lintDebug testDebugUnitTest assembleDebug`）
- **根因与触发**：PR 不编译 `androidTest`、不跑 `compileReleaseKotlin`/R8，测试代码或 release 专用代码破坏不会在合并前暴露。
- **影响**：主分支/发版分支可能在 release 或设备测试阶段才爆红。
- **修复方案**：CI 增加 `:app:compileDebugAndroidTestKotlin` 与 `:app:compileReleaseKotlin`（必要时 `assembleRelease`），缓存 Gradle；与 `release.yml` 对齐。
- **回归验证**：故意提交 androidTest 编译错误验证 CI 拦截；观察一次完整 PR 流水线。

### P2

#### R9. 单站 v1 等版本更新在冷启动丢失
- **定位**：`data/source/SiteConfigStore.kt:244-283`
- **根因与触发**：单站 v1 合并后 `bundle.version = max(当前 bundle, site.version)`，当 `site.version == bundled.version` 时缓存与内置同版本，`hydrateFromCache` 走 `==` 分支选 `bundledBundle`，远程单站更新被丢弃。
- **影响**：远程下发的站点域名/路径修正重启后失效。
- **修复方案**：在缓存中显式记录单站局部更新版本/内容指纹，或同版本时按站点比较 `site.version` 与内容选择更新者；补充防回滚语义测试。
- **回归验证**：新增 `SiteConfigStoreTest`：bundled v1 + 远程单站 v1 新 baseUrl → 重建 store 后仍为 CACHE。

#### R10. TPDB 多变体检索首轮非空即停
- **定位**：`data/tpdb/TpdbClient.kt:64`
- **根因与触发**：注释要求“主名命中足够多高置信候选才停止，少量结果时补充变体”，实现却是 `if (index == 0 && collected.isNotEmpty()) break`，首轮 1 条低置信结果也会终止后续变体查询。
- **影响**：创作者匹配召回不足。
- **修复方案**：明确阈值（如主名精确匹配数/总候选数 ≥ N 才提前结束，或仅当命中精确名称且数量 ≥ 3），并保留配额上限；属业务取舍需产品确认阈值。
- **回归验证**：MockWebServer 测试：首轮仅 1 条候选时仍请求第二变体；首轮足量时不请求。

#### R11. 多表写入缺少 `@Transaction`
- **定位**：`FavoriteRepository.restore/replaceVideoGroups`、`FollowedActressRepository`、`HistoryRepository.addRecord/updateProgress`、`SearchHistoryRepository`、`ActressOverrideRepository`
- **根因与触发**：多张表/多条记录分步写入，中途异常/进程被杀留下半写状态（如收藏恢复只恢复主表未恢复分组关系）。
- **影响**：数据不一致、撤销恢复不完整。
- **修复方案**：在 DAO 或 Repository 中通过 `RoomDatabase.withTransaction` 包裹多表写操作；保持挂起函数签名不变。
- **回归验证**：使用内存 Room + 故障注入验证事务回滚；现有 Repository 单测回归。

#### R12. 播放器保活返回 1.5s 内按旧历史位置重复 seek
- **定位**：`ui/components/player/VideoPlayer.kt`（保活返回 seek 逻辑）、`ui/screens/detail/DetailScreen.kt`（resume/startPosition 使用）
- **根因与触发**：从演员页/标签页返回详情时，播放器实例保活但 UI 重新读取历史位置并在 1.5s 窗口内 seek，覆盖当前实际播放位置。
- **影响**：返回后进度跳回旧位置。
- **修复方案**：保活接回时跳过首次历史 seek，改由播放器当前 `currentPosition` 驱动；引入“同实例已就绪”标记。
- **回归验证**：状态机单测 + 真机返回路径验证。

#### R13. 进度/历史写入并发乱序
- **定位**：`ui/screens/detail/DetailViewModel.kt:447-470`（`persistScope` 与 `runBlocking` 双路径）、`PlayerViewModel` 历史写回
- **根因与触发**：非阻塞写入进入单线程 `persistScope` 队列，阻塞写入另起 `Dispatchers.IO` 并发执行；阻塞写入先完成时，队列中旧位置随后覆盖新位置。
- **影响**：退出/切版本后历史位置偶发回退。
- **修复方案**：所有进度写入统一走同一串行队列，阻塞路径等待队列排空（或使用带版本号的写入丢弃过期任务）。
- **回归验证**：`DetailProgressPersistTest` 增加并发顺序用例（先非阻塞后阻塞/相反顺序）断言最终位置最大。

#### R14. 保活 detach 期间低内存回调被注销
- **定位**：`ui/components/player/VideoPlayer.kt:271,482,595`
- **根因与触发**：`DisposableEffect` 离开组合时注销 `ComponentCallbacks2`，保活期间收到 `onTrimMemory` 不会触发 `persistProgressNow`/释放。
- **影响**：后台内存压力下进度丢失或解码器未及时释放。
- **修复方案**：低内存监听上移到 `PlayerViewModel`/详情页常驻作用域（详情页已有挂载点），避免随播放器组合销毁。
- **回归验证**：单测验证 `PlayerViewModel.onTrimMemory` 行为；真机/模拟器 `am send-trim-memory`。

#### R15. 离线封面读取无上限与删除全部下载无确认
- **定位**：`data/playback/OfflineCoverStore.kt:443`、`ui/screens/storage/StorageDetailScreen.kt:214-245`
- **根因与触发**：`src.readBytes()` 无大小上限，损坏/超大文件可致 OOM；手动下载页“删除全部”无二次确认直接循环删除。
- **影响**：内存峰值风险；误触清空全部手动下载。
- **修复方案**：封面读取加最大字节限制（如 8MB）与尺寸校验；删除全部复用 `AppAlertDialog` 二次确认。
- **回归验证**：单测超大文件返回 null；UI 手工验证确认弹窗。

#### R16. 频道页 TPDB 搜索任务未取消/序列化
- **定位**：`ui/screens/channels/ChannelScreen.kt:540-620`
- **根因与触发**：多次点击匹配/搜索各自 `viewModelScope.launch`，旧请求晚到会覆盖新查询的 `tpdbSheetState`。
- **影响**：搜索框结果与关键词不一致、加载态闪烁。
- **修复方案**：保存 `searchJob`，新请求前 `cancel()` 并校验请求序号/关键词再写状态。
- **回归验证**：可控 dispatcher 单测验证旧响应被丢弃。

#### R17. Compose 稳定性与副作用细节
- **定位**：`data/repository/FollowedActressRepository.kt:164`（`isFollowed` 每次重组创建 Flow）、`ui/screens/home/HomeScreen.kt:753`（`@FrequentlyChangingValue` 在组合中读取）、`ui/screens/followed/FollowGroupPickerSheet.kt:79` 及调用方 Lazy item 内状态、`VideoPreviewDialog` 初始动画、`FollowedScreen.kt:433` `viewModel(key=activeSiteId)` 残留实例
- **根因与触发**：高频重组/滚动时重复创建 Flow 与读取高频变化值，导致额外重组与掉帧；Lazy item 内状态在回收后丢失。
- **影响**：列表滚动掉帧、弹层状态异常。
- **修复方案**：Flow 用 `remember(key)` 或直接暴露 `StateFlow<Set<...>>`；高频值改为 lambda/`derivedStateOf` 读取；弹层状态提升到 item 外或使用 `rememberSaveable`；`viewModel` key 改为单例共享。
- **回归验证**：Compose Lint 清零对应 warning + 滚动帧率对比 + UI 测试。

#### R18. 紧凑/展开外壳切换重建 NavController 丢返回栈
- **定位**：`ui/navigation/VideoHubNavigation.kt:110-177,238-374`
- **根因与触发**：宽度跨 840dp 断点时紧凑态单 NavHost 与展开态双 NavHost 分支重建，`rememberNavController` 重新创建，详情页与返回栈丢失。
- **影响**：折叠屏展开/分屏旋转时页面跳回首页。
- **修复方案**：将两套 NavController 提升到稳定层级并保存/恢复路由栈，或在断点切换时迁移当前路由；结合 `ExpandedBackStackOrder` 做状态映射。
- **回归验证**：窗口尺寸切换 instrumentation/手工验证 + 返回顺序单测。

#### R19. 备份导入/导出边界不一致与本地头像路径未限制
- **定位**：`data/repository/BackupRepository.kt`
- **根因与触发**：导出/导入字段校验不对称，导入的本地头像路径可能指向应用私有目录外。
- **影响**：备份恢复后路径越界/数据不一致。
- **修复方案**：统一导入导出 DTO 校验；本地文件路径必须解析后位于允许目录内（`canonicalPath.startsWith`）。
- **回归验证**：`BackupCodecTest` 增加越界路径与字段不一致用例。

#### R20. WebView 抓流与相关推荐其他边界
- **定位**：`ui/screens/detail/PlaybackResolver.kt`、`RelatedResolver.kt`（除已修的渲染进程崩溃）
- **根因与触发**：失败/超时回调与 dispose 竞态、相关推荐空 `sourcePageUrl` 导致 `relatedLoading` 永久 true（`DetailViewModel`/`DetailScreen`）。
- **影响**：骨架常驻、重复回调。
- **修复方案**：统一完成态幂等守卫与空白 URL 快速结束；补全状态机单测。
- **回归验证**：相关推荐空白 URL/超时单测。

### P3

- **R21**：`StorageDetailScreen.kt:214` 删除全部手动下载无二次确认（见 R15）；`MediaCache.kt:237-250` `pendingOfflineUnpinKeys` 并发 `remove`/读写竞态；`MainActivity.kt:320+` PiP 进入失败后控制器隐藏状态未恢复；`DetailViewModel.kt:493` 观看时长仅 `onCleared` 刷盘（进程被杀丢时长）；`PlayerViewModel` 运行期修改 `backBufferSize` 未下发；`CrossSiteActressResolver` 预算耗尽写入 12h 负缓存、123av slug 未剥离 `?/#`、头像负缓存上限非严格；`OfflineCoverStore` 过期负缓存清理；`ChannelScreen` 进度回调并发；`FollowedScreen` 残留 ViewModel；`HomeScreen`/`ChannelScreen` 其他可访问性/稳定性细节。
- **统一建议**：按“纯逻辑提取 → 单测覆盖 → 小步提交”处理，不与 P1 修复混在同一提交。

---

## 四、跨层架构风险与 40KB+ 大文件重构路线图

### 1. 跨层链路反证结论

| 链路 | 结论 | 备注 |
| --- | --- | --- |
| A：DetailScreen/ViewModel → PlaybackResolver → VideoPlayer → MediaCache | 已修 `onPlaybackReady` 缓存标记、切版本当前帧上报、WebView 渲染崩溃；仍存切集进度竞态与主线程索引写（R2/R4/R13） | 播放器与详情状态耦合在 80KB 级文件中 |
| B：DetailViewModel → DetailRepository → CrossSite*Resolver → Room | 已修版本探测瞬时失败负缓存、标准封面缓存回填、封面存活保护、URL 解析容错、配置回写异常；仍存 `PageCacheStore` 写异常逃逸与多表事务缺失（R6/R11） | 跨站解析器多为 60KB+，需拆分 |
| C：PlaybackResolver/RelatedResolver → WebViewSecurity → HostAllowlist → HttpClient | 已修非规范 IPv4 绕过、渲染进程崩溃、日志脱敏；`HostAllowlist` 其余重定向/编码边界经反证未发现可绕过路径 | 建议补充 fuzz/边界单测 |
| D：MainActivity → AppLockGate → VideoPlayer → WatchTimeAccumulator | 已修 PiP 关闭误判；仍存 AppLock 凭据移除锁死与观看时长落盘时机（R1/R21） | 主状态机改动需真机验证，保持红名单 |
| E：StorageScreen → CacheManager → MediaCache/OfflineDownloadManager/CoverCacheManager | 已修钉住缓存假删除、索引损坏守卫、落盘失败重试、下载封面保护；仍存下载任务替换竞态与删除全部无确认（R5/R15） | 存储语义最复杂，建议先补状态机单测 |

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
| 16 | `HomeScreen.kt` / `FollowedViewModel.kt` / `AppLockGate.kt` / `PlayerControlComponents.kt` / `FollowedScreen.kt` | 37-39KB | 含 R1/R17 等状态机问题 | 与对应红名单项一起重构，避免二次返工 |

**实施原则**：每一步只做“移动 + 可见性调整 + 保持公开 API/行为不变”，先提取纯逻辑并补单测，再拆 UI/副作用；每个提交独立通过 `:app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug`；不触碰 `app/schemas/` 与历史 Migration。

---

## 附注

- 审计开始前的本地未提交改动（`.gitignore` 修改、`docs/guru-analysis.md`、`docs/guru-fixtures/`）已保存在 `git stash@{0}`（`pre-audit WIP snapshot (gitignore + guru analysis)`），未纳入审计分支，也未丢失。
- 报告单独提交（`docs: add deep code audit report`），不计入 19 个业务修复提交。
