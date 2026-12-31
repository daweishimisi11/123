# 12 模块深度代码审查 · 主代理终审报告（FINAL_REVIEW_REPORT）

- 审查仓库：`C:/test_code/123_android`（分支 `release/v2.4.5-glass`）
- 审查日期：2026-12-31
- 规约基线：`.review-output/00-project-rules.md`（提炼自 `AGENTS.md`、`.agents/skills/haze-glass-guide/SKILL.md`、`.agents/skills/android-ci-release/SKILL.md`、`app/compose_compiler_config.conf`，53 行）
- 审查模式与纪律：
  - 全程只读源码，未修改、格式化或删除任何源码/配置/测试文件；审查过程中未执行 `./gradlew` 编译或真机测试，未执行任何 git 写操作（仅在用户明确要求全部完成后统一提交审查报告并推送）。
  - 全部 12 个模块报告（`01-*.md` 至 `12-*.md`）均由内置 `general-purpose` 子代理亲自分析并写入落盘，**无任何主代理代写冒充的子代理报告**。前序大批次并发曾因模型排队/大上下文推理触发网关约 60s 代理超时（`502 socket hang up / ECONNRESET`）多次失败；最终采用**严格 2 并发小批次 + 小上下文预算 + 第 3 轮先 Write 落盘**的调度策略，使 12/12 子代理全部真实完成（模块 03 由恢复小上下文实例完成，其余为精简上下文实例一次成功）。
  - 阶段四由主代理亲自回读源码、核对调用方与外层锁/代次保护、执行 `javap` 反编译 Media3 字节码验证第三方行为，并对测试类名做文件级存在性核实。

---

## 一、12 模块复核统计表

> 最终复核结果：**P0 = 0，P1 = 5（全部进入 `FIX_QUEUE.json`），P2 = 12，合计 17 条确认问题**（另有跨模块链路观察 2 项单列于【跨模块系统性隐患】，不重复计入本表）。`FIX_QUEUE.json` 仅含复核通过的 P0/P1，字段齐全、顺序即优先级。

| 模块 | 报告文件 | 子代理真实落盘 | 子代理原报 (P0/P1/P2) | 复核后 (P0/P1/P2) | 主代理终审处理 |
| --- | --- | --- | --- | --- | --- |
| 01 媒体缓存 | `01-media-cache.md` | 是 | 0 / 1 / 1 | **0 / 1 / 1** | M01-01（P1）源码核实通过；M01-02（P2）核实保留，与 M02-01 同根因 |
| 02 离线下载 | `02-offline-download.md` | 是 | 0 / 1 / 2 | **0 / 1 / 2** | M02-01（P1）核实通过；M02-02、M02-03（P2）核实保留 |
| 03 播放器内核 | `03-player-core.md` | 是 | 0 / 0 / 4 | **0 / 0 / 3** | **剔除原 M03-02（误报，javap 字节码证伪）**；修正 M03-04 根因到 `VideoPlayer.kt:182`；另补查手势文件未见硬伤 |
| 04 详情/PiP/WebView | `04-detail-pip-webview.md` | 是 | 0 / 0 / 1 | **0 / 0 / 1** | M04-01（P2）核实保留；WebView SSL/白名单/销毁与 epoch 防误报核实无误 |
| 05 跨站与 TPDB | `05-crosssite-tpdb.md` | 是 | 0 / 1 / 1 | **0 / 0 / 2** | **M05-01 由 P1 降级为 P2**（吞 CE 属实，但 DAO/回调链路被 `?: return@async` 截断，原后果夸大），不入 `FIX_QUEUE` |
| 06 源站与网络 | `06-source-net.md` | 是 | 0 / 0 / 1 | **0 / 0 / 1** | M06-01（P2）核实保留（与主代理独立读码发现一致）；取消传播/流关闭防护核实无误 |
| 07 数据库/备份/偏好 | `07-db-backup-prefs.md` | 是 | 0 / 2 / 0 | **0 / 2 / 0** | M07-01、M07-02 均逐行核实通过（确认主线程非 suspend 调用、20MB 校验在 `readText` 之后） |
| 08 仓库层 | `08-repositories.md` | 是 | 0 / 0 / 0 | **0 / 0 / 0** | 子代理核实 PageCache 键隔离/取消传播、合并事务与仓库取消保护，无误报 |
| 09 锁/导航/玻璃组件 | `09-lock-nav-glass.md` | 是 | 0 / 0 / 0 | **0 / 0 / 0** | 核实 `FLAG_SECURE` 闭环与 `SiteSwipeGesture` 指针释放，无误报；主代理另在跨模块节补充 `AppLockGate`+路由联动观察 |
| 10 详情/下载/存储 UI | `10-detail-downloads-storage-ui.md` | 是 | 0 / 0 / 0 | **0 / 0 / 0** | 核实弹窗封装、方向恢复、稳定 key、手动下载隔离清理，无误报 |
| 11 其余界面/诊断 | `11-other-screens.md` | 是 | 0 / 1 / 0 | **0 / 1 / 0** | M11-01（P1）核实通过，并补出更精确触发条件：刷新**失败分支** `:852-855` 漏清 `loadingMore` |
| 12 构建/安全/测试 | `12-build-security-tests.md` | 是 | 0 / 0 / 2 | **0 / 0 / 2** | 2 条 P2 边界保留；测试盲区 6 项采纳并补 1 项（M11-01）；测试文件总数修正为 **145 单测 + 34 仪器 = 179**（原“约 99”为 Glob 分页截断） |
| **合计** | 12 份齐备 | **12/12** | **0 / 6 / 12（18 条）** | **0 / 5 / 12（17 条）** | 完全剔除 1 条、降级 1 条、修正根因/触发细节 2 条 |

---

## 二、Top 10 最致命问题

> 本次复核 P0=0、P1=5。Top 10 按危害与触发概率排序，前 5 名即全部复核通过的 P1（也就是 `FIX_QUEUE.json` 的全部条目），第 6–10 名为影响最高的 5 条 P2（其中 6、7、8、9 与系统性根因高度相关）。

| 排名 | ID | 级别 | 模块 | 位置 | 问题标题与核心危害 | 处置 |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | M02-01 | P1 | 02 离线下载 | `Mp4DownloadStore.kt:90-96, 51-56` | 索引“先删再改名 + 原地覆写回退”，且不读 `.tmp`，重启后丢全部 MP4 下载记录并留孤儿 `.mp4` | 入队 `FIX_QUEUE` |
| 2 | M11-01 | P1 | 11 关注页 | `FollowedViewModel.kt:448,785,852-855` | 分页被刷新取消且刷新失败时 `loadingMore` 永久卡 `true`，手动与触底加载双双失效 | 入队 `FIX_QUEUE` |
| 3 | M01-01 | P1 | 01 媒体缓存 | `Mp4RangeCacheStore.kt:61,73,92-93` | Range 索引损坏/空白时传非 null 空集合对账，直接删光全部 `.blk` 分片目录 | 入队 `FIX_QUEUE` |
| 4 | M07-01 | P1 | 07 备份导入 | `SettingsCategoryScreen.kt:167-171` | SAF 导入先无上限 `readText()`，后做 20MB 校验，超大文件直接撑爆内存 OOM | 入队 `FIX_QUEUE` |
| 5 | M07-02 | P1 | 07 备份预览 | `SettingsCategoryScreen.kt:172`、`BackupBundle.kt:192-198` | 主线程同步 `toByteArray()` 大拷贝 + 两次全量 JSON 解析最高 20MB，导致严重卡顿/ANR | 入队 `FIX_QUEUE` |
| 6 | M04-01 | P2 | 04 详情 VM | `DetailViewModel.kt:663,720` | `onCleared` 主线程 `runBlocking` 无超时 join 串行 IO 队列，慢盘/积压时退出详情页卡死 ANR | 建议与 M11-01 同级优先处理（未入 P1 队列） |
| 7 | M03-03 | P2 | 03 播放器 | `RetryLoadErrorHandlingPolicy.kt:40-45` | `ParserException` 等确定性失败落入 `else -> true`，多退避约 7s 才走抓流兜底 | 小改动高收益 |
| 8 | M05-02 | P2 | 05 TPDB 补全 | `WesternTpdbAutoEnricher.kt:177-186,199-203` | `forceSerial` 全文件无任何复位 + `serialMutex` 锁内执行 5/10/20s 退避 `delay`，整批补全严重饥饿 | 小改动高收益 |
| 9 | M12-P2-01 | P2 | 12 CI 发版 | `.github/workflows/release.yml:42-43` | `inputs.version` 未经 `env` 隔离直接插进 bash 双引号且无白名单，含签名 Secrets 的 Job 存在命令拼接风险（触发需仓库写权限） | 改 `env` 传参 + 正则白名单 |
| 10 | M05-01 | P2（降级） | 05 TPDB 补全 | `WesternTpdbAutoEnricher.kt:207-208` | `catch(_:Throwable)` 吞 `CancellationException` 及 `Error`（OOM 等），违反结构化取消契约 | 补 rethrow CE 并收窄到 `Exception` |

---

## 三、跨模块系统性隐患

本节为主代理在 12 份子报告基础上做跨模块源码串联后的结论，重点覆盖任务指定的 3 条高危链路，并归纳 1 个跨存储共性根因。跨模块新观察（X-01、X-02）为 P2 级，不重复计入 17 条模块问题统计。

### 3.1 系统性根因：多套 JSON 索引共用“先删/原地覆写 + 失败静默回空”反模式

