# 10 · 存储空间手动下载彻底隔离

覆盖问题 **#18**。**与其他包完全解耦**，可任意波次并行。

> **红线**：`clearVideo` 有 6 处调用点，每处都要先判 `kind`——改错会误删用户手动下载。

## 边界决策（D2）

采用 **方案 C 分期**：**一期落地 A（索引标记）**，二期视需要再拆物理第三池。

一期范围（本包全部内容）：

| # | 边界 | 一期是否覆盖 |
| --- | --- | --- |
| 1 | 手动下载单独入口，与流媒体分片彻底隔离 | ✅ 逻辑隔离 + 独立 UI 入口 |
| 2 | 不设人工容量上限，不计入分片上限 | ✅ 现状已满足，需保持 |
| 3 | 一键清理/清理分片完全跳过多手动下载 | ✅ 修 `clearVideo` 越界删除 |
| 4 | 半缓存转手动下载时，已缓存切片一并升格 | ✅ 补"拷完删原件"与"完成才置标记" |
| 5 | 历史手动下载记录无损迁移 | ✅ 索引 JSON 默认值 + 覆盖率归类 |

## 已确认的现状（与直觉不同，先读这段）

### 物理隔离**已经存在一半**

| 维度 | 流媒体分片（自动池） | 离线/锁定池 |
| --- | --- | --- |
| 目录 | `cacheDir/exo-media`（`MediaCache.kt:57`） | `filesDir/offline-media`（`:58`） |
| 淘汰器 | `LeastRecentlyUsedCacheEvictor(maxBytes)`（`:295`） | `NoOpCacheEvictor`（`:308`） |
| 容量上限 | `maxBytes`，默认 1GB，由设置下发 | **无上限** |
| 索引 | **共用** `filesDir/exo-media-index.json`（`:59`、`:317`） | 同一份 |
| 标记 | 无 | `pinned: Boolean` + `pinnedEpisodes: Set<Int>`（`MediaCacheIndex.kt:96-107`） |

**核心问题**：两个池物理分离、淘汰策略分离，但**索引是同一份 JSON，只有一个 `pinned` 布尔位**。手动"下载"与手动"锁定"写的是同一个池、同一个标记，系统层面**无法区分二者**。

`MediaStorageIsolationTest.kt:10-18` 名不副实——它只测了 `siteId` 的 key 隔离，**不是**下载/缓存隔离。

### 逐条差距

| 边界 | 现状 | 差距 |
| --- | --- | --- |
| 1 单独入口 | 只有 `DownloadsScreen` 的"已离线"Tab；存储页无入口，`CacheBreakdown.offlineBytes` 只作一行脚注（`StorageScreen.kt:512-524`） | 需存储页独立入口；"视频分片"详情列表混入 pinned 项（`MediaCacheIndex.kt:619-621` 参与 `summarize`） |
| 2 无上限 | **已满足**：`breakdown.totalBytes` 不含 offline（`CacheManager.kt:96`）；`applyMediaLimit` 只裁 auto（`:296-310`） | 无 |
| 3 清理跳过 | 一键清理**安全**：`tryClear` 只删 exo-media + `clearAutoOnly` 保留 pinned（`MediaCache.kt:271-285`）；`clearOtherFiles` 只扫 cacheDir（`CacheManager.kt:374-380`） | **单项删除会误删**：`deleteMediaVideo` → `clearMediaVideo` → `clearVideo` **同时删 auto 与 offline** 并 `removeVideo`（`MediaCache.kt:513-535`） |
| 4 半缓存升格 | 隐式支持：`offlineWriteDataSourceFactory` 的 upstream 是 auto 只读层，已缓存分片直接拷入 offline 不再走网络（`MediaCache.kt:1072-1078`） | ① 拷完**不删 auto 原件** → 双份占空间<br>② 下载一开始就 `pinned=true`（`OfflineDownloadManager.kt:172-179`）→ 取消后残留"半成品却全保护"<br>③ 取消无回滚 |
| 5 历史迁移 | 记录 = 索引 JSON 的 `pinned`/`pinnedEpisodes`；任务列表纯内存 `StateFlow`，重启即空（`OfflineDownloadManager.kt:109-110`） | 无字段可区分"下载"与"锁定" |

