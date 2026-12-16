# 07 · 版本切换重复拉取（跨站版本映射复用）

覆盖问题 **#13**。必须在 `06-player-lifecycle.md` 之后执行（共用 `DetailViewModel`）。

> **红线**：对端条目双写只能追加、不能覆盖对端自身解析出的 `alternateVersions`。

## 目标

在 LTX 视频页已探测到「123 有码 / 123 无码」后，点击进入 123 有码页时**直接复用已知映射**展示切换按钮，不再发起第二次网络探测。

## 已确认的数据流与断点

```
① LTX 详情页
   DetailRepository.kt:158-208  enrichCrossSite()
   → CrossSiteVersionResolver.resolveVersions(currentSite=ltxjav)   :22-52
   → probePeerVersions(peer=123av)  真实网络抓 123 详情页            :106-148
   → 结果合并进 _video.alternateVersions
   → pageCacheStore.putDetail(siteId = ltxjav)                      :199-204
     （只写"当前影片"这一条缓存，对端 123 的条目没写）

② 用户点「123 有码」
   → navigate("detail/123av/{videoId}?autoPlay=false")
     VideoHubNavGraph.kt:51  路由参数只有 siteId / videoId / autoPlay
     （兄弟版本映射没有随导航传递）

③ 新页面 init
   → getVideo(123av)  → 123 缓存条目里的 alternateVersions
     来自 123 自身 HTML 解析（JsoupDetailParser.kt:227 parseAlternateVersions）
     只含 123 本站的有码/无码，**不含 LTX**
   → 又触发 enrichCrossSite → resolveVersions(123av)
   → probePeerVersions(peer=ltxjav) → **第二次网络请求**
```

### 四个断点

| # | 断点 | 位置 | 后果 |
| --- | --- | --- | --- |
| 1 | 探测结果**没有 TTL 缓存**，`CrossSiteRateLimiter` 只做 in-flight 去重，完成即 `inFlight.remove` | `CrossSiteRateLimiter`（`CrossSiteVersionResolver.kt:46` 附近） | 同一会话内二次进入必重新请求 |
| 2 | dedup key 含 `currentSiteId`，A→B 与 B→A 不共享 | `CrossSiteVersionResolver.kt:46` | 反向探测无法命中 |
| 3 | 探测结果**只写当前影片缓存，不写对端条目** | `DetailRepository.kt:199-204` | 跨会话/冷启动也无法复用 |
| 4 | 导航参数不含兄弟版本映射 | `VideoHubNavGraph.kt:51` | 新页面无从得知 |

## 边界决策

- **不通过导航参数传递映射**（避免 URL 膨胀、避免 `SavedStateHandle` 与缓存双源不一致）。
- 采用**内存 TTL 缓存（主）+ 对端条目双写（辅）**，导航层零改动。
- TTL 取 **10 分钟**：足以覆盖"看到按钮 → 点进去"的用户行为，又不会让版本上下架信息长期失真。

## 涉及文件

| 文件 | 改动 |
| --- | --- |
| `app/src/main/java/com/av123/video/data/crosssite/CrossSiteVersionResolver.kt` | 新增 TTL 缓存；dedup key 去 `currentSiteId` |
| `app/src/main/java/com/av123/video/data/repository/DetailRepository.kt` | 探测成功后双写对端缓存条目 |
| `app/src/main/java/com/av123/video/ui/screens/detail/DetailViewModel.kt` | 命中缓存时跳过 loading 态（可选） |

**不改** `VideoHubNavGraph.kt`。

## 修改要点

### 1. 新增 TTL 结果缓存（`CrossSiteVersionResolver`）

```kotlin
private data class VersionProbeKey(val peerSiteId: String, val videoId: String)

private data class CachedVersionProbe(
    val versions: List<CrossSiteVersion>,
    val expiresAtMs: Long
)

private val versionProbeCache = object : LruCache<VersionProbeKey, CachedVersionProbe>(64) {
    override fun sizeOf(key: VersionProbeKey, value: CachedVersionProbe): Int = 1
}

private const val VERSION_PROBE_TTL_MS = 10 * 60 * 1000L
```

`probePeerVersions` 入口先查：

```kotlin
val key = VersionProbeKey(peerSiteId, videoId)
versionProbeCache.get(key)?.takeIf { it.expiresAtMs > System.currentTimeMillis() }?.let {
    return it.versions
}
// …原探测逻辑…
versionProbeCache.put(key, CachedVersionProbe(result, System.currentTimeMillis() + VERSION_PROBE_TTL_MS))
```

要点：
- key **只用 `(peerSiteId, videoId)`**，不含 `currentSiteId` → 解决断点 2。
- 缓存空结果也要存（`versions = emptyList()`），避免"对端确实没有版本"时反复探测。
- 失败（网络异常）**不缓存**，下次仍可重试。