- **表现**：`Mp4DownloadStore.kt:90-96`（`offline-mp4` 手动离线下载索引）与 `Mp4RangeCacheStore.kt:129-137`（在线 MP4 Range `.blk` 缓存索引）使用了**完全同构**的非原子替换写法：尝试 `tmp.renameTo`，失败时 `indexFile.delete()` 再改名或 `indexFile.writeText(encoded)` 原地截断写入。而同项目的 `MediaCacheIndexStore`（HLS `exo-media` 主缓存索引）已做对了原子替换与 `indexLoadFailed` 保护（见 `01-media-cache.md` 已核实防护点），说明这是**局部模块未对齐已有正确范式**。
- **放大效应**：
  1. 两个存储在落盘前都没有保留可恢复的 `.tmp` 副本——`Mp4RangeCacheStore.loadAndReconcile` 在第 52/88 行**先把 `.tmp` 删掉**，导致本可用于恢复的完整临时文件被当垃圾清理。
  2. 加载端都没有区分“合法空索引”和“损坏索引”：MP4 Range 池把损坏解释为 `emptySet` 白名单，直接升级为**物理删除全部用户已缓存分片**（M01-01）；MP4 下载池把损坏解释为空列表并随后用内存新快照覆盖正式索引（M02-01）。
  3. `Mp4DownloadManager.persistEntries`（`Mp4DownloadManager.kt:1524-1527`）在业务锁内取快照、锁外调用 `store.saveAll(snapshot)`，无单调版本号约束，多协程并发落盘时旧快照可后于新快照覆盖（M02-02），进一步放大索引回退概率。
- **统一修复方向**：抽取共享的原子 JSON 落盘组件（同分区直接 `renameTo` 覆盖，禁止先删目标、禁止直接 `writeText` 正式文件，写后 `fd.sync()`），加载端统一实现“解析失败 -> 尝试 `.tmp` -> 仍失败则 `loadFailed=true`、禁止孤儿目录删除、禁止空列表覆写原文件”；`persistEntries` 增加与快照同锁生成的单调 `seq` 或放入同一串行执行器。

### 3.2 链路一：`DetailViewModel`(04) ↔ `VideoPlayer`(03) ↔ `MediaCache`(01) 的切源与释放竞态

**主路径核验结论：未发现已证实的 ExoPlayer/解码器泄漏或旧实例误释放新实例的竞态，现有防护链完整。**

- `VideoPlayer.kt:182` 以 `remember(videoId, url, headers)` 持有播放器；`PlayerViewModel.kt:374-390` 在切换源/换实例前先 `acquireCoordinatorSlot()` 抢占全局唯一槽位，再 `releasePlayerInternal(clearEvictedSnapshot = true, notifyCoordinator = false)` 释放本 VM 旧播放器（其中第 531/533 行配对调用 `MediaCache.onPlayerReleased` 与 `Mp4RangeCache.onPlayerReleased`），之后才在 `:456-483` 构建新实例并配对调用 `onPlayerCreated`。
- 同一视频同选集仅换签名 URL 时走 `:352-371` 原地 `setMediaItem(..., resumePos)` 复用，不增减 MediaCache 活跃引用计数；页面组合离开时 `VideoPlayer.kt:711-720` 仅 `persistProgressNow` + `markDetached`，真正释放交给 NavBackStackEntry `ON_DESTROY`（且检查 `!activity.isChangingConfigurations`，`:282-286`）或低内存释放；`VideoPlayer` 的 PiP 监听在 `DisposableEffect(player, episodeIndex, progressEpoch)`（`:707`）中用 `clearProgressReporter(reporter)` 做身份比对（`:715`），旧组合晚到的 `onDispose` 不会清掉新组合的进度上报回调。
- `MediaCache.clearMemoryStagingIfLocked`（`MediaCache.kt:708-715`）会检查 `videoId !in unlockedDiskVideos && !isVideoPinned(...)`，避免把已解锁写入闪存或手动钉住的内容当临时内存分片误清。

**跨模块残余风险（P2 级耦合，关联 M04-01）：**
1. **主线程无界阻塞与暂存释放时序耦合**：`DetailViewModel.onCleared`（`DetailViewModel.kt:720-721`）先同步执行 `persistProgressNow(blocking = true)`（内部主线程 `runBlocking { enqueuePersist { ... }.join() }`），然后才执行 `MediaCache.clearMemoryStagingIfLocked(...)`。如果 `persistScope`（`limitedParallelism(1)` 串行队列）因 Room 慢写或磁盘 IO 抖动积压，`onCleared` 不仅无上限阻塞主线程（ANR 风险），还会把内存暂存（`MemoryMediaStagingCache`，最多可达数十 MiB 堆内存）的回收推迟到 IO 队列清空之后，与返回保活播放器或新进入详情页的播放器叠加放大内存峰值。
2. **最小修复**：把 `clearMemoryStagingIfLocked` 作为尾任务放进 `persistScope` 串行队列（保证“先落盘再清暂存”的严格顺序，见 `DetailViewModel` 既有注释意图），`onCleared` 只入队立即返回或加 `withTimeoutOrNull(500ms)` 上限，消除主线程 `runBlocking` 与暂存释放的相互阻塞。

### 3.3 链路二：`AppLockGate`(09) ↔ `MainActivity` PiP(04) ↔ `DownloadForegroundService` 通知跳转(02) 的隐私锁绕过

**主路径核验结论：锁定态画面与声音保护链路闭合，未发现锁屏被绕过的 P0/P1 隐私泄露。**

- **窗口与 `FLAG_SECURE`**：`MainActivity.kt:453` 在 `settingsState.loaded` 后才挂载 `AppLockGate`，避免冷启动未加载设置时闪出业务画面；`AppLockGate.kt:468-472` 注册 `setAppLockSecureProvider { lockState.isLockedOrPendingRelock() }` 并在 `SideEffect` 调 `updateSecureScreenFlag()`（有 `AppLockSecureFlagTest` 覆盖）。未解锁时宿主窗口立即铺满不透明 `Box` 并在主 pass 吞掉全部触控（`:771-797`），上方再挂独立 `AppLockDialog`（`:798`）压过所有业务弹窗/Sheet。
- **PiP 场景**：`AppLockGate.kt:780-789` 专门处理 PiP 小窗：若处于 PiP 中锁定，不弹独立 Dialog 而是把 `AppLockOverlay` 直接渲染进宿主窗口视图树并拦截返回键，锁屏遮罩随小窗一起缩放展示。播放器侧 `VideoPlayer.kt:295-305` 在 `isAppLocked` 时立即 `playWhenReady = false`，`:460` 与 `:486` 的 `pipEligibilityProvider` 与参数同步同时检查 `!currentIsAppLocked` / `isLockedOrPendingRelock() != true`，关闭 PiP 后 `ON_STOP` 的 `pipDismissedOnStop` 清除 `wasPlayingOnPause` 防解锁偷播（`:271-276`）。
- **下载通知**：`DownloadForegroundService.kt:171-180` 通知 `PendingIntent` 使用 `FLAG_IMMUTABLE`（第三方无法篡改 Intent 内容），文案中性、`.setVisibility(VISIBILITY_PRIVATE)` 并提供不含操作按钮的 `publicVersion`（`:212-223`）；Service 在 Manifest 中 `exported="false"`，`startOrSync` 的 `ContextCompat.startForegroundService` 已用 `runCatching` 包住后台启动异常（`:246-251`），`onStartCommand` 总是先 `startForeground(..., FOREGROUND_SERVICE_TYPE_DATA_SYNC)` 再判空退出（`:77-83`），符合 Android 14+ 前台服务时限要求。

**发现的跨模块 P2 状态污染（X-01，新增跨模块观察，非 P1 泄露绕过）：**
- **位置**：`MainActivity.kt:398,488,491-495`；`ui/navigation/VideoHubNavigation.kt:119-125, 297-303`；`AppLockGate.kt:760`；`AndroidManifest.xml:32`。
- **问题链**：
  1. `MainActivity` 为 `exported="true"`，`consumeOpenDownloadsIntent` 对任何来源的显式 Intent 只要携带 `com.av123.video.extra.OPEN_DOWNLOADS=true` 就立即置 `pendingOpenDownloads = true`（且不检查应用锁状态）。
  2. `AppLockGate` 在锁定期间**仍然组合 `content()`**（`:760`），因此底层 `CompactShell` / `ExpandedShell` 的 `LaunchedEffect(openDownloadsRequest)` 照常运行：不检查 `LocalAppLockState`，立即 `navController.navigate(Routes.DOWNLOADS)` 并执行 `onConsumeOpenDownloads()` 把标记清成 `false`。
  3. 结果：锁定期间点击下载通知（或第三方应用恶意发送带该 extra 的显式 Intent 给 `MainActivity`），虽然不能穿透锁屏看到内容（`FLAG_SECURE` + 双层遮罩有效），但**锁定态下底层导航栈被改写、下载页在后台提前组合执行并消耗了路由请求**，用户后续正常解锁后会被直接带到下载页而不是锁前所在页。
- **最小修复**：在 `CompactShell` / `ExpandedShell` 读取 `LocalAppLockState.current?.let { it.isLockedOrPendingRelock() } ?: false`，把 `LaunchedEffect(openDownloadsRequest, isLocked)` 的导航与 `onConsumeOpenDownloads()` 延迟到 `!isLocked` 再执行（如产品预期就是解锁后直达下载页，这样改正好实现“解锁后再消费”；对非本应用通知来源的外部 extras 可在 `MainActivity` 通过 `intent` 校验进一步收紧）。

### 3.4 链路三：`BackupRepository`(07) ↔ `MediaCacheIndex`(01) / `OfflineCoverStore`(02) 的备份恢复一致性

**主路径核验结论：数据库与头像文件的原子边界保护到位，无半截毁库或 Zip Slip。**

- 备份格式为纯 JSON（`BackupBundle` / `BackupData`），不使用 ZIP 解压，**不存在 Zip Slip 路径穿越面**（子代理 07 核实）。
- 导入入口 `BackupRepository.importDecodedBackup` 在 `withContext(Dispatchers.IO + NonCancellable) { database.withTransaction { ... } }` 中执行（`BackupRepository.kt:627-631`），将本地头像文件写入与 Room 事务提交绑定成原子边界；配合 `roomCommitted` 标志确保事务一旦提交绝不回删新头像，事务回滚则清理刚解码的新文件。头像 URL 经 `sanitizeImportedHttpAvatarUrl` 校验 scheme。导入字段还有 `MAX_BACKUP_ITEMS = 50_000` 条目数上限。
- `MediaCacheIndexStore`（在线 HLS 缓存索引）与 `Mp4DownloadStore`（离线 MP4 索引）属于设备本地缓存/下载状态，不在用户备份恢复范围内（避免把不存在的缓存文件引用写进库），其独立性合理；`MediaCacheIndexStore` 已有 `indexLoadFailed` 与空列表防误删保护（`01-media-cache.md` 已核实）。