## 涉及文件

| 文件 | 改动 |
| --- | --- |
| `app/src/main/java/com/av123/video/data/playback/MediaCacheIndex.kt` | 新增 `kind` 字段、按 kind 分组、覆盖率归类 |
| `app/src/main/java/com/av123/video/data/playback/MediaCache.kt` | `clearVideo` 拆分、升格逻辑、取消回滚、删除无孤儿 |
| `app/src/main/java/com/av123/video/data/playback/OfflineDownloadManager.kt` | 完成时才置 `kind=download`、取消回滚 |
| `app/src/main/java/com/av123/video/data/repository/CacheManager.kt` | 清理与统计按 kind 过滤 |
| `app/src/main/java/com/av123/video/ui/screens/storage/StorageScreen.kt` | 新增"手动下载"独立入口 |
| `app/src/main/java/com/av123/video/ui/screens/storage/StorageDetailScreen.kt` | 分片列表排除 download；单项删除按 kind |
| `app/src/main/java/com/av123/video/ui/screens/storage/StorageComponents.kt` | 新入口卡片 |
| `app/src/main/java/com/av123/video/ui/screens/downloads/DownloadsScreen.kt` | 与存储页入口互链；文案对齐 |

## 修改要点

### 1. 索引新增 `kind`（向后兼容，无需 Room migration）

索引是 **JSON 文件**（`@Serializable`），不是 Room 表。加字段带默认值即可向后兼容，旧文件缺字段自动取默认。

`MediaCacheIndex.kt:96-114` `StoredMediaVideoEntry`：

```kotlin
/**
 * 条目归属：
 * - "cache"    —— 流媒体分片缓存（含用户钉住保护），受容量上限与一键清理约束
 * - "download" —— 手动下载，无上限、不被 LRU/一键清理触碰，只能从专属入口删除
 */
val kind: String = KIND_CACHE,

/** 已升格为手动下载的选集（空 = 整部按 kind 处理） */
val downloadedEpisodes: Set<Int> = emptySet(),
```

常量：

```kotlin
const val KIND_CACHE = "cache"
const val KIND_DOWNLOAD = "download"
```

**保留** `pinned` / `pinnedEpisodes` 语义不变（用户"钉住保护"），`kind` 是**正交**的新维度。不要用 `kind` 取代 `pinned`，否则会打破 `CacheManagerCompletedFilterTest`。

### 2. 清理与删除按 kind 隔离

**2.1 拆分 `clearVideo`（`MediaCache.kt:513-535`）**

现状一个函数同时删 auto + offline 并 `removeVideo`。拆成三个语义明确的函数：

```kotlin
/** 只清自动缓存池中的该影片分片，绝不触碰 kind=download 的条目 */
fun clearAutoCacheForVideo(ctx: Context, videoKey: String)

/** 只清手动下载：删 offline 全部分片 + 索引条目 + 未归类桶残留 */
fun deleteManualDownload(ctx: Context, videoKey: String)

/** 只清用户钉住保护（非下载）：解除 pin 并迁回 auto 池 */
fun unpinProtectedVideo(ctx: Context, videoKey: String)
```

`clearVideo` **保留为内部实现**（供 `deleteManualDownload` 与"彻底删除"场景复用），但**不得再被 UI 的"清理分片"按钮直接调用**。

**2.2 修正调用点**

| 调用点 | 现状 | 改为 |
| --- | --- | --- |
| `StorageDetailScreen.kt:171` `deleteMediaVideo` | `clearMediaVideo`（全删） | 先读条目 `kind`：`download` → `deleteManualDownload`；否则 → `clearAutoCacheForVideo` |
| `CacheManager.kt:237` `clearMediaVideo` | 全删 | 同上，按 kind 分派 |
| `CacheManager.kt:272` `clearCompletedMediaVideos` | 已排除 `isPinned`，但调 `clearVideoEpisode` 仍会删该集 offline | 改为 `clearAutoCacheForVideo`，并额外排除 `kind == download` |
| `DetailScreen.kt:432-449` `onDeleteEpisodeCache` | 同上 | 同上 |

**2.3 一键清理保持安全**