### 2. dedup key 对齐

`CrossSiteRateLimiter` 的 in-flight key 改为与缓存 key 同构 `(peerSiteId, videoId)`，去掉 `currentSiteId`。这样 A→B 与 B→A 的并发探测会合并为一次请求。

### 3. 对端条目双写（`DetailRepository.kt:199-204`）

探测成功后，除写当前影片外，再写对端：

```kotlin
pageCacheStore.putDetail(siteId = currentSiteId, video = videoWithAlternates)
// 新增：把"当前站点版本"补进对端条目，使对端页面无需再探测
runCatching {
    val peerVideo = pageCacheStore.getDetail(siteId = peerSiteId, videoId = videoId)
        ?: return@runCatching
    val merged = peerVideo.copy(
        alternateVersions = mergeAlternates(
            peerVideo.alternateVersions,
            buildAlternatesFrom(currentSiteId, video)
        )
    )
    pageCacheStore.putDetail(siteId = peerSiteId, video = merged)
}
```

约束：
- 只在**对端条目已存在**时合并（不要凭空造条目，避免污染缓存与封面解析）。
- 合并必须**去重**：同一 `(siteId, code, uncensored)` 只保留一条，且**不要覆盖对端自身解析出的条目**（对端自己的 HTML 更权威）。
- 若 `CrossSiteVersion` 没有稳定的等价判断，用 `(siteId, videoId, code, isUncensored)` 组合键。

### 4. UI 层（可选优化）

`DetailViewModel` 在 `enrichCrossSite` 返回时若命中缓存（可让 resolver 返回一个 `fromCache: Boolean`），则**不进入骨架/loading 态**，避免切换按钮闪烁一次。若不改 resolver 返回值，也可通过"`alternateVersions` 已非空则不显示 loading"实现。

## 受影响测试

| 测试 | 影响 |
| --- | --- |
| `app/src/test/.../DetailCrossSiteEnrichmentTest.kt` | 断言探测的网络调用次数/结果。加 TTL 缓存后**同测试内多次调用会命中缓存**，需在每个用例前清空缓存（提供 `internal fun clearVersionProbeCacheForTest()`） |
| `app/src/test/.../CrossSiteVersionAndActressResolverTest.kt` | 涉及 `resolveVersions` 方向性断言；dedup key 改动后需补 A→B→A 用例 |
| `app/src/test/.../DetailVersionSwitchTest.kt` | 断言 `DetailCacheActionRow(alternateVersions=...)`，双写后条目内容变化 → 需更新期望 |

## 需新增测试

**单元测试**：

1. `CrossSiteVersionProbeCacheTest`（新文件）：
   - 首次探测 → 网络调用 1 次；10 分钟内二次探测 → 调用次数仍为 1
   - 超过 TTL → 重新探测（用可注入 clock）
   - A→B 探测后，B→A 的**同 peer** 探测命中缓存（验证 key 不含 currentSiteId）
   - 空结果也被缓存（连续两次调用只请求一次）
   - 网络异常不写缓存（第二次仍会重试）
2. `DetailRepositoryPeerWriteBackTest`：
   - 对端条目存在 → 合并后 `alternateVersions` 含当前站点版本且无重复
   - 对端条目不存在 → **不创建**新条目
3. `VersionDedupKeyTest`：并发 A→B 与 B→A 只发一次请求（用 `CountDownLatch` 验证）

**仪器测试**：

4. `VersionSwitchNoRefetchTest`：进入 LTX 页（等待切换按钮出现）→ 点"123 有码"→ 用网络拦截器断言**进入 123 页后没有新的 peer 探测请求**，且切换按钮在 300ms 内可见。

## 验收命令

```bash
./gradlew :app:testDebugUnitTest --tests "*VersionProbe*" --tests "*CrossSiteVersion*" --tests "*DetailCrossSite*"
```

## 风险

- **缓存过期与版本上下架**：TTL 10 分钟内对端若下架该版本，按钮仍会显示，点击后播放失败。可接受（失败会走既有错误态与重试）。
- **双写污染**：若合并逻辑把对端自身的 `alternateVersions` 覆盖掉，会导致对端页面丢失自己的有码/无码选项。必须**只追加、不覆盖**，且按组合键去重。
- **内存缓存不跨进程**：冷启动后仍需一次探测，这符合预期（断点 3 的双写只在条目已存在时生效）。
- `LruCache` 需 `android.util.LruCache`（Android 依赖），若该 resolver 位于纯 JVM 测试路径，改用 `LinkedHashMap` + 手动淘汰，避免单测需要 Robolectric。

## 前置依赖

**必须**在 `06-player-lifecycle.md` 之后（共用 `DetailViewModel.kt`）。