**跨模块残余边界（P2 观察 X-02，非数据损坏）：**
- **导入后旧页面/详情磁盘缓存 `page_cache` 未失效**：导入按勾选表做 `upsertAll` 合并（`BackupRepository.kt:636,661,668`），`Backup*.kt` 全文未引用或清理 `PageCacheStore` 对应的 Room `page_cache` 表。恢复后若立即离线打开某个在导入前已缓存过详情的条目，`DetailRepository.getVideo`（`DetailRepository.kt:162-189`）会先命中 `pageCacheStore.getDetail` 并直接返回旧 `CachedDetail` 快照（虽带 `staleFromDisk` 标记）。
- **已有缓解因素**：`DetailRepository.kt:170-171` 会调用 `applyLocalCachedActressAvatars` 和 `applyLocalCachedCover`（后者委托 `coverResolver.applyCachedCovers`，`:944-948`），把恢复后的最新本地演员头像与封面映射重新套用到旧缓存对象上，因此手动换封面/换头像最主要的不一致已被覆盖；剩余风险限于标题/选集摘要等非封面字段与 `related` 列表为旧快照，或后续静默刷新失败时长期展示。`OfflineCoverStore` 文件以 URL 哈希寻址，与 `cover_mapping` 绑定，恢复合并数据库不会指向已删除文件，故定 P2 边界而非 P1。
- **最小修复**：在备份事务提交成功后的统一收尾处调用 `workspace.pageCacheStore` 清空（`PageCacheStore.kt:153` 已有 `dao.clear()` 封装），强制下次进入详情/首页重新走干净数据，避免跨备份快照混读。

---

## 四、按模块分类的完整明细（P0 -> P1 -> P2）

### 模块 01：媒体缓存与存储（P0: 0 / P1: 1 / P2: 1）

#### P0
无。

#### P1

##### [M01-01] MP4 Range 索引损坏或缺失时启动对账误删全部已缓存 `.blk` 分片目录（复核通过，入 FIX_QUEUE）
- **级别**：P1（缓存数据批量丢失 / 大面积重下流量浪费）
- **位置**：`app/src/main/java/com/av123/video/data/playback/Mp4RangeCacheStore.kt:61, 73, 92-93`（关联 `:88` 先删 `.tmp`、`:129-137` 非原子写）
- **触发时序**：
  1. `persistIndexLocked` 落盘触发 `indexFile.delete()` 后 `renameTo` 失败，或进程在删索引/覆写索引中途被杀、磁盘写满，导致 `mp4-range-cache-index.json` 缺失、空白或 JSON 截断。
  2. 下次启动 `loadAndReconcile()` 先清掉 `.tmp` 文件（`:88`），解析失败走 `getOrDefault(Mp4RangeCacheIndexSnapshot())` 得到空快照，`reconciled` 为空列表。
  3. 第 73 行把非 null 的 `emptySet()` 传给 `cleanupTempFilesAndOrphansLocked`；第 92 行 `keepEntryIds != null && child.name !in keepEntryIds` 对所有条目目录成立，执行 `child.deleteRecursively()` 物理清空全部 `.blk` 缓存目录。
- **证据代码**（摘自源码原文 ≤8 行）：
  ```kotlin
  }.getOrDefault(Mp4RangeCacheIndexSnapshot()) // :61
  ...
  cleanupTempFilesAndOrphansLocked(keepEntryIds = reconciled.map { it.entryId }.toSet()) // :73
  ...
  if (keepEntryIds != null && child.name !in keepEntryIds) { // :92
      runCatching { child.deleteRecursively() } // :93
  ```
- **最小修复建议**：区分“索引读取/解析失败”与“成功解析出空索引”：解析失败或文件存在但 `raw.isBlank()` 时调用 `cleanupTempFilesAndOrphansLocked(keepEntryIds = null)`（只清理临时文件，不删目录）并跳过覆盖写盘；仅当索引成功解析时才传 `entryId` 集合。同步把持久化改为非破坏性原子替换（见 `M01-02`）。
- **现有测试覆盖**：`app/src/test/java/com/av123/video/data/playback/Mp4RangeCacheTest.kt` 存在，但未包含“索引 JSON 损坏/截断时保留磁盘已有 `.blk` 目录”的回归用例（对照项目正确的 `MediaCacheIndexTest`/`OrphanCacheKeyReconcileTest` 思路补齐）。
- **主代理复核结论**：亲自回读 `Mp4RangeCacheStore.kt:1-149` 全文核实，`keepEntryIds != null` 判断与空集对账链路 100% 成立，注释 `:81` 写“非空时删除”但代码写的是 `!= null`，保持 P1 进入队列。

#### P2

##### [M01-02] MP4 Range 索引持久化先删目标再重命名、失败原地覆写，非原子替换（复核保留）
- **级别**：P2（直接诱发 M01-01 的索引损坏根因）
- **位置**：`app/src/main/java/com/av123/video/data/playback/Mp4RangeCacheStore.kt:129-137`
- **触发时序**：
  1. 播放 MP4 过程节流触发 `persistIndexLocked()`，`tmpFile.renameTo(indexFile)` 在目标已存在时不成功。
  2. 代码执行 `indexFile.delete()` 后第二次 `renameTo`；若在两次操作之间进程被杀/断电，索引文件直接消失。
  3. 若第二次 `renameTo` 仍失败或目标本不存在且 rename 失败，退化为 `indexFile.writeText(encoded)` 原地截断覆写，写入中途异常/断电留下半截 JSON，下次启动直接触发 M01-01。
- **证据代码**（≤8 行）：
  ```kotlin
  if (indexFile.exists() && !tmpFile.renameTo(indexFile)) {
      indexFile.delete()
      if (!tmpFile.renameTo(indexFile)) {
          indexFile.writeText(encoded, Charsets.UTF_8)
          tmpFile.delete()
      }
  } else if (!indexFile.exists() && !tmpFile.renameTo(indexFile)) {
      indexFile.writeText(encoded, Charsets.UTF_8)
  ```
- **最小修复建议**：移除 `indexFile.delete()` 与 `indexFile.writeText(...)` 原地覆写降级（`FileOutputStream` 已 `fd.sync()` 的是 `.tmp`，直接同分区 `renameTo` 覆盖目标或 `Files.move(..., REPLACE_EXISTING, ATOMIC_MOVE)` 即可；失败则保留旧索引下次重试，不要置 `dirtyTouchCount = 0` 假装成功）。
- **现有测试覆盖**：`Mp4RangeCacheTest.kt` 覆盖常规读写与淘汰路径，未覆盖 rename 失败降级/中断半写场景。
- **主代理复核结论**：源码属实；另注意 `:139-140` 在 `runCatching` 内无论是否走了 fallback 失败都把 `dirtyTouchCount = 0`、`lastPersistMs = clock()`，失败也不重试节流，进一步加剧问题，修复时应仅在 rename 成功后清零 dirty 计数。将其修复并入 `FIX_QUEUE.json` 中 M01-01 的根因修复方案。

---

### 模块 02：离线下载与封面缓存（P0: 0 / P1: 1 / P2: 2）

#### P0
无。

#### P1

##### [M02-01] MP4 离线下载索引“先删后改名/非原子回退写”且丢弃 `.tmp`，崩溃窗口后丢全部离线记录（复核通过，入 FIX_QUEUE）
- **级别**：P1（索引数据损坏导致离线下载记录永久丢失 + 孤儿 `.mp4` 文件占用磁盘）
- **位置**：`app/src/main/java/com/av123/video/data/playback/Mp4DownloadStore.kt:90-96, 51-56`（初始化入口 `Mp4DownloadManager.kt:160-164`）
- **触发时序**：
  1. 任意下载进度（每 2s/2MB 一次，`Mp4DownloadManager.kt:1319-1325`）、暂停、完成或删除触发 `saveAllLocked`：`tmp.writeText` 成功后第 92 行先 `indexFile.delete()`；若进程在删除与 `renameTo` 之间被杀，或 `renameTo` 失败进入第 94 行 `indexFile.writeText` 中途断电/写满，正式索引缺失或只剩半截 JSON，完整数据留在 `.tmp`。
  2. 下次启动 `loadReconciled()` 只读 `indexFile`（第 51/53/56 行遇文件不存在、空串或反序列化失败一律返回 `emptyList()`），不回退读取 `.tmp`。
  3. `Mp4DownloadManager.init` 用 `emptyList()` 初始化 `entriesMap`；随后任意一次进度落盘用新内存列表覆盖索引，已下载完成的 `.mp4` 虽仍在磁盘，却从离线下载列表永久消失（`reconcileMp4EntriesOnStartup` 只遍历 `entries` 内条目，无法找回无 entry 的孤儿文件）。
- **证据代码**（≤8 行）：
  ```kotlin
  val tmp = File(baseDir, "$MP4_DOWNLOAD_INDEX_FILE_NAME.tmp")
  tmp.writeText(encoded, Charsets.UTF_8)
  if (indexFile.exists()) indexFile.delete() // :92 先删旧索引制造空窗
  if (!tmp.renameTo(indexFile)) {
      indexFile.writeText(encoded, Charsets.UTF_8) // :94 原地截断回退
      tmp.delete()
  }
  // loadReconciled :51-56：缺失/空白/解析失败均返回 emptyList()
  if (!indexFile.isFile) return emptyList()
  ```
- **最小修复建议**：去掉预先 `indexFile.delete()`（Linux/Android 同分区 `renameTo` 可原子覆盖目标；或 `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`）。回退分支也不写正式文件，保留旧索引下次重试。`loadReconciled` 在主索引缺失或解析失败时回退读取并解析 `.tmp`，成功则恢复并写回正式索引；若正式文件存在但解析失败且 `.tmp` 也不可用，记录错误并保留原文件，禁止随后用空快照覆盖。同时为用户找回磁盘现存 `.mp4` 提供孤儿扫描兜底。
- **现有测试覆盖**：`app/src/test/java/com/av123/video/data/playback/Mp4DownloadTest.kt` 存在（覆盖 Range 续传、200 降级、多线程 SHA-256、403 熔断等），但未检索到针对 `saveAll` 原子性、`indexFile` 截断恢复或 `.tmp` 恢复的用例。
- **主代理复核结论**：亲自回读 `Mp4DownloadStore.kt`（全文 198 行）与 `Mp4DownloadManager.kt` 落盘调用链，确认 `.tmp` 不参与加载且删除先于改名，P1 成立。