`tryClear`（`MediaCache.kt:271-285`）与 `clearOtherFiles`（`CacheManager.kt:374-380`）现状已安全，**不需要改**。但要在 `clearAutoOnly` 的保留集合中显式加入 `kind == download` 的 key（当前只保留 `pinned`），避免将来 `pinned` 语义调整时被误删。

### 3. 半缓存升格（边界 4）

**3.1 升格时机**

现状：`OfflineDownloadManager.kt:172-179` 在**下载开始时**就 `saveOfflineVideo(pinned = true)`。

改为：
- 开始时：**只记录任务**，置 `kind` 保持 `"cache"`，不置 `download`。
- **完成时**（全部目标分片已落 offline）：`markAsManualDownload(videoKey, episodes)` → `kind = "download"` + `downloadedEpisodes`。
- **取消/失败时**：`rollbackManualDownload(videoKey)` → 删除本次写入 offline 的分片 + 回滚索引。

这样杜绝"半成品却全保护"。

**3.2 拷完删原件**

`MediaCache.kt:1072-1078` 的 `offlineWriteDataSourceFactory` 会把 auto 命中分片拷进 offline。补一步：**拷贝成功后从 auto 池删除该分片**（`autoCache.removeResource(key)`），避免双份占空间。

注意：只在"该分片属于本次升格目标"时删除；若用户同时还在看这部片，`LeastRecentlyUsedCacheEvictor` 会在需要时重新缓存，不影响播放（数据源会回源）。

**3.3 删除无孤儿（边界 4 后半）**

`deleteManualDownload` 必须做三件事：
1. 遍历 `keysForVideo(videoKey)` 中**所有** offline key（含 `downloadedEpisodes` 之外的，因为整部下载时 episode 集合可能为空）→ `offlineCache.removeResource(key)`。
2. 从索引移除该条目（`removeVideo`）。
3. 清理 `summarize` 的未归类桶（`MediaCacheIndex.kt:710-728` 的 `videoId=""` 桶）：删除后若 offline 目录仍有该 `videoKey` 前缀的文件，一并删除，防止孤儿。

### 4. 历史迁移（边界 5）

在索引**首次加载**时做一次归类（惰性迁移，不需要版本号）：

```kotlin
private fun migrateLegacyKinds(entries: List<StoredMediaVideoEntry>): List<StoredMediaVideoEntry> =
    entries.map { entry ->
        if (entry.kind != KIND_CACHE || entry.pinnedEpisodes.isEmpty()) return@map entry
        // 判定：该条目所有 pinnedEpisodes 在 offline 池中是否 100% 覆盖
        val fullyCovered = entry.pinnedEpisodes.all { ep ->
            offlineKeysFor(entry.videoKey, ep).all { offlineCache.isCached(it) }
        }
        if (fullyCovered) entry.copy(kind = KIND_DOWNLOAD) else entry
    }
```

规则：
- `pinnedEpisodes` 100% 覆盖 → 归为 `download`（历史"整集下载"就是这个形态）。
- 部分覆盖 → 保持 `cache` + 保留 `pinned`（历史"钉住已看"）。
- **不搬文件**，只改索引 → 无损、零耗时。
- 迁移只跑一次（用一个 `migratedKindsV1: Boolean` 标记写回 JSON），避免每次启动遍历 offline 池。

### 5. 存储页独立入口（边界 1）

`StorageScreen.kt`：
- 在分片卡片之外新增一张独立卡片「手动下载」，显示：条目数、总占用、入口箭头。
- `CacheBreakdown`（`CacheManager.kt:126-193`）新增 `manualDownloadBytes` / `manualDownloadCount`，与 `mediaBytes` 严格分开。
- 原"视频分片"卡片的统计与列表**排除** `kind == download`（改 `MediaCacheIndex.summarize` 的分组逻辑）。

`StorageDetailScreen.kt`：
- 新增 `StorageKind.DOWNLOADS`（或复用 `CacheKind` 体系，按现有枚举扩展）。
- 该列表内提供"逐个删除"与"批量删除"；**不提供**"清理缓存"按钮。

### 6. 二期预留（不在本包实现）

若后续要拆物理第三池：
- 新增 `filesDir/offline-downloads` + 独立 `SimpleCache` + 独立索引。
- 需要 `copyResourcesBetweenCaches`（已存在）做一次性搬迁。
- 本包的 `kind` 字段正好是搬迁的筛选条件，**不会白做**。