#### P2

##### [M02-02] `persistEntries` 锁内快照、锁外写盘，并发旧快照可乱序覆盖新索引（复核保留）
- **级别**：P2（并发竞态导致索引回退）
- **位置**：`app/src/main/java/com/av123/video/data/playback/Mp4DownloadManager.kt:1524-1527`（`Mp4DownloadStore.kt:79-81` 的 `synchronized` 只保护单次 `saveAll`）
- **触发时序**：
  1. 协程 A（如下载完成回调）在 `synchronized(lock)` 内取得快照 S1 后释放 `lock`，尚未进入 `store.saveAll(S1)`。
  2. 协程 B（如删除或暂停回调）随后取得更新的快照 S2 并先执行 `store.saveAll(S2)` 完成写盘。
  3. 协程 A 恢复执行，晚一步进入 `store.saveAll(S1)`，用旧快照覆盖新索引（`store.lock` 仅按进入顺序串行化写盘，不校验快照新旧）。
- **证据代码**（≤8 行）：
  ```kotlin
  private fun persistEntries() {
      val snapshot = synchronized(lock) { entriesMap.values.toList() }
      store.saveAll(snapshot) // 无单调版本校验，旧快照可后于新快照写入
  }
  ```
- **最小修复建议**：与 `snapshot` 在同一把 `lock` 内分配单调递增 `persistSeq`，manager/store 侧记录 `lastPersistedSeq` 仅接受 `seq > lastPersistedSeq` 的写盘；或将快照获取与 `store.saveAll` 统一放入单线程 `limitedParallelism(1)` 的串行落盘执行器（注意避免锁内长时间阻塞 IO 时同步重入死锁）。
- **现有测试覆盖**：有 `OfflineDownloadReplacementRaceTest.kt` 测任务替换，未覆盖 `persistEntries` 并发快照乱序落盘。

##### [M02-03] 未知总长度（`knownTotalBytes<=0`）时跳过完整性校验直接判 Completed（复核保留 P2）
- **级别**：P2（边界隐患：截断文件被标记已完成）
- **位置**：`app/src/main/java/com/av123/video/data/playback/Mp4DownloadManager.kt:1332-1344`（配合 `Mp4DownloadStore.kt:119-129` `commitPartFile` 只查 `part.length() > 0L`）
- **触发时序**：
  1. 下载 MP4 时响应未提供有效 `Content-Length` 且非 `206` 带总长的 `Content-Range`（或 `Content-Range.total == -1`），`knownTotalBytes` 保持 `-1L`。
  2. 连接以非抛异常 EOF 结束（如无 `Content-Length` 的 HTTP/1.0 `Connection: close` 提前断开、或中间代理截断后发出合法终止块），循环正常 `break` 退出。
  3. 第 1332 行只在 `knownTotalBytes > 0L` 时校验 `writtenBytes`，未知长度直接跳过；第 1344 行返回 `Completed`，`commitPartFile` 仅检查长度 `> 0` 即转正，播放时尾部缺失（如 MP4 moov 位于文件末尾时无法起播或中途截断）。
- **证据代码**（≤8 行）：
  ```kotlin
  if (knownTotalBytes > 0L && writtenBytes < knownTotalBytes) {
      return@use AttemptResult.Failed(
          message = "下载中断，文件未完整（${writtenBytes}/${knownTotalBytes} B）",
          url = finalUrl
      )
  }
  updateEntry(handle) { cur ->
      cur.copy(downloadedBytes = writtenBytes, totalBytes = if (knownTotalBytes > 0L) knownTotalBytes else writtenBytes)
  }
  AttemptResult.Completed
  ```
- **最小修复建议**：当 `knownTotalBytes <= 0L` 时不要在提交前直接认定完整，至少对产物做轻量 MP4 box 遍历（确认 `ftyp` 与完整 `moov` 尾部可达、box size 不超出文件边界），不通过则按 `Failed` 保留 `.part` 供续传重试；同时补充 `writtenBytes != knownTotalBytes`（含大于预期的异常情形）判断。
- **现有测试覆盖**：`Mp4DownloadTest.kt` 有正常完整下载、Range 206 续传、`Content-Range` 解析测试，未见 `Content-Length` 缺失/未知总长提前 EOF 用例。
- **主代理复核结论**：代码逻辑属实；考虑到 OkHttp 对标准 `Content-Length`/chunked 截断通常会抛 `ProtocolException` 被上层捕获转重试，真正漏过的主要是无长度流式提前 EOF 或错误总长头，属于边界隐患，故维持子代理自评的 P2 而不上调。

---

### 模块 03：播放器内核（P0: 0 / P1: 0 / P2: 3）

详见修订后的 `03-player-core.md`（含全部代码块、修订记录与 `PlayerGestures.kt` 通读结论），此处完整汇总：

#### P0 / P1
无（已核实 `releasePlayer(instance)` 身份校验、`ActivePlayerCoordinator` 槽位、重试上限、音频焦点 `handleAudioFocus=true` 与 `setHandleAudioBecomingNoisy(true)`、`LocalAppLockState` 联动有效）。

#### P2

1. **[M03-01] `BufferLoadingEvaluator` 初态滞回在 `[min,max)` 区间不继续预缓冲（P2）**
   - **位置**：`app/src/main/java/com/av123/video/ui/components/player/NetworkAwareLoadControl.kt:75-77, 99-106`
   - **触发时序**：① `onPrepared` 调 `reset` 把 `loadingStates[playerId] = false`；② seek 到已部分缓存位置或缓存命中后，首次评估时 `effectiveMinUs <= bufferedDurationUs < maxUs`；③ `else -> previous && delegateAllowsContinue` 返回 `false` 并写回 `false`，缓冲停止上升直到掉到 min 以下才重启加载。
   - **证据代码**：
     ```kotlin
     val previous = loadingStates[playerKey] ?: false
     val next = when {
         bufferedDurationUs < effectiveMinUs -> delegateAllowsContinue
         bufferedDurationUs >= maxUs -> false
         else -> previous && delegateAllowsContinue
     }
     ```
   - **最小修复**：`reset` 改为移除 key，未初始化时 `previous` 视为 `delegateAllowsContinue`（即 `loadingStates[playerKey] ?: delegateAllowsContinue`）。
   - **现有测试**：`NetworkAwareLoadControlTest.kt`（第 106 行起用例从低于 min 起步，未覆盖 reset 后直接落入中间区间）。
   - **复核**：属实，P2 边界。

2. **[M03-03] `RetryLoadErrorHandlingPolicy` 对 `ParserException` 等确定性 IOException 重试 3 次（P2）**
   - **位置**：`app/src/main/java/com/av123/video/ui/components/player/RetryLoadErrorHandlingPolicy.kt:25-29, 40-45`
   - **触发时序**：① 服务器返回 200 但内容损坏或格式不符，ExoPlayer 抛出继承自 `IOException` 的 `ParserException`；② `isRetryable` 落入 `else -> true`，`errorCount=1..3` 返回 1s/2s/4s 退避；③ 重试 3 次仍失败，累计多耗约 7s 才向用户报错/触发上层抓流兜底。
   - **证据代码**：
     ```kotlin
     private fun isRetryable(exception: IOException): Boolean = when (exception) {
         is HttpDataSource.InvalidResponseCodeException ->
             exception.responseCode == 429 || exception.responseCode in 500..599
         else -> true
     }
     ```
   - **最小修复**：在 `when` 首支增加 `is ParserException -> false`（并排除确定的本地文件不存在等不可恢复异常），网络超时/断连/429/5xx 保持重试。
   - **现有测试**：已核实无 `RetryLoadErrorHandlingPolicyTest.kt`，未覆盖该分支。
   - **复核**：属实，P2 保留（有 `maxRetries=3` 上限，不构成无限重试）。

3. **[M03-04] 修改 `backBufferSize` 设置后在存活播放器上不生效（P2，主代理修正根因）**
   - **位置**：`app/src/main/java/com/av123/video/ui/components/player/VideoPlayer.kt:182, 199-201`；`PlayerViewModel.kt:311-314, 334-337, 440`
   - **触发时序**：① 用户在设置页修改回退缓冲档位后返回正在播放的详情页；② `uiConfig.backBufferSize` 变化但 `VideoPlayer` 的 `remember(videoId, url, headers)` 不重算，且 `LaunchedEffect(uiConfig.wifiBufferSize, uiConfig.cellularBufferSize)` 不包含 `backBufferSize`；③ 即便同 key 再调 `initialize`，`PlayerViewModel` 第 334 行也直接返回旧实例，`NetworkAwareLoadControl` 的 backBuffer 固化于构造参数不可更新，必须换源重建才生效。
   - **证据代码**：
     ```kotlin
     val player = remember(videoId, url, headers) {
         playerViewModel.initialize(
             context = context.applicationContext,
             url = url, headers = headers,
             wifiBufferSize = uiConfig.wifiBufferSize,
             cellularBufferSize = uiConfig.cellularBufferSize,
             backBufferSize = uiConfig.backBufferSize,
     ```
   - **最小修复**：在 `NetworkAwareLoadControl` 支持动态 `backBufferSizeProvider`（重写 `getBackBufferDurationUs` / `retainBackBufferFromKeyframe` 走 provider），`PlayerViewModel` 提供 `updateBackBufferConfig` 并在 `VideoPlayer` 增加 `LaunchedEffect(uiConfig.backBufferSize)` 调用。
   - **现有测试**：`NetworkAwareLoadControlTest.kt` 第 225 行起仅测构造期配置，未测运行期动态更新。

---

### 模块 04：详情 ViewModel / PiP / WebView / 启动生命周期（P0: 0 / P1: 0 / P2: 1）

#### P0 / P1
无。已核实防护（子代理 04 报告 + 主代理复核）：
- `PlaybackResolver.kt:437` 主框架导航经 `allowlist.isAllowedNavigation`，`:480` `onReceivedSslError` 调 `handler.cancel()`；WebView `hardenForHeadlessWebView()` 关闭 file/content 访问与自动开窗；`WebViewCompat.addWebMessageListener` 限定 `allowedOrigins`；`dispose()`（`:589`）`disposed.compareAndSet` 幂等、`stopLoading`/`onPause` 后 `destroy()` 且未挂载父容器，无 WebView 泄漏。
- 详情抓流有 `epoch` 代次保护（`DetailCaptureEpochTest`、`DetailVersionSwitchTest` 覆盖），切版本旧结果不会回写新源。

#### P2

##### [M04-01] `onCleared` 主线程 `runBlocking` 无超时 join 串行 IO 落库队列（复核保留 P2）
- **位置**：`app/src/main/java/com/av123/video/ui/screens/detail/DetailViewModel.kt:663`（`persistProgressNow` 内 `runBlocking`）、`:720`（`onCleared` 调用）
- **触发时序**：① 播放期间周期性/切集进度任务在串行 `persistScope`（单并行度 IO 队列）中因 Room 写库慢或磁盘抖动排队积压；② 用户退出详情页，`ViewModelStore.clear()` 在主线程触发 `onCleared()` -> `persistProgressNow(blocking = true)`；③ 主线程进入 `runBlocking { enqueuePersist { ... }.join() }` 无超时等待前面全部任务与本次写库完成，慢盘下造成主线程长阻塞甚至 ANR，并延后紧随其后的 `clearMemoryStagingIfLocked`。
- **证据代码**（≤8 行）：
  ```kotlin
  if (blocking) {
      runCatching {
          runBlocking {
              enqueuePersist { persistProgressSuspend(progress) }.join()
          }
      }
  }
  // onCleared():
  persistProgressNow(blocking = true)
  context?.let { MediaCache.clearMemoryStagingIfLocked(it, storageVideoKey) }
  ```
- **最小修复建议**：保留串行顺序语义，在 `onCleared` 中直接把 `{ persistProgressSuspend(progress); MediaCache.clearMemoryStagingIfLocked(...) }` 入队到 `persistScope` 后立即返回（或导航返回前用生命周期作用域挂起版 + `withTimeoutOrNull(500ms)` 完成收尾），禁止主线程无界 `runBlocking`。
- **现有测试覆盖**：`DetailProgressPersistTest.kt`、`DetailProgressPersistAsyncTest.kt`、`DetailProgressWriteOrderingTest.kt` 均真实存在并覆盖落盘正确性/顺序，未覆盖主线程 `onCleared` 阻塞耗时上限。

---

### 模块 05：跨站与 TPDB（P0: 0 / P1: 0 / P2: 2）

> 子代理原报 P1=1，主代理核验后 `M05-01` 降级为 P2（详见第【已剔除误报摘要】与修订后的 `05-crosssite-tpdb.md`）。

#### P2

1. **[M05-01] `WesternTpdbAutoEnricher` `catch(Throwable)` 吞 `CancellationException` 与 `Error`（P2，由 P1 降级）**
   - **位置**：`app/src/main/java/com/av123/video/data/tpdb/WesternTpdbAutoEnricher.kt:196-209`
   - **触发时序**：① 批量补全的 `async` 子协程在 `searcher` 挂起；② 取消抛出 `CancellationException`（或内部超时抛 `TimeoutCancellationException`）被第 207 行捕获并返回 `null`；③ 返回 `null` 后第 113 行 `?: return@async` 立即结束该子协程，后续 DAO/回调不再执行，外层已取消 Job 的 `awaitAll()` 也会抛取消——但取消语义被局部吞掉，且 `OutOfMemoryError` 等 `Error` 同样被静默返回 `null`。
   - **证据代码**：
     ```kotlin
     } catch (_: TpdbApiException.Unauthorized) {
         return null
     } catch (_: Throwable) {
         return null
     }
     ```
   - **最小修复**：补 `catch (ce: CancellationException) { throw ce }`，并将 `catch (_: Throwable)` 收窄为 `catch (_: Exception)`。
   - **现有测试**：`WesternTpdbAutoEnricherTest.kt`（已核实存在，5 个用例）无取消传播用例。
   - **复核**：代码缺陷属实但 P1 后果夸大，降级 P2，不入 `FIX_QUEUE`。

2. **[M05-02] `forceSerial` 永久锁存且 `serialMutex` 锁内长退避 `delay`（P2，复核保留）**
   - **位置**：`app/src/main/java/com/av123/video/data/tpdb/WesternTpdbAutoEnricher.kt:177-186, 199-203, 212-214`
   - **触发时序**：① 任一请求 429 或低配额触发 `forceSerial.set(true)`（主代理 Grep 全文件确认无任何 `set(false)`）；② 后续所有补全请求进入 `serialMutex.withLock { runBlock() }`；③ `runBlock` 内的 `executeWithBackoff` 再次遇到 429 时在持有 `serialMutex` 锁的情况下执行 `delayFn(5s/10s/20s)`，其余所有补全协程被长时间阻塞在锁外。
   - **证据代码**：
     ```kotlin
     return if (forceSerial.get()) {
         serialMutex.withLock { runBlock() }
     } else {
         parallelSemaphore.withPermit {
             if (forceSerial.get()) serialMutex.withLock { runBlock() } else runBlock()
         }
     }
     ```
   - **最小修复**：`serialMutex` 仅包住单次 `searcher` 网络调用，退避 `delay` 移到锁外；`forceSerial` 改为单次批量调用内的局部降级标记（或在配额恢复/批次结束时复位）。
   - **现有测试**：`WesternTpdbAutoEnricherTest.kt` 有降级到串行的用例，未验证配额恢复或锁外退避耗时。

---

### 模块 06：源站解析与网络（P0: 0 / P1: 0 / P2: 1）

#### P2

##### [M06-01] `Retry-After` 超大秒数乘 1000 溢出为负数导致退避失效立即重试（复核保留 P2）
- **位置**：`app/src/main/java/com/av123/video/data/net/HttpClient.kt:377-381`（调用点 `:269-271`）
- **触发时序**：① 站点或代理返回 429/5xx，响应头 `Retry-After` 为超大整数秒（如 `9223372036854776`，未超 Long 上限且 `>=0`）；② `retryAfterDelayMs` 计算 `it * 1000L` 发生 Long 溢出变成负数，`coerceAtMost(MAX_RETRY_AFTER_MS)` 只封顶上限不拦负数；③ `execute` 调 `delay(负数)` 立即返回（`<=0` 不挂起），连续无退避快速打满 3 次请求后失败。
- **证据代码**（≤8 行）：
  ```kotlin
  internal fun retryAfterDelayMs(header: String?): Long? =
      header?.trim()
          ?.toLongOrNull()
          ?.takeIf { it >= 0 }
          ?.let { (it * 1000L).coerceAtMost(MAX_RETRY_AFTER_MS) }
  ```
- **最小修复建议**：先按秒封顶再乘：`?.let { (it.coerceAtMost(MAX_RETRY_AFTER_MS / 1000L)) * 1000L }`，或 `(it.coerceAtMost(MAX_RETRY_AFTER_MS)) * 1000` 前用 `minOf(it, MAX_RETRY_AFTER_MS / 1000L)`。
- **现有测试覆盖**：`app/src/test/java/com/av123/video/data/net/HttpClientTest.kt` 已核实存在，未确认含超大 `Retry-After` 溢出用例（子代理 06 建议补测）。
- **主代理复核结论**：主代理在独立预查时已独立发现同一行溢出点，与子代理报告一致；因最多重试 3 次（`MAX_ATTEMPTS=3`）不会死循环，维持 P2。

---

### 模块 07：数据库 / 迁移 / 备份恢复 / 偏好（P0: 0 / P1: 2 / P2: 0）

#### P1

##### [M07-01] 备份导入在 20MB 校验前无上限 `readText()` 导致 OOM（复核通过，入 FIX_QUEUE）
- **位置**：`app/src/main/java/com/av123/video/ui/screens/settings/SettingsCategoryScreen.kt:167-172`；校验点 `app/src/main/java/com/av123/video/data/repository/BackupBundle.kt:189-191`
- **触发时序**：① 用户在设置备份页通过 SAF 选择一个数百 MB 的文本或伪 JSON 文件；② `bufferedReader().readText()` 在 IO 线程把全部内容读入单个 `String`（UTF-16 堆占用翻倍），此时未做任何字节/字符上限检查；③ 进入 `previewBackupJson` 后才由 `raw.length > MAX_BACKUP_CHARS` 判超限——大堆分配已经造成 `OutOfMemoryError`（尽管 `runCatching` 捕获 Throwable 弹 toast，内存已剧烈承压易触发 GC 抖动/二次崩溃或系统 LMK）。
- **证据代码**（≤8 行）：
  ```kotlin
  val text = withContext(Dispatchers.IO) {
      context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
          it.readText() // 无上限全量读取
      } ?: error("无法读取文件")
  }
  text to container.backupBundleRepository.previewBackupJson(text) // 20MB 校验在此之后
  ```
- **最小修复建议**：实现流式限长读取函数（固定 `CharArray(16KB/64KB)` 循环读，累计超过 `MAX_BACKUP_CHARS` 立即关闭流并返回“文件过大”失败结果，不再继续分配字符串），在 `Dispatchers.IO` 内先完成限长读取再调预览。
- **现有测试覆盖**：现有单测直接给 `decodeBackupEnvelope` 传内存字符串验证 20MB 拒绝逻辑，未覆盖 SAF `InputStream` 读取阶段的流式截断。`suggested_test_file`：`app/src/test/java/com/av123/video/data/repository/BackupBundleStreamLimitTest.kt`（抽取限长读取函数到 `BackupBundle.kt` 以便纯 JVM 测试）。