## 受影响测试

| 测试 | 影响与处理 |
| --- | --- |
| `MediaCacheIndexTest.kt:63-72`（`summarize` 顺序与 bytes）、`:146-151`（`autoBytes=0/offlineBytes=100000`）、`:171-172`（`clearAutoOnly` 保留 pinned） | 加 `kind` 后分组/排序会变 → 需更新期望，并补 `kind` 维度断言 |
| `MediaCacheTest.kt:44-70`（`clearVideo` 期望清空全部）、`:73-96`（同时清 offline 与 unpin） | `clearVideo` 拆分为三个函数 → 断言需拆成 cache/download 两套 |
| `DownloadsPagerTest.kt:39-58`（"正在下载/已离线"文案） | 入口改名/新增卡片 → 需更新 |
| `CacheManagerCompletedFilterTest.kt:20-75`（`isPinned` 排除逻辑） | 改为 `kind == download \|\| isPinned` |
| `MediaStorageIsolationTest.kt:10-18` | 不受影响，但**名字有误导**，建议补真实隔离断言（见下） |
| `SettingsStoreCacheLimitsTest.kt` | 容量上限语义未变 → 通过 |

## 需新增测试

**单元测试**：

1. `MediaStorageIsolationTest` 扩充（正名）：
   - 建一个 `kind=cache` 条目 + 一个 `kind=download` 条目 → `clearAutoCacheForVideo(cacheVideo)` 后 download 条目**文件与索引均不变**
   - `deleteManualDownload(downloadVideo)` 后 offline 目录无残留 key、索引无该条目、`summarize` 无未归类桶
2. `ManualDownloadPromotionTest`：
   - auto 池已有 50% 分片 → 启动下载 → 断言 offline 覆盖 100% 且 auto 原件被删除（`autoCache.isCached == false`）
   - 下载进行中 → 断言 `kind` 仍为 `cache`（未提前保护）
   - 下载完成 → 断言 `kind == download`
   - 下载取消 → 断言 offline 中本次写入的分片被清除、`kind` 回 `cache`
3. `LegacyKindMigrationTest`：
   - 旧 JSON（无 `kind` 字段）→ 加载后 `pinnedEpisodes` 全覆盖的条目归 `download`，部分覆盖归 `cache`
   - 迁移只执行一次（第二次加载不重复遍历）
4. `CacheBreakdownManualDownloadTest`：`manualDownloadBytes` 不计入 `totalBytes`、不受 `applyMediaLimit` 裁剪。

**仪器测试**：

5. `StorageManualDownloadEntryTest`：存储页显示"手动下载"独立卡片；点进去只看到 `kind=download` 条目；该页**无**"清理缓存"按钮。
6. `OneTapClearSkipsDownloadsTest`：有 1 个下载 + 1 个普通缓存 → 点"一键清理" → 断言下载文件仍在、普通缓存被清。

## 验收命令

```bash
./gradlew :app:testDebugUnitTest --tests "*MediaCache*" --tests "*MediaStorageIsolation*" --tests "*ManualDownload*" --tests "*CacheManager*"
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.av123.video.ui.screens.storage.OneTapClearSkipsDownloadsTest
```

## 风险

- **`clearVideo` 拆分是最高风险点**：现有 6 处调用点（`StorageDetailScreen`、`CacheManager` 两处、`DetailScreen`、`MediaCache` 内部）语义各不相同。逐个改时必须明确"这次删的是缓存还是下载"，改错会误删用户下载。
- **索引 JSON 兼容性**：加字段必须带默认值；`@Serializable` 对未知字段默认忽略，但**旧版本 App 读新 JSON 会丢 `kind`**（降级场景）。不承诺降级兼容，需在更新日志提示。
- **升格时删 auto 原件**：若用户正在播放该片且 auto 分片被删，会触发一次回源（短暂缓冲）。可接受，但要确认不会导致播放中断。
- **历史归类靠覆盖率判定**：若 offline 池存在索引未记录的孤儿文件，覆盖率会误判为 false → 归为 `cache`。影响仅是"没自动归到下载入口"，用户可手动重新下载，不丢数据。

## 前置依赖

无。可与任意包并行。