##### [M07-02] 备份预览在主线程做 `toByteArray` 拷贝与两次全量 JSON 解析（复核通过，入 FIX_QUEUE）
- **位置**：`app/src/main/java/com/av123/video/ui/screens/settings/SettingsCategoryScreen.kt:165, 172`；`app/src/main/java/com/av123/video/data/repository/BackupBundleRepository.kt:55-56`；`app/src/main/java/com/av123/video/data/repository/BackupBundle.kt:192-198`
- **触发时序**：① 用户选择接近 20MB 上限的合法备份文件；② `scope.launch` 为 Compose 主线程作用域，`withContext(Dispatchers.IO)` 只包文件读取，第 172 行切回 `Main` 同步执行非 suspend 的 `previewBackupJson`；③ `decodeBackupEnvelope` 先用 `raw.toByteArray(Charsets.UTF_8)` 分配 20~60MB 数组仅为算字节数，再 `parseToJsonElement(raw)` 建整棵对象树，随后第 198 行（或旧格式分支）再次把原字符串 `raw` 完整反序列化一遍，主线程长时间阻塞并伴随大对象 GC。
- **证据代码**（≤8 行）：
  ```kotlin
  scope.launch { // Main
      val text = withContext(Dispatchers.IO) { /* readText() */ }
      text to container.backupBundleRepository.previewBackupJson(text) // 非 suspend，主线程同步执行
  }
  // BackupBundle.kt:192-198
  val rawSizeBytes = raw.toByteArray(Charsets.UTF_8).size.toLong()
  val root = runCatching { BackupJson.parseToJsonElement(raw).jsonObject }.getOrElse { ... }
  ...
  val bundle = runCatching { decodeBackupBundle(raw) }.getOrElse { ... } // 第二次完整解析 raw
  ```
- **最小修复建议**：把预览放入 `withContext(Dispatchers.Default)`（或把 `previewBackupJson` 改为 `suspend` 内部 `withContext(Dispatchers.Default)`）；`sizeBytes` 由流读取阶段统计后传入，删除 `raw.toByteArray()`；解析出 `root` 后用 `BackupJson.decodeFromJsonElement<BackupBundle>(root)`（旧格式用 `decodeFromJsonElement<BackupData>(root)`）直接解码复用树，不再二次 parse 字符串。导入确认时若已持有 `root` 也可复用或同样在后台解析。
- **现有测试覆盖**：无针对预览执行线程与解析分配耗时的测试（`BackupRepositoryTest.kt` 位于 `app/src/androidTest` 测导入事务与落盘正确性）。

#### 已核实无硬伤项（主代理确认子代理结论）
- 纯 JSON 备份无 Zip Slip；Room 导入 `withTransaction` + `NonCancellable` + `roomCommitted` 头像回滚边界可靠；Room 版本 18 全链迁移注册、无 `fallbackToDestructiveMigration`，`androidTest` 有迁移测试覆盖；DataStore + 启动设置 SharedPreferences 镜像是注释明示的刻意首帧同步读取设计。

---

### 模块 08：仓库层（P0: 0 / P1: 0 / P2: 0）

子代理真实审查后 0 发现。已核实的关键防护点：
- `PageCacheStore`（Room `PageCacheDao`）缓存键含 `siteId` 隔离，`DetailRepository` 调用 `putDetail` 均传正确站点 ID；`PageCacheStoreWriteFailureTest` 已覆盖写库异常与 `CancellationException` 传播（不吞取消、JSON 损坏安全回退）。
- `FollowedActressMergeService` 在 `VideoHubApp` 注入 `dbTransactionRunner` 全程事务执行，先 upsert 主条目后删重复项，墓碑与别名处理无环死循环。
- `CategoryRepository.kt:610`、`DetailRepository.kt:151` 等位置显式 `catch (CancellationException) { throw ... }`，不存在吞取消乱序回写。主代理抽查 `PageCacheStore.kt` 与 `DetailRepository.kt` 缓存读写代码与上述结论一致，未额外报空泛问题。

---

### 模块 09：应用锁 / 导航 / Haze 玻璃组件（P0: 0 / P1: 0 / P2: 0）

子代理真实审查后 0 发现。已核实的关键防护点（主代理复核一致）：
- `AppLockGate` 的 `FLAG_SECURE` 与锁屏/待重锁同步闭环（`AppLockGate.kt:468-472` 的 provider + `SideEffect` 更新 + `AppLockDialog` 窗口标志），有 `AppLockSecureFlagTest`、`AppLockPolicyTest`、`androidTest` `AppLockGateTest` 覆盖。
- `SiteSwipeGesture` 的阻塞指针 ID 通过 `try/finally` 与 ID 匹配释放，无残留失效指针。
- 严格遵守规约未把以下刻意设计误报：默认关闭应用锁/防截屏、锁屏退场页 `alpha=1f` 置底防亮度凹陷、`texture_view`、白名单稳定类型。

> 注：跨模块联动方面主代理发现一处 P2 级路由状态污染（锁屏底层提前消费 `openDownloadsRequest`），已记录于【三、3.3 X-01】，不计入本模块原报 0 条的改动统计。

---

### 模块 10：详情 UI / 下载页 / 存储页（P0: 0 / P1: 0 / P2: 0）

子代理真实审查后 0 发现。已核实的关键防护点：
- 详情/离线下载页弹窗统一使用 `AppAlertDialog` / `AppModalBottomSheet` / `AppDropdownMenu`，无裸原生弹窗调用。
- 全屏退出强制拉回竖屏，`PlayerHelpers` 与 `onDispose` 恢复 `SCREEN_ORIENTATION_UNSPECIFIED`、系统栏与外壳全屏态（与 `DetailFullscreenBackTest` 一致）。
- 下载页两个 `LazyColumn` 分别使用 `taskKey` / `cacheItemKey` 稳定 key；存储页手动下载（`CacheKind.DOWNLOADS` / `offline-mp4`）有独立入口，不参与勾选、一键清理与清理已看完（与 `OneTapClearSkipsDownloadsTest`、`StorageManualDownloadEntryTest` 覆盖一致）。

---

### 模块 11：其余界面与诊断（P0: 0 / P1: 1 / P2: 0）

#### P1

##### [M11-01] `FollowedViewModel` 分页被刷新取消后 `loadingMore` 不复位，刷新失败分支永久卡死分页（复核通过，入 FIX_QUEUE，补充精确触发条件）
- **位置**：`app/src/main/java/com/av123/video/ui/screens/followed/FollowedViewModel.kt:444, 446-450, 476-480, 502-508, 785-789, 850-855`；UI 守卫 `FollowedSplitContent.kt:921-922`
- **触发时序**（主代理核实后的精确可达链）：
  1. 用户在关注页对某创作者触发 `loadMore()`：第 444 行检查通过后，第 448 行把该 feed 的 `loadingMore` 置为 `true`，第 450 行在 `vmScope.launch` 中发起网络请求。
  2. 请求尚未完成时用户下拉刷新，`loadActress()` 在 `:785` 执行 `loadMoreJobs.remove(feedKey)?.cancel()`：分页协程在挂起点抛出 `CancellationException` 直接退出，**不会执行** `:478` 或 `:506` 的 `loadingMore = false`（协程内无 `finally`）；同时 `:788` 的 `copy(loading = true, ...)` 保留了 `loadingMore = true`。
  3. 此次刷新的第 1 页请求随后返回**失败**（`!result.succeeded`，弱网下极常见），进入 `:850-855` 失败分支：`(previous ?: ActressFeedState()).copy(loading = false, error = previous?.videos.isNullOrEmpty())` —— **漏掉了 `loadingMore = false`**，保留了残留的 `true`。
  4. 此后用户再次上拉触底：`FollowedSplitContent.kt:922` 因 `feed.loadingMore` 为 true 直接跳过自动加载；手动调用 `loadMore()` 也在 `:444` `if (... || current.loadingMore || ...)` 被拦截。该创作者的下一页加载**永久卡死**，直到某次刷新成功（`:846` 重建 `ActressFeedState` 才会重置）、退出页面重建或取消关注。
- **证据代码**（≤8 行）：
  ```kotlin
  // :850-855 loadActress 失败分支（保留了被取消的 loadMore 留下的 loadingMore = true）
  } else {
      // 保留已加载内容（手动刷新失败时不清空）
      (previous ?: ActressFeedState()).copy(
          loading = false,
          error = previous?.videos.isNullOrEmpty()
      ) // 未设置 loadingMore = false
  }
  ```
  对照 `:444` `if (current.loading || current.loadingMore || !current.hasMore) return` 与 `:448` `.copy(loadingMore = true, loadMoreError = false)`。
- **最小修复建议**：
  1. 在 `loadActress` 第 788 行 `.copy(loading = true, error = false, loadMoreError = false, loadingMore = false)` 及第 852 行失败分支显式加 `loadingMore = false`（既然已取消分页 Job，就应同步清理其状态标志）；
  2. 在 `loadMore` 的 `vmScope.launch` 中用 `try/finally` 兜底复位，并在 finally 里仅当 `loadMoreJobs[feedKey]` 仍是当前 Job（用局部 lateinit job 引用比对）时才更新状态，避免旧 Job 覆盖新发起的分页状态。
- **现有测试覆盖**：已核实存在 `app/src/test/java/com/av123/video/ui/screens/followed/FollowedViewModelTest.kt` 与 `FollowedViewModelActiveSiteTest.kt`。`FollowedViewModelTest.kt` 第 1185 行有 `loadMore appends page 2 without overwriting Room page 1 snapshot`，但未覆盖“`loadMore` 进行中触发刷新且刷新失败”后 `loadingMore` 复位的场景。
- **主代理复核结论**：源码 100% 核实。子代理原描述把“所有刷新”都当成永久触发略宽泛（刷新成功分支 `:846` 会重置），主代理精准定位到**刷新失败分支 `:852-855`** 这一真实触发条件后，确认 P1 完全成立并进入 `FIX_QUEUE.json`。

#### 已核实防护点
- `ChannelViewModel` 下拉刷新有 `isLoading` 守卫，状态键含 `siteId`/`path`；`refresh()` 取消旧 `pullRefreshJob` 后由新任务复位 `_isPullRefreshing = false`；`unfollow` 取消分页后直接从状态 map 移除对应条目（故 `unfollow` 路径本身不会留下 `loadingMore` 卡死条目）。
- `BackupDialogs.kt` 只是选择/摘要 UI 弹窗（`AppAlertDialog`），不直接执行 IO，不存在 IO 异常卡死弹窗 loading 的问题；`data/diagnostics/` 日志内存列表有 `synchronized` 同步。

---

### 模块 12：构建 / 安全 / CI / 测试盘点（P0: 0 / P1: 0 / P2: 2）

#### P2

1. **[M12-P2-01] `release.yml` 将 `github.event.inputs.version` 直接插入 bash 且未校验格式（P2，复核保留）**
   - **位置**：`.github/workflows/release.yml:42-43`（扩散至 `:82-83, :93`）
   - **触发时序**：① 拥有仓库写权限的账号（或泄漏的具备 Actions 写权限 PAT）通过 `workflow_dispatch` 传入带双引号/换行的 `version` 输入；② GitHub Actions 在执行前把 `${{ github.event.inputs.version }}` 原文替换进 `if [ -n "..." ]` 与 `tag="..."` 双引号内，可闭合双引号注入额外 shell 命令，或注入换行污染 `$GITHUB_OUTPUT` 的 `tag/name/code`；③ 该 Job 后续步骤解码 `KEYSTORE_BASE64` 并传入 `KEYSTORE_PASSWORD` 等签名 Secrets，虽触发者已有写权限但扩大了凭据被窃取/误用的通道，非预期 `/` 还会导致 `cp` 产物路径或 tag 名异常。
   - **证据代码**：
     ```yaml
     if [ -n "${{ github.event.inputs.version }}" ]; then
       tag="${{ github.event.inputs.version }}"
     else
       tag="${GITHUB_REF_NAME}"
     fi
     name="${tag#v}"
     ```
   - **最小修复建议**：改用 `env: INPUT_VERSION: ${{ github.event.inputs.version }}` 传入并在 bash 中引用 `"$INPUT_VERSION"`，同时加严格格式白名单校验（如 `^v?[0-9]+\.[0-9]+\.[0-9]+([-+][0-9A-Za-z.-]+)?$`，不符即 `exit 1`）。
   - **现有测试覆盖**：`app/src/test/java/com/av123/video/CiWorkflowConfigTest.kt` 存在（主代理早前 Glob 已确认），仅做静态文本断言，未强制要求 `env` 传参或输入正则。
   - **主代理复核结论**：代码属实，明确标注触发前提（需仓库写权限，非匿名外部用户可触达），定 P2 恰当，不进 `FIX_QUEUE`。

2. **[M12-P2-02] 第三方 GitHub Actions 使用可变 tag 未 pin 40 位 commit SHA（P2，复核保留）**
   - **位置**：`.github/workflows/release.yml:37, 239`（`gradle/actions/setup-gradle@v6`、`softprops/action-gh-release@v3` 等）；`.github/workflows/device-tests.yml:79, 91, 225`（`ReactiveCircus/android-emulator-runner@v2`）
   - **触发时序**：① 上游第三方 action 维护者账号被入侵或其 tag 被恶意重指向；② 推送 `v*` tag 或手动触发 workflow 时，runner 拉取被篡改的 action 代码；③ 在 `release.yml` 或 `device-tests.yml` 的 `release-smoke` 中，这些代码与签名 keystore/密码处于同一构建环境，可窃取签名材料或污染发布 APK。
   - **证据代码**：
     ```yaml
     uses: gradle/actions/setup-gradle@v6
     ...
     uses: softprops/action-gh-release@v3
     ```
   - **最小修复建议**：将第三方及官方 action 的 `uses:` 固定到经核验的 40 位 commit SHA（行尾注释保留原版本 tag），配合 Dependabot 维护 SHA 更新。
   - **现有测试覆盖**：`CiWorkflowConfigTest.kt` 未检查 action 引用是否为固定 SHA。

#### 安全基线防误报说明（主代理核实）
- `AndroidManifest.xml`：`android:allowBackup="false"`，`DownloadForegroundService` `exported="false"` 且声明了 `dataSync` 类型与 `FOREGROUND_SERVICE_DATA_SYNC` 权限，`usesCleartextTraffic="false"`，无 BROWSABLE 深链暴露。
- `backup_rules.xml` 与 `data_extraction_rules.xml` 对 cloud-backup 和 device-transfer 的全部 domain 均 `<exclude path="."/>`（并有 `BackupRulesConfigTest.kt` 覆盖），不存在云备份泄露隐私库。
- `proguard-rules.pro` 保留 `*Annotation*` 与行号，kotlinx.serialization 1.11.0 + Kotlin 2.3.20 编译器插件自动生成序列化 keep 规则，无 `@JavascriptInterface` 暴露，未发现 R8 误混淆硬伤。
- 版本号由 `release.yml` 通过 `-PversionCode` / `-PversionName` 注入属项目规约刻意设计，不报版本号占位问题。

---

## 五、高危测试盲区清单

> 项目实际共有 **145 个单元测试类（`app/src/test`）+ 34 个仪器测试类（`app/src/androidTest`）= 179 个测试类**，覆盖面较广（`MediaCacheIndexStore` 的原子写与防误删、`OfflineDownloadReplacementRaceTest`、Room 迁移 `androidTest`、应用锁策略等均有覆盖）。下列盲区均对照真实存在的测试类盘点，可直接按表补测（与 `FIX_QUEUE.json` 的 `suggested_test_file` 对齐）。

1. **MP4 Range 与离线下载索引损坏恢复测试（对应 M01-01、M01-02、M02-01）**
   - 涉及源码：`Mp4RangeCacheStore.kt`（`loadAndReconcile` / `persistIndexLocked`）、`Mp4DownloadStore.kt`（`saveAllLocked` / `loadReconciled`）。
   - 现有最接近测试：`app/src/test/.../Mp4RangeCacheTest.kt`、`app/src/test/.../Mp4DownloadTest.kt`、`app/src/test/.../MediaCacheIndexTest.kt`（主索引已有防误删测试，MP4 两池没有）。
   - 缺失场景：
     a) 预先在磁盘写好若干有效 `.blk` 目录，同时写入截断/非法 JSON 索引后实例化 `Mp4RangeCacheStore`，断言**所有 `.blk` 目录原样保留**且不被空索引覆盖；
     b) 预写损坏正式索引 + 完整 `.tmp` 索引，验证 `Mp4DownloadStore` 能从 `.tmp` 恢复而不返回 `emptyList`；
     c) 并发多协程调用 `persistEntries` 时模拟慢写乱序，验证旧快照不会覆盖新状态。
2. **SAF 备份流式大小上限与后台预览线程测试（对应 M07-01、M07-02）**
   - 涉及源码：`SettingsCategoryScreen.kt:165-173`、`BackupBundle.kt`（`decodeBackupEnvelope`）、`BackupBundleRepository.kt`（`previewBackupJson`）。
   - 现有最接近测试：`app/src/androidTest/.../BackupRepositoryTest.kt`（导入事务/头像回滚）、`BackupImportSanitizationTest.kt`（字段消毒）——均未覆盖 SAF 读取入口与预览线程。
   - 缺失场景：
     a) 用生成大数据的伪 `InputStream`（不真正分配大文件）验证限长读取在超限即刻中止且不构造完整大 String；
     b) 验证预览逻辑在非 Main 调度器执行（或注入测试调度器验证 `withContext(Dispatchers.Default)`）；
     c) 20MB 含非 ASCII（中文，UTF-8 3 字节/字符）的 JSON 预览后大小统计准确且无 `toByteArray` 冗余分配（可通过逻辑断言大小传入一致）。
3. **关注分页取消与刷新失败状态复位测试（对应 M11-01）**
   - 涉及源码：`FollowedViewModel.kt:440-510, 775-857`。
   - 现有最接近测试：`FollowedViewModelTest.kt`（第 1185 行已有 `loadMore appends page 2 without overwriting Room page 1 snapshot`）、`FollowedViewModelActiveSiteTest.kt`。
   - 缺失场景：用可控挂起 `CompletableDeferred` 挂住第 2 页请求，触发 `refresh`（内部调 `loadActress` 取消 `loadMoreJobs`）并让第 1 页返回失败，断言刷新完成后该创作者 feed 的 `loadingMore == false` 且后续 `loadMore` 能再次发出第 2 页请求；同理验证“快速连续两次刷新取消前一个刷新 Job”下 `loading` 不残留。
4. **播放器重试策略与动态 back buffer 测试（对应 M03-03、M03-04、M03-01）**
   - 涉及源码：`RetryLoadErrorHandlingPolicy.kt`、`NetworkAwareLoadControl.kt`、`PlayerViewModel.kt` / `VideoPlayer.kt`。
   - 现有最接近测试：`NetworkAwareLoadControlTest.kt`（仅测 evaluator 与静态构造配置，无 `RetryLoadErrorHandlingPolicy` 测试文件）。
   - 缺失场景：
     a) 新建 `RetryLoadErrorHandlingPolicyTest.kt`，构造 `ParserException` 断言返回 `C.TIME_UNSET`，构造 `SocketTimeoutException`/429 断言按 1s/2s/4s 退避；
     b) `BufferLoadingEvaluator` 在 `reset` 后首次以 `bufferedDurationUs` 处于 `[min,max)` 调用 `shouldContinueLoading`，断言首次返回 `delegateAllowsContinue`；
     c) 运行中调用更新 `backBufferSize` 的 API 后断言 `getBackBufferDurationUs` 与 `retainBackBufferFromKeyframe` 立即变化。
5. **`DetailViewModel.onCleared` 主线程阻塞与超时上限测试（对应 M04-01 与跨模块链路 1）**
   - 涉及源码：`DetailViewModel.kt:659-666, 718-722`。
   - 现有最接近测试：`DetailProgressPersistTest.kt`、`DetailProgressPersistAsyncTest.kt`、`DetailProgressWriteOrderingTest.kt`（均测顺序与数据正确性，未测时间上限）。
   - 缺失场景：在持久化 sink 中注入永不完成的 `CompletableDeferred`，调用 `onCleared()`，用测试超时器断言 `onCleared` 在指定毫秒上限内返回且主线程未死锁，最终慢任务收尾后内存暂存按序清理且不晚到覆盖新数据。
6. **应用锁状态下 PiP 小窗与通知 Intent 跳转测试（对应跨模块链路 2 / X-01）**
   - 涉及源码：`MainActivity.kt:491-495`、`AppLockGate.kt:760-800`、`VideoHubNavigation.kt:119-125, 297-303`、`VideoPlayer.kt:482-487`。
   - 现有最接近测试：`AppLockSecureFlagTest.kt`、`AppLockPolicyTest.kt`、`androidTest/.../AppLockGateTest.kt`、`PipDismissDetectionTest.kt`、`androidTest/.../PipPlatformTimingTest.kt`（侧重平台时序与 FLAG_SECURE，未覆盖带 extras 的 `onNewIntent` 与锁定路由消费时机）。
   - 缺失场景：
     a) 启用应用锁并处于锁定态时投递带 `EXTRA_OPEN_DOWNLOADS=true` 的 `onNewIntent`，断言底层未提前 `navigate(DOWNLOADS)` 或路由请求挂起未消费，完成解锁后才进入下载页；
     b) 已处于 PiP 小窗时触发应用锁锁定，断言 PiP 小窗内渲染出 `AppLockOverlay`、播放器 `playWhenReady=false`、PiP 控制按钮操作被锁状态拒绝，以及子窗口同步 `FLAG_SECURE`。
7. **`WesternTpdbAutoEnricher` 取消契约与锁外退避测试（对应 M05-01、M05-02）**
   - 涉及源码：`WesternTpdbAutoEnricher.kt:170-225`。
   - 现有最接近测试：`WesternTpdbAutoEnricherTest.kt`（现有 `enrichMissingCreators matches exact names...` 覆盖 429 退避和降级串行）。
   - 缺失场景：
     a) `searcher` 抛 `CancellationException` 时断言异常向外传播（不返回 `null`）且负缓存与 DAO 零写入；
     b) 首次触发 `forceSerial` 后，注入挂起 `delayFn`（可手动推进虚拟时间），断言多个并发请求在退避 `delay` 期间仍能进入其他请求（验证退避不在 `serialMutex` 内，或超时场景总耗时低于串行累加值）；若设计为批次内降级，验证下一批次 `forceSerial` 恢复并发或显式配置复位。
8. **网络重试边界头字段测试（对应 M06-01）**
   - 涉及源码：`HttpClient.kt:377-381`。
   - 现有最接近测试：`app/src/test/.../HttpClientTest.kt`（已存在）。
   - 缺失场景：`retryAfterDelayMs("9223372036854775807")`、`retryAfterDelayMs("999999999999")`、`retryAfterDelayMs("0")` 断言返回 `MAX_RETRY_AFTER_MS`（或 `0`）且不溢出为负。

---

## 六、已剔除误报与夸大修正摘要

### 6.1 完全剔除的误报（1 条）

- **原 `M03-02`（子代理自评 P2）：`NetworkAwareLoadControl.kt:210-217` 外层 `delegate.shouldStartPlayback` 硬短路忽略 `targetLiveOffsetUs/2` 折半导致直播起播延迟。**
  - **子代理原结论**：`delegate`（`DefaultLoadControl`）的 `bufferForPlaybackMs` 固定为预设最小值、不考虑直播 `targetLiveOffsetUs/2` 上限，导致缓冲达到折半阈值时仍被 `delegate.shouldStartPlayback` 拦截。
  - **主代理核验铁证（反编译字节码）**：用 `javap -c -p` 直接检查本地依赖缓存 `media3-exoplayer-1.11.1.aar` 内的 `androidx.media3.exoplayer.DefaultLoadControl`，`shouldStartPlayback` 方法字节码偏移 `40–64` 为：
    ```
    40: aload_1
    41: getfield  LoadControl$Parameters.targetLiveOffsetUs:J
    44: ldc2_w    #298   // C.TIME_UNSET
    47: lcmp
    48: ifeq      66
    51: aload_1
    52: getfield  LoadControl$Parameters.targetLiveOffsetUs:J
    55: ldc2_w    #300   // long 2l
    58: ldiv               // targetLiveOffsetUs / 2
    59: lload         5    // bufferForPlaybackUs
    61: invokestatic #245  // Method java/lang/Math.min:(JJ)J
    64: lstore        5
    ```
    即 **`DefaultLoadControl` 内部本身就把起播阈值设为 `Math.min(bufferForPlaybackUs, targetLiveOffsetUs / 2)`**（子代理其实在自己引用的 `NetworkAwareLoadControl.kt:128` 看到了 `evaluator` 的折半写法，却误以为 `DefaultLoadControl` 没有同样逻辑）。因此 `delegate.shouldStartPlayback` 在折半阈值处同样会返回 true，不会形成原报告描述的拦截。
  - **处理结果**：已从 `03-player-core.md` 确认发现中移除，不计入 P2 数量，不进入 `FIX_QUEUE.json`。这再次说明审查第三方包装器行为时不能凭印象，需核对字节码/源码。

### 6.2 后果夸大导致的降级与根因修正（非完全剔除，同步修订子报告）

1. **`M05-01` 由 P1 降级为 P2（移出 `FIX_QUEUE.json`）**
   - **代码事实成立的部分**：`WesternTpdbAutoEnricher.kt:207` 确实写了 `catch (_: Throwable) { return null }`，会吞掉 `CancellationException`。
   - **原报告夸大的部分**：原 P1 称“子协程未终止，继续执行后续芯片循环、DAO 持久化（`persistToWorkspaceOverrideDao`）及 `onBatchReady` 回调”。主代理核查源码发现三点反证：
     a) `uncachedChips.map { async { ... } }` 是一次性并行启动的独立协程列表，不存在“继续下一个芯片的串行循环”；
     b) 第 112–113 行 `fetchExactCandidateWithRateLimit(...) ?: return@async` 在拿到 `null` 后**立即 return**，物理上不会走到第 117–122 行的缓存写入与 DAO 持久化；
     c) 父作用域取消时 Job 状态机已进入 Cancelling，`tasks.awaitAll()`（第 146 行）和后续 `onBatchReady`（第 161 行）仍被协程取消机制拦截。
   - **处理结果**：降级为 P2（保留修复建议：重抛 CE、把 `Throwable` 收窄到 `Exception` 防止吞 OOM），同步更新了 `05-crosssite-tpdb.md` 统计与描述，`FIX_QUEUE.json` 不含此项。

2. **`M03-04` 根因链路修正（P2 保留，不入队）**
   - 原报告指向 `PlayerViewModel.kt:334` 的同 key 复用分支；主代理核查 `VideoPlayer.kt:182` 发现 `remember(videoId, url, headers)` 根本没把 `backBufferSize` 作为 key，`LaunchedEffect` 也未监听它，改设置后根本不会以“新 backBuffer 参数重调 initialize”。修正后结论（参数不生效直到重建）仍成立为 P2，位置与证据已更新至 `03-player-core.md`。

3. **`M11-01` 触发条件精确化（P1 维持并更有力）**
   - 原报告把“下拉刷新取消分页”直接等同于永久卡死；主代理读码发现成功分支 `:846` 会重置 `loadingMore=false`，真正的永久卡死条件是**随后的刷新也失败（走 `:850-855` 未重置 `loadingMore` 的失败分支）**。已修正触发时序，保持 P1 进入 `FIX_QUEUE.json`。

4. **测试统计修正**
   - 模块 12 子报告原称“单元测试约 99 个”，系 Glob 默认最多返回 100 条分页截断所致。主代理 PowerShell 全量清点核实为 **145 个单元测试 + 34 个 androidTest = 179 个测试类**，已在 `12-build-security-tests.md` 与本报告中修正；所有被引用的关键测试类均已逐一经文件系统核实存在。

### 6.3 依据项目规约基线主动拦截的常见误报类型（未进入报告）
- 默认关闭防截屏（`DEFAULT_SECURE_SCREEN_ENABLED = false`）、默认关闭应用锁 —— 刻意调试/冒烟设计。
- 使用 `texture_view` 而非 `SurfaceView`、退场页保持 `alpha=1f` 置底淡入 —— 防锁屏遮挡/防切换白屏刻意设计。
- `Models.kt`、`AppSettings`、`OfflineDownloadTask` 等已在 `compose_compiler_config.conf` 声明稳定的类含 `List`/`Map` 导致重组 —— 稳定性白名单已覆盖，子代理未误报。
- `AndroidManifest` / `backup_rules.xml` 的云备份泄露或 `exported` 越权、kotlinx.serialization 模型被 R8 泛化混淆崩溃 —— 经核查全部有既有防护，未误报。
- `versionCode`/`versionName` 本地占位值、文件体积超 40KB 建议拆分、普通非挂起解析 `runCatching` 兜底 —— 按规约一律不报。

---

## 七、交付物清单与建议执行顺序

- 最终报告：`.review-output/FINAL_REVIEW_REPORT.md`（本文件）
- 机器可读修复队列：`.review-output/FIX_QUEUE.json`（仅 5 条复核通过的 P1，字段 `id/severity/module/files/title/root_cause/minimal_fix_plan/suggested_test_file` 齐全）
- 子代理模块报告：`.review-output/01-media-cache.md` 至 `12-build-security-tests.md`（12/12 真实子代理产出，其中 03、05、12 已按主代理终审同步修订并留有修订说明）
- 建议修复顺序（遵循 `AGENTS.md` 原子提交与最小校验规范，本次审查未改动源码，后续修复时执行）：
  1. **第一梯队（防数据丢失与防 OOM）**：`M02-01`（MP4 离线下载索引原子写+`.tmp`恢复）与 `M01-01`+`M01-02`（MP4 Range 索引原子写+损坏不删目录），同属“索引原子持久化与损坏恢复”公共组件或相邻逻辑，配套补齐 `Mp4DownloadTest` 与 `Mp4RangeCacheTest`；随后 `M07-01` 与 `M07-02`（备份读取与预览线程模型，同处 `SettingsCategoryScreen` 导入流与 `BackupBundle` 解析链，可合并为一笔原子修复提交）。
  2. **第二梯队（分页状态机卡死）**：`M11-01`（`FollowedViewModel` 分页取消与失败分支 `loadingMore` 复位）+ `FollowedViewModelTest` 新用例，独立一笔提交。
  3. **第三梯队（高价值低成本 P2 清理）**：`M04-01`（`onCleared` 去 `runBlocking` 并串行清暂存）、`M03-03`（排除 `ParserException` 重试）+ `M03-01`/`M03-04`、`M05-01`（重抛 CE）+`M05-02`（锁外退避与降级恢复）、`M06-01`（`Retry-After` 防溢出）以及 CI 加固 `M12-P2-01`/`M12-P2-02`，按模块独立原子提交，并同步跑对应分级单测/`lintDebug`。
