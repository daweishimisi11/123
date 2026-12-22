# 首次请求数据复用与跨站请求治理实施方案（v1.8.6）

> 适用版本：`v1.8.6`（拟）  
> 关联审计：[跨站抓取重复请求深度排查报告](../../audits/v1.8.6-request-audit/request-redundancy-audit.md)  
> 关联规范：[仓库协作与提交规范](../../../AGENTS.md)、[大文件拆分最终实施方案](../../audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md)  
> 状态：**已实施完成（`v1.9.0`）**（同意顺带拆分 `DetailRepository.kt`；「切换 123」不要求零请求，不提前预取完整 `123` 详情、不增加写放大）；阶段 0 文档归档 `516bdac`、阶段 1 纯拆分 `abb83f2`、阶段 2 P0 `8d74beb`、阶段 3 P1 `aacda5c`、阶段 4 P2 `8feaff1`
>
> 评审遗留修正确认：
> 1. **限流双轨过渡**：P0-1 不直接去掉 `CrossSiteRateLimiter.dedup` 的限速语义（存量调用点 `CrossSiteActressResolver.kt:195/344`、`DetailRepository.kt:780/818` 在 P1/P2 完成前仍依赖它），新增无许可的 `singleFlight`（或 `dedupUnpaced`）给新链路使用，迁移路径外层用 `singleFlight`、内部每次实际 HTTP 请求用 `pace`，避免与内部 `pace` 嵌套死锁；P1 存量收口后再统一切换并移除旧 `dedup`。
> 2. **搜索兜底不降级完整提示**：搜索兜底只写 `hasDetailFields = false` 的部分提示（`peerVideoId` + `peerDetailPath`），写前若同编号已有未过期完整 `hit`，保留原 `hasDetailFields = true` 与完整字段，不得降级，仅补全空缺字段。
> 3. **本地缓存写回完整提示填全字段**：从本地 `123` 缓存写回 `hit` 提示时，同步填全 `peerVideoId`、`peerDetailPath`、`peerCode`、`alternateVersionsJson`（从缓存 `Video` 提取）。

---

## 0. 目标与非目标

### 目标

1. **首次请求拿全数据**：`LTX` 列表/频道/搜索/相关推荐首次探测同编号 `123` 详情页时，除封面外同时保留简介、「发布日期」、版本链接（含 `123` 侧其它版本）与规范 slug，写入本地轻量提示缓存。
2. **详情页不再重复请求 `123`**：进入 `LTX` 详情页时，「切换 123」版本标签、简介、发布日期直接从本地提示缓存拼装，**详情阶段对 `123` 的页面请求降为 0**（提示未命中/过期/仅含搜索卡片部分信息时才按需回退网络）。
3. **消除详情页内部重复**：版本探测与简介补全合并为同一条「对端详情」单飞链路；探测统一只抓主页面（`fetchVideoDetailMainOnly`），日文页改为切到对端页后按需懒拉。
4. **已知无匹配不重复探测**：封面探测确认「无同编号」时写入负向提示，详情页的版本探测与简介补全直接跳过。
5. **限流按实际 HTTP 请求生效**：探测循环内的每次页面抓取都经过令牌间隔与并发上限，避免单次探测内部连续突发。
6. **同构问题顺带治理**（P2）：创作者页多入口重复抓取、按编号反查创作者、相关推荐封面批量探测上限、创作者负缓存持久化等。

### 非目标

- 不改变 `123` / `LTX` 详情页主内容（播放地址、选集、标题、相关推荐）的正常抓取流程。
- 不引入服务端或代理；不改变站点配置读取方式（仍从 `SiteRegistry` 动态读取，不硬编码域名/路径）。
- 不重做封面展示、封面清晰度升级、手动固定封面逻辑（提示缓存只读不覆盖 `manual_covers` 优先级）。
- 不把 `123` 完整详情 JSON 提前灌入 `page_cache` 供所有列表卡片使用（避免写放大，详见 1.2 方案取舍）。
- 不在本轮做全库缓存清理或强制刷新历史缓存。
- 大文件拆分须经用户确认后按「纯拆分提交 + 功能提交」两笔执行（见第 6 节）。

---

## 1. 已确认事实与设计取舍

### 1.1 已确认事实（基于 `7b43155`）

- `CrossSiteCoverResolver.probeAndCache` 已经用 `parseDetailDocument` 解析出完整 `Video`，只保留了 `coverUrl`（`CrossSiteCoverResolver.kt:628-655`）；但其搜索兜底 `probeSearchFallback`（`771-808`）只解析搜索列表页卡片，从未抓取详情页；且 `resolveCover` 命中 `manual_covers`、`cover_mappings` 正缓存、`isCoverResolvedFromPeer` 或 `local123CoverLookup` 时会提前返回，不走 `probeAndCache`。
- `LTX` 详情页 `needsPeerDetail` 几乎恒为 true：`LtxJavParsers.parseVideoDetail` 不填 `synopsis`（`LtxJavParsers.kt:616-637`、`DetailRepository.kt:1001-1003`）。
- `JsoupVideoDataSource.fetchVideoDetail` 与 `LtxJavVideoDataSource.fetchVideoDetail` 都固定并发抓主/日文两页；两者均已提供 `fetchVideoDetailMainOnly`（`JsoupVideoDataSource.kt:348-354`、`LtxJavVideoDataSource.kt:273-299`）。
- 版本探测与简介补全的 `dedup` key 不同且不共享结果，命中后各自调用 `persistProbedPeerDetail`；两者都不读 `cover_mappings` 负缓存，版本探测不读 `pageCacheStore`。
- `CrossSiteRateLimiter.dedup` 对整个探测任务只取一次令牌与许可（`CrossSiteRateLimiter.kt:34-79`），探测内部循环请求不受 350ms 间隔约束。
- `VideoHubApp` 中三个 resolver 已共用同一个 `CrossSiteRateLimiter` 实例；`PageCacheStore` 已提供 `putDetail/getDetail` 与 200 条详情裁剪；`CacheManager.clear(CacheKind.PAGE)` 当前仅清空 `pageCacheStore`，未清理 `cover_mappings`。
- 现有测试约束：`VersionSwitchNoRefetchTest`（切到 `123` 不二次探测）、`DetailCrossSiteEnrichmentTest`、`DetailRelatedCoverEnrichmentTest`、`CrossSiteCoverResolverTest`、`CrossSiteVersionAndActressResolverTest`、`CrossSiteRateLimiterTest`、`CacheManagerClearRouteTest`、`VideoHubDatabaseMigrationTest` 等。

### 1.2 为什么新建轻量提示表，而不是把完整详情写进 `page_cache`

| 方案 | 优点 | 缺点 | 结论 |
| --- | --- | --- | --- |
| A. 封面探测命中时直接 `pageCacheStore.putDetail` 完整 `123` 详情 | 复用现有表；切到 `123` 详情页可直接热缓存 | 列表页一次最多探测 32 条（相关推荐 30 条），每条写完整详情 JSON（含选集/信息行/相关推荐）→ 写放大明显；`page_cache` 详情上限 200 条会互相淘汰；列表探测多数是用户不会打开的条目 | 不采用 |
| B. 新建轻量表 `peer_video_hints` 存精简字段 | 每行几百字节；正/负结果统一；版本与简介共享；TTL 独立可控 | 需新增表与迁移（DB v16）；切到 `123` 详情页首次仍需按正常流程抓 1 次主页面 | **采用** |

> 切到 `123` 详情页的体验（已确认）：版本标签与当前 `LTX` 页信息已由提示表支撑；点击切换后按正常详情流程抓取 `123` 主页面（1 次），封面命中 `cover_mappings` 不重复探测。**不提前预取完整 `123` 详情，也不在列表/详情探测阶段写 `page_cache` 完整详情，避免写放大**；这是用户主动打开对端页，1 次主页面请求可接受，且比现状（提前抓主 + 日文两页且可能白抓）更省。

### 1.3 提示表的正/负语义

- **hit（`hasDetailFields = true`）**：已成功解析对端主页面。`synopsis` / `releaseDate` 为空表示页面本身没有该字段，视为权威结果，详情页**不再回退网络重抓**，直到过期。
- **hit（`hasDetailFields = false`，仅搜索兜底卡片命中时）**：已知 `peerVideoId` / `peerDetailPath`，可直接构造「切换 123」主链接；但简介、发布日期与对端 `alternateVersions` 尚未抓过详情，进入详情页后按 `peerDetailPath` 抓 1 次主页面补齐并升级为 `hasDetailFields = true`（列表阶段不提前预取）。
- **miss**：候选 slug 全部明确 404/410，且搜索兜底确认无匹配（瞬时网络错误及 200 解析失败返回 `null` 均不写）。有效期内详情页的版本探测与简介补全直接跳过。
- 过期后重新探测；`cover_mappings` 正/负 TTL 与提示 TTL 对齐（正向 30 天 / 负向 12 小时），减少两套缓存不一致。

---

## 2. 实施阶段总览

| 顺序 | 权重 | 阶段 | 核心内容 | 依赖 |
| --- | --- | --- | --- | --- |
| **P0-1** | 最高 | 数据模型与限流基础 | 1) DB v15 → v16 新增 `peer_video_hints` 表、DAO、迁移、schema 导出、缓存清理/备份核对；2) `CrossSiteRateLimiter` 保留带许可的 `dedup`（兼容未迁移链路），同时新增无许可的 `singleFlight` 与每请求 `pace`（P0 协调器与封面探测外层改用 `singleFlight` + 内部 `pace`，避免嵌套死锁或影响存量限速） | 无 |
| **P0-2** | 最高 | 探测端落盘 | `CrossSiteCoverResolver` 命中/确认未命中时写提示；抽出可复用的解析写入方法；搜索兜底命中写 `hasDetailFields = false` 部分提示；内部抓取切 `pace` | P0-1 |
| **P0-3** | 最高 | 详情页消费 | `DetailCrossSiteEnricher`（从 `DetailRepository` 拆出）与 `CrossSiteVersionResolver` 优先读提示/本地详情缓存；统一单飞协调器 `PeerDetailFetchCoordinator`；探测改主页面 | P0-2 |
| **P1-1** | 高 | 相关推荐上限 | `enrichRelatedCovers` 按可见页懒补全（初始 `visibleRelatedCount` 条，展开时追加补全） | P0 |
| **P1-2** | 高 | 存量探测限流收口 | 将 `CrossSiteActressResolver` 等存量探测链路及预算口径全面接入 `pace` | P0-1 |
| **P2** | 中 | 创作者链路治理 | 统一创作者页缓存/单飞加载器；按编号反查复用提示；负缓存持久化；对端详情创作者 chips 回填映射 | P0/P1 |
| **收尾** | — | 测试与文档 | 单测、迁移测试、编译/lint、Changelog/README、提交拆分 | 全部 |

---

## 3. P0：首次探测数据落盘与详情复用

### 3.1 数据模型（DB v16）

新增实体 `PeerVideoHintEntity`（放在 `data/db/Entities.kt`，DAO 放 `data/db/Daos.kt`）：

```kotlin
@Entity(
    tableName = "peer_video_hints",
    primaryKeys = ["normalizedCode", "peerSiteId"],
    indices = [Index(value = ["peerSiteId", "peerVideoId"])]
)
data class PeerVideoHintEntity(
    val normalizedCode: String,            // 归一化编号（与 cover_mappings 同口径）
    val peerSiteId: String,                // 对端站点（123 或 LTX）
    val status: String,                    // "hit" / "miss"
    val hasDetailFields: Boolean = true,   // true=已解析对端主页面（synopsis/日期/alternateVersions 权威）；false=仅搜索卡片命中
    val peerVideoId: String = "",          // 对端规范 slug（如 ipx-589）
    val peerDetailPath: String = "",       // 对端主页面相对路径（如 /cn/v/ipx-589）
    val peerCode: String = "",             // 对端解析出的编号
    val synopsis: String = "",             // 简介
    val releaseDateLabel: String = "",     // 「发布日期」行 label
    val releaseDateValue: String = "",     // 「发布日期」行 value
    val alternateVersionsJson: String = "", // 对端 Video.alternateVersions（List<VideoVersionLink>，已确认 @Serializable）
    val sourceSiteId: String = "",         // 触发探测的来源站点（仅跨站探测且 != peerSiteId 时写入，如 LTX）
    val sourceVideoId: String = "",        // 来源条目 id（用于反向生成版本链接）
    val sourceDetailPath: String = "",     // 来源条目 detailPath
    val expiresAt: Long = 0L,
    val updatedAt: Long = 0L
)
```

- 迁移：`VideoHubDatabase` 版本 `15 → 16`，新增 `MIGRATION_15_16`（`CREATE TABLE IF NOT EXISTS peer_video_hints (...)` 与 `CREATE INDEX IF NOT EXISTS index_peer_video_hints_peerSiteId_peerVideoId ...`），在 `VideoHubDatabase.create(...)` 的 `.addMigrations(...)` 注册；同步导出 `app/schemas/com.av123.video.data.db.VideoHubDatabase/16.json`（参照 `a73178b` 的 v15 导出）。
- DAO：`get(normalizedCode, peerSiteId)`、`getByPeerVideoId(peerSiteId, peerVideoId)`、`getBatch(codes, peerSiteId)`、`upsert`、`deleteExpired(nowMs)`、`clear()`。
- 清理与备份核对：
  - `CacheManager` 构造新增可空参数 `private val peerVideoHintDao: PeerVideoHintDao? = null`（或可空回调 `private val onClearPageHints: (suspend () -> Unit)? = null`），在 `VideoHubApp` 接线；清理 `CacheKind.PAGE` 时同步执行清空（注：现行 `CacheManager` 未清理 `cover_mappings`，本表作为页面衍生提示随页面缓存一起清空）。同时抽纯函数 `internal suspend fun clearPagePartition(pageCacheStore: PageCacheStore, onClearPageHints: (suspend () -> Unit)? = null)` 供纯 JVM 单测验证，或在 `androidTest` 覆盖完整 `CacheManager.clear`；
  - `BackupRepository` 不纳入提示表（与 `cover_mappings` 同为可重建缓存，不进入备份）；
  - `prune` 策略：在冷启动初始化或按时间节流（如距上次清理 ≥ 12 小时）执行一次 `deleteExpired(now)`，避免列表每批 `upsert` 都触发全表 `DELETE`。

### 3.2 探测端改造：`CrossSiteCoverResolver`

目标：一次探测同时完成「封面映射」与「提示落盘」，且保留原有封面优先级、手动封面、外部兜底逻辑不变。

1. 抽取 `PeerDetailProbeResult`（内部数据类）：
   ```kotlin
   private data class PeerDetailProbeResult(
       val coverUrl: String,
       val parsedVideo: Video?,      // parseDetailDocument 的完整结果
       val detailPath: String,
       val candidateSlug: String
   )
   ```
2. `probeAndCache`（`CrossSiteCoverResolver.kt:572-701`）与 `probeCanonical123AvCover`（`500-570`）复用同一段「请求候选页 → 解析」逻辑（内部每次 HTTP 调用经 `rateLimiter.pace`），并按来源站点与命中方式区分提示写入：
   - **候选页 200 且 `parseDetailDocument` 返回非空 `parsed`（含封面为空的情况）**：
     - 封面非空时写 `cover_mappings` 正映射（现状不变）；封面为空时仍走既有 `sawDefinitiveMiss = true` 的外部兜底/封面负缓存逻辑（不把无封面当有封面）。
     - **均写入 `peer_video_hints` 正向完整提示（`status = "hit"`, `hasDetailFields = true`）**：
       - `peerVideoId = candidateSlug`（或 `parsed.id`）、`peerDetailPath = "$localePrefix/$videoSeg/$candidateSlug"`、`peerCode = parsed.code`；
       - `synopsis = parsed.synopsis`、`releaseDate` 取 `parsed.infoRows.firstOrNull(::isReleaseDateInfoRow)`；
       - `alternateVersionsJson = AppJson.encodeToString(ListSerializer(VideoVersionLink.serializer()), parsed.alternateVersions)`；
       - **来源字段守卫**：仅当 `video.siteId == LTXJAV_SITE_ID`（即跨站来源，排除 `probeCanonical123AvCover` 的同站 `123av` 衍生版）时写入 `sourceSiteId = video.siteId`、`sourceVideoId = video.id`、`sourceDetailPath = video.detailPath`，否则来源字段留空；
       - `expiresAt = now + POSITIVE_CACHE_TTL_MS`。
   - **候选页 200 但 `parseDetailDocument` 返回 `null`（页面结构异常/解析失败）**：
     - **不写 `hit` 也不写 `miss` 提示**，交由详情页兜底重试。
   - **搜索兜底 `probeSearchFallback` 命中（`678-681` 行）**：
     - 现行 `probeSearchFallback` 只解析搜索列表卡片，拿不到 `synopsis` / `releaseDate` / `alternateVersions`。
     - 遵守「不提前预取完整 `123` 详情、不增加写放大」约束：**列表阶段不额外发详情页请求**，写 `status = "hit", hasDetailFields = false, peerVideoId = searchCover.videoId, peerDetailPath = "$localePrefix/$videoSeg/${searchCover.videoId}"`（以及来源字段守卫），留待用户真正打开详情页时再按 `peerDetailPath` 抓 1 次主页面补齐并升级为 `hasDetailFields = true`。
     - **降级覆盖防护**：若同一轮探测前面已有候选返回 200 且解析出完整详情（仅因封面为空才继续走 `probeSearchFallback`，此时已写入 `hasDetailFields = true` 的完整提示），写部分提示前必须先查提示表：**已有未过期的 `hasDetailFields = true` 完整提示时，保留原 `synopsis` / 发布日期 / `alternateVersionsJson` 与 `hasDetailFields = true` 不降级覆盖**（仅在原 `peerVideoId`/`peerDetailPath` 为空时补全）。
   - **全部候选明确 404/410 且搜索兜底确认无匹配（`sawDefinitiveMiss && !sawTransientError` 且未在任意候选遇到 200）**：
     - 写 `status = "miss"` 提示，`expiresAt = now + NEGATIVE_CACHE_TTL_MS`。
   - **瞬时错误/超时**：不写提示（允许下次重试），与现有负缓存语义一致。
   - **提前命中路径说明**：当列表阶段因 `manual_covers`、`cover_mappings` 正缓存、`isCoverResolvedFromPeer` 或 `local123CoverLookup` 提前返回而未进 `probeAndCache` 时，提示表暂无条目，首次进详情页将由 3.3/3.4 兜底抓 1 次主页面并补写提示，属预期降级。
   - **在飞竞态说明**：列表封面探测外层改用 `rateLimiter.singleFlight`（key 仍为 `cover:...`），若用户在列表封面探测尚在飞的极短窗口内立即点进同一视频详情，详情协调器与列表探测可能各自请求一次同一 `123` 页；概率极低，本轮接受，暂不跨链路强耦合锁。
3. 新增构造参数 `peerVideoHintDao: PeerVideoHintDao? = null`（可空，保持现有纯 JVM 单测零改动兼容），在 `VideoHubApp` 注入 `database.peerVideoHintDao()`。
4. 写入失败只记录不抛错（`runCatchingCancellable`），不影响封面主流程。
5. 可选（与 P2-4 合并）：解析出 `parsed.infoRows` 中的创作者 chips 时，回填 `actress_mappings` 的 `site123avPath`（见 5.4），作为独立小步避免 P0 复杂化。

### 3.3 详情页消费：`DetailCrossSiteEnricher.resolvePeerDetailForLtx`

改造原 `DetailRepository.kt:1009-1063`（拆出至 `DetailCrossSiteEnricher`，见 6.2）：

1. 读取顺序：
   1. 查 `peerVideoHintDao.get(normalizedCode, DEFAULT_SITE_ID)`（`normalizedCode = VideoCodeNormalizer.normalizeCode(video.id.ifBlank { video.code })`）：
      - 未过期且 `status == "hit" && hasDetailFields`：直接返回 `PeerDetailEnrichment(synopsis, releaseDateRow)`；**无论字段是否为空都直接返回**（空值代表页面本身无该字段，不再回退网络）。
      - 未过期且 `status == "miss"`：返回 `null`（跳过网络探测）。
      - 未过期且 `status == "hit" && !hasDetailFields`（仅有搜索卡片命中的 `peerDetailPath`）：直接把 `hint.peerVideoId` / `hint.peerDetailPath` 作为唯一目标交由协调器抓 1 次主页面并升级为 `hasDetailFields = true`，跳过盲猜候选循环。
   2. 提示缺失/过期：沿用现有 `pageCacheStore.getDetail(candidateSlug, DEFAULT_SITE_ID)` 查找，但两项改进：
      - **放宽 locale 限制**：`synopsis` 与「发布日期」行与语种无关，任何语种缓存条目都可提取；仅在需要日文标题/创作者日文名时区分 locale（修正 R-12）；
      - **空字段视为权威结果**：只要本地 `page_cache` 已命中该候选 `123` 详情，即使提取到的 `synopsis` 与发布日期均为空（`fromCache.isEmpty`），也视为已权威确认无该字段，直接写回完整的 `hit`（`hasDetailFields = true`）提示并返回 `null`，不再继续向后续候选发起网络请求；写入时须从缓存的 `Video` 同步填入 `peerVideoId`（`cached.id.ifBlank { candidateSlug }`）、`peerDetailPath`、`peerCode`、`alternateVersionsJson`（以及符合条件的来源字段），避免后续版本解析拿不到 `alternateVersions` 扩展链接。
   3. 仍未命中：通过统一协调器 `PeerDetailFetchCoordinator`（见 3.4）抓 `peerSite.fetchVideoDetailMainOnly(...)`（只抓主页面），成功后：
      - 由协调器写 `peer_video_hints` 正向完整提示（`hasDetailFields = true`）；
      - 仅在「提示缺失/过期或 `hasDetailFields == false`」的兜底路径由协调器单飞块内部统一触发一次 `persistProbedPeerDetail` 写回 `123` 详情缓存；提示 `hit(hasDetailFields=true)` 命中路径不写完整 `123` 详情缓存。
2. 去重：与版本探测共用 `PeerDetailFetchCoordinator` 单飞入口（见 3.4），不再各自使用 `synopsis:...` / `version:...` 两套 key。
3. 失败/瞬时错误：沿用现有 `runCatchingCancellable` 静默降级；不写负向提示。

### 3.4 版本解析复用与统一单飞：`CrossSiteVersionResolver` + `PeerDetailFetchCoordinator`

目标：`LTX` 详情页的「切换 123」标签不再发起网络请求；切到 `123` 页后反向版本标签同样复用提示；两者必须走同一网络兜底链路时仅发 1 轮主页面请求、仅写回 1 次。

1. 注入只读/协同能力（避免 `data/crosssite` 直接依赖 Room 实体，保持单测兼容；两个提示查询语义独立拆分）：
   ```kotlin
   class CrossSiteVersionResolver(
       ...,
       private val lookupHintByCode: (suspend (normalizedCode: String, peerSiteId: String) -> PeerVideoHint?)? = null,
       private val lookupHintByPeerVideoId: (suspend (peerSiteId: String, peerVideoId: String) -> PeerVideoHint?)? = null,
       private val cachedPeerDetailLookup: (suspend (siteId: String, videoId: String) -> Video?)? = null,
       private val peerDetailCoordinator: PeerDetailFetchCoordinator? = null,
       private val onPeerDetailFetched: (suspend (VideoDetail) -> Unit)? = null
   )
   ```
   - `PeerVideoHint` 为纯领域轻量模型（由 DAO 实体映射）。
   - `VideoHubApp` 中接线：`lookupHintByCode` 调 `peerVideoHintDao.get(normalizedCode, peerSiteId)`；`lookupHintByPeerVideoId` 调 `peerVideoHintDao.getByPeerVideoId(peerSiteId, peerVideoId)`；`cachedPeerDetailLookup` 查 `pageCacheStore.getDetail(videoId, siteId)?.first?.video`。
2. **统一单飞协调器 `PeerDetailFetchCoordinator`**（`data/crosssite/PeerDetailFetchCoordinator.kt`）：
   - 单飞粒度：按 **`peer-detail:{peerSiteId}:{normalizedCode}`** 对整次「候选序列 `fetchVideoDetailMainOnly`（若入参提供已知 `preferredDetailPath` 如来自 `hasDetailFields = false` 的提示，则优先直接抓该路径）+ 搜索兜底（命中后再抓 1 次主页面或提取链接）+ 写入 `peer_video_hints` + **在单飞块内部统一触发一次** `persistProbedPeerDetail` 回调」做单飞合并（使用 `CrossSiteRateLimiter.singleFlight`），内部每次 HTTP 请求经 `rateLimiter.pace` 限速；
   - **单次写回保证**：由调用方（`DetailCrossSiteEnricher` / `VideoHubApp` 装配层）向协调器传入持久化回调 `onPersistProbedPeerDetail: (suspend (sourceVideo: Video, peerDetail: VideoDetail) -> Unit)?`，且该回调只在 `dedup` 协程体内部命中后执行一次；并发等待方直接消费返回的 `PeerProbeOutcome(detail, versions, hint)`，不再重复触发写回，彻底避免两路各自写库。
3. `CrossSiteVersionResolver.resolveVersions` 本地解析顺序：
   - **正向（`LTX → 123`）**：
     1. 查 `lookupHintByCode(normalizedCode, DEFAULT_SITE_ID)`：
        - 未过期 `hit`：构造主链接 `VideoVersionLink(videoId = hint.peerVideoId, label = inferVersionLabel(DEFAULT_SITE_ID, hint.peerVideoId, hint.peerCode), path = hint.peerDetailPath, siteId = DEFAULT_SITE_ID)`；若 `hasDetailFields` 为 true，解码 `hint.alternateVersionsJson` 按现有逻辑补 extras（保留 `probePeerVersionsUncached` 第 281-292 行相同口径）；写入 `versionProbeCache`（TTL 仍 10 分钟）；**不发起网络**。
        - 未过期 `miss`：返回空版本列表并写 `versionProbeCache`；**不发起网络**。
     2. 提示缺失/过期：按 `candidatePeerSlugs` 查 `cachedPeerDetailLookup(DEFAULT_SITE_ID, slug)`，命中直接提取主链接 + `alternateVersions`，不发起网络（并可顺带补写提示）。
   - **反向（`123 → LTX`）**：
     1. 先查 `pageCacheStore` 本地 `123` 详情自带的 `alternateVersions`（原有路径）；
     2. 查 `lookupHintByCode(normalizedCode, DEFAULT_SITE_ID)`，未命中再查 `lookupHintByPeerVideoId(DEFAULT_SITE_ID, current123Slug)`：若存在未过期记录且 **`hint.sourceSiteId == LTXJAV_SITE_ID && hint.sourceVideoId.isNotBlank()`**，直接构造 `LTX` 反向链接，零网络（即使当前是从 `123` 无码衍生版进入，只要 `normalizedCode` 一致也能命中）；
     3. 也可查 `lookupHintByCode(normalizedCode, LTXJAV_SITE_ID)`（若此前已有 `123 → LTX` 探测结果），命中直接返回、`miss` 直接跳过。
   - **网络兜底**：提示与本地缓存都缺失时，委托 `PeerDetailFetchCoordinator`（未注入协调器时兼容保留单测内置回调逻辑，但同样改调 `fetchVideoDetailMainOnly`）。
4. 对端 `LTX` 探测（当前站点为 `123`）同样走 `fetchVideoDetailMainOnly` + 提示缓存；切到 `LTX` 页后日文标题由 `ensureLocaleTitle("ja")` 按需懒拉（`DetailViewModel.kt:660-697`、`DetailScreen` 标题菜单触发），创作者日文名由创作者页/详情缓存补全链路处理。

### 3.5 探测结果写入 `persistProbedPeerDetail` 的兼容

- 主页面单抓得到的 `VideoDetail` 不含日文标题与创作者日文名：
  - 切换对端页首次展示可能缺日文标题/创作者日文名，属可接受降级；
  - **不做后台预取**：探测阶段不抓日文页、不额外写入 `page_cache`；用户真正打开对端页后沿用现有按需入口 `ensureLocaleTitle("ja")`（`DetailViewModel.kt:660-697`）或对端页正常详情流程中已有的条件日文补全（`DetailRepository.kt:1201-1208`），不新增写放大。
- `persistProbedPeerDetail` 保持现有合并策略（保留已有 `alternateVersions` 顺序、更优封面、本地头像/日文名、回链）；其入参 `peerDetail` 来自主页面单抓。

### 3.6 切到 `123` / `LTX` 对端页的行为核对

| 场景 | 改造前 | 改造后 |
| --- | --- | --- |
| `LTX` 详情页首屏（列表直连探测命中 `123`） | 详情阶段 4 个 `123` 请求 | **0 个**（提示命中）；切到 `123` 页按正常详情流程 1 次主页面 |
| `LTX` 详情页首屏（列表走搜索兜底命中 `123`） | 详情阶段 4 个 `123` 请求 | 0~**1 个**（版本标签已零网络就位；详情按 `peerDetailPath` 抓 1 次主页面补齐简介/日期并升级提示） |
| `LTX` 详情页首屏（`123` 无同编号） | 详情阶段多候选×2 + 搜索 | **0 个**（负向提示跳过） |
| `LTX` 详情页「切换 123」标签 | 来自版本探测网络结果 | 来自提示（`peerVideoId` + `alternateVersions`），无网络 |
| 切到 `123` 详情页 | 命中 `persistProbedPeerDetail` 热缓存，0 网络 | 首次按正常详情流程抓主页面（1 次；缺日文名时沿用现有条件日文页补全），不提前预取完整详情、不写 `page_cache` 完整详情；封面命中 `cover_mappings` |
| 列表未进探测（如手动封面/旧封面缓存命中）或深链进入 | 详情阶段双并发探测（约 4 请求） | 仅按需兜底抓 **1 次**主页面（版本与简介单飞共享），写提示后后续零请求 |

---

## 4. P0/P1：限流下沉每请求与相关推荐懒补全

### 4.1 限流粒度改为「每实际 HTTP 请求」（P0-1 新增 `singleFlight`/`pace`，P1-2 存量收口后下线旧 `dedup`）

现状问题见审计 R-06：`dedup` 对整个探测任务只取一次令牌/许可，内部循环请求连续发出；且外层持有许可时内部再申请许可会死锁。同时需要注意，当前还有未迁移的存量调用点（`CrossSiteActressResolver.kt:195, 344` 与 `DetailRepository.kt:780, 818`）依赖 `dedup` 的外层许可与令牌限速。若 P0-1 直接全局去掉 `dedup` 的 `runWithPermit`，这些存量链路在 P1-2/P2 完成前会完全失去限流。

因此采用**平滑双轨迁移**（修改 `CrossSiteRateLimiter.kt`）：

```kotlin
/** 仅做并发单飞合并（保留 scope.launch 与 inFlight 清理语义），不占并发许可、不取令牌；供内部已接 pace 的迁移路径使用 */
suspend fun <T> singleFlight(key: String, block: suspend () -> T): T { /* 现有 scope.launch + inFlight 合并逻辑，不包 runWithPermit */ }

/** 每次实际网络抓取调用：并发许可 + 最小间隔令牌 */
suspend fun <T> pace(block: suspend () -> T): T = semaphore.withPermit {
    awaitToken()
    block()
}

/** 过渡保留（单飞 + 许可/令牌）：仅限未接入 pace 的存量链路使用；P1-2/P2 全部迁移完成后移除或转为 singleFlight 别名 */
suspend fun <T> dedup(key: String, block: suspend () -> T): T = singleFlight(key) { pace(block) }
```

实施要点：

1. **红线约束：已迁移路径外层一律使用 `rateLimiter.singleFlight`，内部每次实际 HTTP 抓取调用 `rateLimiter.pace { ... }`**，严禁在带许可的旧 `dedup` 内部再调 `pace`（避免嵌套许可死锁）：
   - **P0 阶段**：`CrossSiteCoverResolver`（外层 `singleFlight`，内部 `httpFetcher(detailUrl)` / `httpFetcher(searchUrl)` 调 `pace`；注：`hornyjavCoverFetcher.fetch` 属外部图床，不混入 `123`/`LTX` 限流 `pace`）与 `PeerDetailFetchCoordinator` / `CrossSiteVersionResolver`（外层 `singleFlight`，每个候选的 `fetchVideoDetailMainOnly` 与搜索请求调 `pace`）；
   - **P1/P2 阶段**：`CrossSiteActressResolver`（`probeLtxIdol` 的 `searchIdols`/创作者加载、`probe123AvActress` 的 `fetchActressSearch`/创作者加载、`lookupPeerActressesByVideoCode`、`resolveMissing123AvatarFromKnownPeerPath`）以及 `DetailRepository` / `FeedRepository` / `FollowedViewModel` / `CategoryRepository` 中创作者页补全抓取（外层切 `singleFlight` 或交 `ActressPageLoader`，内部抓取调 `pace`）。
2. 待 `CrossSiteActressResolver` 与 `DetailRepository` 的存量 `dedup` 调用点全部迁移至 `singleFlight` + `pace` 后，再清理旧 `dedup` 的外层 `pace` 包装（或统一命名为 `singleFlight`）。
3. 保留 `runWithPermit` 作为 `pace` 的别名或内部过渡实现，全量替换后清理。
4. 单测验证：一次探测内部连续 3 个请求的时间戳间隔 ≥ `minIntervalMs`；并发任务总数不超过 `maxConcurrency`；`singleFlight` + `pace` 无嵌套许可死锁；`scope` 已取消时 `singleFlight` / `dedup` 仍快速抛出 `CancellationException`（`CrossSiteRateLimiterTest` 扩展）。
5. 预算口径（R-16）：`ACTRESS_PROBE_REQUEST_BUDGET` 改为按实际 HTTP 抓取次数扣减（在 `pace` 调用点扣减；对仅需单语资料的创作者核验/头像补全优先提供单页面抓取或在预算处按实际 HTTP 数记账）。

### 4.2 相关推荐封面按可见页懒补全（P1-1）

- `DetailRepository.enrichRelatedCovers(related, maxCount = Int.MAX_VALUE, onProgress)` 增加 `maxCount` 参数（默认值保持现有行为以兼容 `DetailRelatedCoverEnrichmentTest`）。
- `DetailViewModel` 改造（`DetailViewModel.kt:811, 1094-1109, 1156-1164`）：
  - `scheduleRelatedCoverEnrichment(related)` 显式传入 `maxCount = visibleRelatedCount.coerceAtLeast(DetailRepository.RELATED_PAGE_SIZE)`（首次为 6；若静默刷新或 WebView 回调时用户已展开更多，则覆盖已展开条数）；
  - `loadMoreRelated()` 展开更多后，对 `allRelated.take(visibleRelatedCount)` 触发一次 `scheduleRelatedCoverEnrichment`（已命中 `cover_mappings` 的前序条目零网络跳过，避免连续点击「加载更多」时 `relatedEnrichJob?.cancel()` 取消上一批未完成条目）；
  - 后台已取消的 job 不影响已入队单飞任务（与现有 `CrossSiteRateLimiter` 单飞语义一致）。
- 列表页上限评估：`LIST_COVER_ENRICH_CAP=32`（`CategoryRepository.kt:1611`）、搜索 24、关注 `COVER_ENRICH_CAP`，建议后续结合滚动可见性改为首屏优先（本轮仅记录，不强制改动，避免影响列表滑动体验）。

---

## 5. P2：创作者链路同构治理

### 5.1 统一创作者页加载器

新增 `ActressPageLoader`（建议放 `data/crosssite/ActressPageLoader.kt`，注入 `siteProvider`、`pageCacheStore`、`rateLimiter`）：

```kotlin
class ActressPageLoader(
    private val siteProvider: (siteId: String) -> VideoSite,
    private val pageCacheStore: PageCacheStore,
    private val rateLimiter: CrossSiteRateLimiter,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    /** 先读频道页缓存（TTL 内）→ 单飞 → pace 抓取 → 写回 pageCacheStore */
    suspend fun load(
        siteId: String,
        path: String,
        label: String,
        name: String,
        maxCacheAgeMs: Long = LIST_STALE_MS
    ): CategoryPage?
}
```

替换点：

| 位置 | 现状 | 改造后 |
| --- | --- | --- |
| `DetailRepository.kt:770-789`（`LTX` 详情页取创作者日文名） | 直接 `fetchByPath`，2 请求，不落缓存 | 走 `ActressPageLoader.load`，落缓存、单飞、限速 |
| `FeedRepository.kt:490-498`（首页 Top Idols） | 直接 `fetchByPath`，无 dedup、不落缓存 | 同上 |
| `FollowedViewModel.kt:535-540`（已关注页头像升级） | 直接 `fetchByPath`，无 dedup、不落缓存 | 同上 |
| `CategoryRepository.kt:1062-1083`（频道页创作者补全） | 直接 `fetchByPath`，会写缓存但无 dedup | 同上 |
| `CrossSiteActressResolver.kt:565-605`（`LTX` 候选核验） | `fetchByPath` 2 请求，不落缓存 | 同上（优先读缓存） |
| `CrossSiteActressResolver.kt:696-740`（`123` 候选核验） | `fetchByPath("/ja/actresses/slug")`，不落缓存 | 同上 |
| `CrossSiteActressResolver.kt:185-219`（已知对端路径补头像） | 抓 `/ja/actresses/slug`，不落缓存，负缓存仅内存 | 同上 + 负结果持久化 |
| `CrossSiteActressResolver.kt:1048-1075`（`fetchPeerActressProfile`） | 先 ja 再 cn，cn 又带 ja 双抓，最坏 3 请求 | 走加载器；回退只抓主页面 |
| `DetailRepository.kt:807-830`（`123` 详情页头像补全） | `fetchByPath("/cn/actresses/slug")` 主+日文 2 请求 | 走加载器，缓存共享 |

注意：`ActressPageLoader.load` 写缓存时只缓存 `actressProfile`/`entries`/`videos` 有意义的页面，避免空壳缓存；`123` 创作者页 `/ja/actresses/{slug}` 与 `/cn/actresses/{slug}` 通过现有 `PageCacheStore.channelKey` 分别缓存，查找时两者都尝试（与 `DetailRepository.resolveActressAvatarsFromLocalCache` 现有口径一致）。若数据源提供创作者主页面单抓（`fetchByPathMainOnly` 或开关），仅需单页资料的调用点可进一步省掉内部并发日文请求。

### 5.2 负缓存持久化与预算口径

- `CrossSiteActressResolver.missing123AvatarPaths` 负结果除内存外，写入持久化缓存（如扩展 `actress_mappings` 头像负状态时间戳或复用轻量提示/缓存表），TTL 12 小时，重启仍生效；过期自动清理。
- 请求预算按实际 HTTP 请求数扣减（与 4.1 联动），并在达到预算时返回「未找到」走负缓存，避免详情页打开时流量失控（沿用现有设计意图）。

### 5.3 按编号反查创作者复用缓存

`CrossSiteActressResolver.lookupPeerActressesByVideoCode`（`1288-1356`）：

1. 先查 `peer_video_hints` / `pageCacheStore` 是否已有对端详情（或当前详情缓存）；命中直接提取创作者 chips，零网络。
2. 未命中走网络时改 `fetchVideoDetailMainOnly`，并通过协调器写回提示与详情缓存（供后续详情页/封面复用）。
3. 搜索兜底保留，但每个请求经 `pace` 限速。

### 5.4 对端详情页创作者 chips 回填映射

- 在 `CrossSiteCoverResolver` 探测命中、`DetailCrossSiteEnricher.persistProbedPeerDetail` 写入对端详情时，解析 `infoRows` 中的创作者 chips（`path` 含创作者 slug）：
  - 若来源视频（`LTX`）同一创作者 chip 可按名字/slug 对应，则写入/补全 `actress_mappings` 的 `site123avPath`、`siteLtxPath`（仅补空缺，不覆盖手动绑定与已有映射）；
  - 这样后续 `resolvePeerActress` 在 `cachedPeerPath` 非空时直接返回，跳过最多 12 次搜索探测，只需按需补头像。
- 注意与手动绑定优先级：已有 `isManualBinding = true` 或非空路径的映射不覆盖。

---

## 6. 文件改动清单与拆分评估

### 6.1 预计改动文件

| 文件 | 体量（当前） | 改动内容 |
| --- | --- | --- |
| `data/db/Entities.kt` | 11.6 KB | 新增 `PeerVideoHintEntity` |
| `data/db/Daos.kt` | 23.3 KB | 新增 `PeerVideoHintDao` |
| `data/db/VideoHubDatabase.kt` | 30.9 KB | 版本 16、`MIGRATION_15_16`、注册 DAO、schema 导出 |
| `data/repository/CacheManager.kt` | 21.7 KB | 构造新增可空 `PeerVideoHintDao`（或清理回调），清理 `CacheKind.PAGE` 时同步清空 `peer_video_hints` |
| `data/crosssite/CrossSiteCoverResolver.kt` | 38.4 KB | 探测结果落提示表；搜索兜底写部分提示；每请求 `pace` |
| `data/crosssite/CrossSiteVersionResolver.kt` | 14.8 KB | 提示/本地缓存优先；主页面单抓；统一单飞 |
| `data/crosssite/CrossSiteRateLimiter.kt` | 3.8 KB | 新增 `singleFlight` 与 `pace`；`dedup` 过渡保留给未迁移存量点 |
| `data/crosssite/PeerDetailFetchCoordinator.kt`（新） | — | 对端详情（候选序列+搜索+落盘）单飞协调器 |
| `data/crosssite/ActressPageLoader.kt`（新，P2） | — | 创作者页缓存/单飞加载器 |
| `data/repository/DetailRepository.kt` | **68.4 KB** | P0 先拆 `DetailCrossSiteEnricher.kt`；保留门面转发、相关推荐 `maxCount`、创作者抓取替换（P2） |
| `data/repository/DetailCrossSiteEnricher.kt`（新） | — | 承载跨站增强、对端提示消费、主页面单抓、放宽 locale |
| `data/repository/VideoRepository.kt` | 12.2 KB | 向子仓储透传 `peerVideoHintDao` / `PeerDetailFetchCoordinator` / `ActressPageLoader` |
| `data/crosssite/CrossSiteActressResolver.kt` | **62.7 KB** | 创作者页加载器接入、负缓存持久化、预算口径、按编号反查复用、每请求限速（P2） |
| `data/repository/CategoryRepository.kt` | **77.1 KB** | 频道创作者补全走加载器（P2） |
| `data/repository/FeedRepository.kt` | 30.9 KB | Top Idols 补全走加载器（P2） |
| `ui/screens/followed/FollowedViewModel.kt` | 34.4 KB | 头像升级抓取走加载器（P2） |
| `ui/screens/detail/DetailViewModel.kt` | **74.3 KB** | 相关推荐按可见页懒补全 |
| `VideoHubApp.kt` | — | DAO/协调器/提示查询/`CacheManager` 接线 |
| 测试文件 | — | 见第 7 节 |

### 6.2 大文件拆分（已确认，先拆后改）

用户已同意在实施 P0 时顺带拆分 `DetailRepository.kt`（68.4 KB，>40 KB），按 AGENTS.md「大文件增量拆分规范」执行；同时明确：**本轮拆出 `DetailCrossSiteEnricher.kt` 是对 [大文件拆分最终实施方案.md](../../audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md) 中 `P1-4` 的（A）纯拆分部分及「将 `994–1092` 行留于 `DetailRepository`」注记的调整与替代；原 `P1-4`（B）中的 `DetailActressEnricher` / `DetailRelatedService` / `DetailLocaleService` 仍留待后续按需处理**。

1. **拆分范围（仅拆本次触及的跨站增强区段，精确核对引用面）**
   - 新文件 `data/repository/DetailCrossSiteEnricher.kt`：
     - 搬迁 `DetailRepository` 跨站增强职责：`enrichCrossSite`、`writeBackVersionToPeerCache`、`persistProbedPeerDetail`、`resolvePeerDetailForLtx`、`needsPeerDetail`、`peerDetailEnrichmentOf`、`matchesCurrentLocale`、`PeerDetailEnrichment` 数据类，以及仅被跨站持久化使用的 `peerDetailPersistMutex`（`96` 行）。
     - `appendVersionLink` / `versionLinkKey`（`354`/`359` 行）、`mergePeerReleaseDateRow`（`1452` 行）可抽为同包顶层 `internal fun`（**注意**：`mergePeerReleaseDateRow` 还被 `DetailViewModel.kt:1025, 1051` 直接调用，必须保持包内 `internal fun` 同名同签名）。
     - **留在 `DetailRepository.kt` 的共享成员**：`mergeChipAvatars`（`983`，仍被留在 `DetailRepository.kt:928` 的 `persistAvatarEnrichment` 调用，保留在原类并通过回调注入或提为同包顶层 `internal fun` 共享，不可迁为新类私有方法）、`RELATED_MAX_POOL`（`1426`，`parseRelated` `1132` 与 `fetchDetailFromNetwork` `1216` 仍在用）、`DETAIL_STALE_MS`（`1427`，`getVideo` `120` 在用）、`mergeVideo`（`1387`，`fetchDetailFromNetwork` `1192` 在用，改为 `internal fun` 或回调共享）、`normalizeSiteId`。
     - 通过构造参数/回调注入原 `DetailRepository` 的本地合并能力（`applyLocalCachedCover`、`applyLocalCachedActressAvatars`、`applyLocalCachedActressJapaneseNames`、`mergeChipAvatars`、`dedupRelated`、`mergeVideo` 等），避免反向依赖；`DetailRepository` 保留同名公开门面方法（`enrichCrossSite`、`enrichRelatedCovers` 等）转发，**公开签名与运行时行为 100% 不变**。
   - 不借机搬迁 `enrichActressAvatars` / `persistAvatarEnrichment` 创作者头像补全（与 P2 耦合，控制边界；如拆分后体量仍大，后续单独评估）。
2. **提交拆分（两笔独立提交，严禁混在一起）**
   - **第一笔 `refactor(详情): 拆分 DetailRepository 跨站增强逻辑`（纯机械拆分）**：只做代码搬运、可见性调整与结构提取；验证 `:app:testDebugUnitTest` + `:app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug`。
   - **第二笔 `feat(跨站): 首次探测落盘对端提示并复用详情数据`（功能提交）**：在已拆出的 `DetailCrossSiteEnricher` 上实施 P0 行为并补单测。
3. **同步更新拆分登记文档**：按 AGENTS.md 要求，完成后更新 `docs/audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md`（更新 `P1-4` 条目并归档 `DetailRepository.kt` 跨站增强拆分结果：完成版本、commit、拆分后各文件体量/行数与验证范围，刷新实测基线表；保留（B）其余服务拆分待后续按需推进）。
4. **其余大文件**：`CrossSiteActressResolver.kt`（62.7 KB）、`CategoryRepository.kt`（77.1 KB）与 `DetailViewModel.kt`（74.3 KB）本轮仅做局部小改动，按「控制边界」原则**不借机大拆**（若行号/体量有明显变化再同步刷新基线）。

---

## 7. 测试计划

### 7.1 新增/扩展单测

| 测试类 | 场景 |
| --- | --- |
| `CrossSiteCoverResolverTest` | 命中 `123` 页面时同时写 `cover_mappings` 与正向完整提示；200 无封面时写提示且封面走负缓存/兜底；200 无封面写完整提示后若随后搜索兜底命中，不降级覆盖 `hasDetailFields = true`；200 解析返回 `null` 不写 `hit`/`miss`；搜索兜底命中写 `hasDetailFields = false` 部分提示；明确 404 + 搜索无结果写 `miss` 提示；瞬时错误不写提示；手动固定封面仍优先且不触发探测 |
| `DetailCrossSiteEnrichmentTest` | 提示命中（`hasDetailFields = true`）时 `enrichCrossSite` 对 `123` 零请求且补齐简介/发布日期/版本链接（空字段亦不回退网络）；提示 `miss` 时版本与简介均零请求；`hasDetailFields = false` 或过期时按 `peerDetailPath`/候选回退网络且只调用 `fetchVideoDetailMainOnly`；`/ja/` 本地缓存也能提取简介/发布日期，且空值写回 `hit` 时同步补全 `peerVideoId`/`peerDetailPath`/`peerCode`/`alternateVersionsJson` 并停止试后续候选 |
| `CrossSiteVersionAndActressResolverTest` | 提示命中直接产出「切换 123」标签（含 `alternateVersions` 扩展链接）；反向 `123 → LTX` 仅在 `sourceSiteId == LTXJAV_SITE_ID` 时复用来源字段，且 `123` 衍生版共享 `normalizedCode` 可命中；提示/缓存缺失时才网络探测且只抓主页面 |
| `VersionSwitchNoRefetchTest` | 保留现有「切到对端不二次探测」断言；补充改造后切换流程仍通过 |
| `PeerDetailSingleFlightTest`（新） | 版本探测与简介补全并发触发同一对端条目时（含多候选 404 + 搜索兜底场景）只发一轮请求、且单飞块内仅执行 1 次写提示与 `persistProbedPeerDetail` |
| `CrossSiteRateLimiterTest` | `singleFlight` 仅单飞不占许可且保留 `scope` 已取消快速失败；旧 `dedup` 仍保持原有并发/间隔保护；`pace` 每请求间隔 ≥ `minIntervalMs`；多请求探测时间戳递增；`singleFlight` + `pace` 无嵌套许可死锁；并发上限生效 |
| `DetailRelatedCoverEnrichmentTest` | 显式传入 `maxCount` 时只补可见上限；`loadMoreRelated` 传扩展后的 `visibleRelatedCount` 增量补全；不重复请求已命中条目 |
| `CacheManagerClearRouteTest` + `androidTest` | 纯 JVM 测试抽出后的 `clearPagePartition` 清理路由（清理页面缓存时同步触发提示清空回调）；`CacheManager.clear(setOf(CacheKind.PAGE))` 端到端断言放到 `androidTest` |
| `VideoHubDatabaseMigrationTest`（`androidTest`） | `15 → 16` 迁移建表与索引成功、旧数据保留、重复迁移幂等；导出 schema `16.json` 与实体一致 |
| `ActressPageLoaderTest`（P2，新） | 缓存命中零请求；并发单飞只抓 1 次；抓取后写回；实际 HTTP 请求按预算扣减 |
| 创作者相关现有测试 | `FeedRepositoryTopIdolAvatarTest`、`CategoryRepositoryTest`、`FollowedActress*Test`、`DetailRepositoryPeerWriteBackTest` 等回归 |

### 7.2 验证命令

- 必跑：`:app:testDebugUnitTest`
- 涉及 AndroidTest / Release 跨文件改动：`:app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug`
- 真机冒烟（发版前）：
  1. 冷启动 `LTX` 首页 → 抓包/日志确认列表封面探测对 `123` 仅 1 次/视频；
  2. 点进 `LTX` 详情 → 确认直连命中条目无新增 `123` 请求，简介/发布日期/「切换 123」正常显示；
  3. 点「切换 123」→ `123` 详情正常加载，再切回 `LTX` 不重复探测；
  4. 选一个 `123` 无同编号的 `LTX` 独占视频 → 详情页无 `123` 探测请求，封面回退正常；
  5. 详情页相关推荐只对首屏可见卡片补封面，展开更多后按需补；
  6. 创作者页（`LTX`/`123`）反复进出与详情页头像补全：缓存命中后无重复页面请求。

---

## 8. 验收标准（请求数口径）

以冷启动、缓存为空、单条 `LTX` 视频首次进入详情为例（`123` 有同编号且列表阶段已触发封面探测）：

| 指标 | 改造前 | 改造后（P0） |
| --- | --- | --- |
| 列表封面阶段 `123` 请求（直连命中） | 1 | 1（同时写完整提示） |
| 列表封面阶段 `123` 请求（搜索兜底命中） | 2（404 + 搜索） | 2（不提前预取详情；写 `hasDetailFields = false` 部分提示） |
| 进入详情页 `123` 请求（直连命中） | 4（主/日文 × 版本 + 简介） | **0** |
| 进入详情页 `123` 请求（仅搜索兜底命中） | 4+ | **1**（按已知 `peerDetailPath` 抓主页面补全并升级提示） |
| 单视频首次链路 `123` 请求合计 | 5（搜索兜底时 6+） | **1**（搜索兜底时 **3**，用户未点详情则仅列表 2 次） |
| 同一 `123` 详情页被抓次数 | 3 | 1 |
| 用户点击「切换 123」首次打开 | 0（热缓存，但代价是详情阶段提前抓了日文页） | 1 次主页面（日文页按需） |
| `123` 无同编号的 `LTX` 独占视频（详情阶段） | 约 4+ 请求（版本候选×2 + 搜索 + 简介候选×2） | **0**（负向提示跳过） |
| 详情页相关推荐 `123` 探测（P1 后） | 最多 30 | 首屏 6（展开追加） |

其他验收：

- 任意跨站探测单次任务内，相邻实际 HTTP 请求间隔 ≥ 350ms，并发不超过 2。
- 提示表写入失败/数据库异常时，封面、详情、版本功能均静默降级不崩溃。
- 提示表按 TTL 过期，`CacheManager` 清理 `CacheKind.PAGE` 时同步清空提示表。

---

## 9. 风险与回滚

| 风险 | 应对 |
| --- | --- |
| 提示表数据与站点实际不符（站点改版、简介更新） | 对齐封面 TTL（正向 30 天）；过期后自动重新探测；提示只作为加速缓存，缺失/过期回退原网络流程 |
| 探测改主页面单抓后，切到对端页缺日文标题/创作者日文名 | 不新增后台预取；沿用现有 `ensureLocaleTitle` 按需入口与对端页正常详情流程中已有的条件日文补全 |
| 限流拆分 `singleFlight`/`pace` 引发死锁或回归 | 明确约束：已迁移路径外层统一用 `singleFlight`、内部 HTTP 用 `pace`；未迁移存量点过渡保留旧 `dedup`；`pace` 内不得再调 `pace` 或 `dedup`；新增并发/间隔单测与代码注释 |
| 数据库迁移失败/升级异常 | 提供 `MIGRATION_15_16` 与迁移测试；新表为纯缓存，异常时可清空重建；不进备份 |
| `CrossSiteVersionResolver` 行为变化影响版本切换 | 保留 `VersionSwitchNoRefetchTest` 等回归；提示解析失败时回退现有探测路径 |
| 相关推荐懒补全导致展开时封面稍晚出现 | 展开时立即触发增量补全并保留占位/原封面，命中 `cover_mappings` 的零网络先行；列表主体不受影响 |
| 拆分大文件引入回归 | 纯拆分与功能分两笔提交；拆分提交单独跑全量单测与编译/lint |

---

## 10. 已确认决策与实施口径

### 10.1 已确认

1. **大文件拆分**：同意在实施 P0 时先纯拆分 `DetailRepository.kt` 跨站增强逻辑到 `DetailCrossSiteEnricher.kt`，再在拆分后的模块实施功能；两笔独立提交，并同步更新大文件拆分登记文档（见 6.2）。
2. **「切换 123」行为**：不要求切换瞬间零请求；**不提前预取完整 `123` 详情**、**不增加写放大**（探测阶段不写完整详情到 `page_cache`，只写轻量 `peer_video_hints`）；点击切换后按正常详情流程加载 `123` 页。
3. **写放大约束**：`peer_video_hints` 仅存精简字段；列表封面探测不触发完整详情写库；搜索兜底命中不提前预取详情；日文页不在探测阶段抓取。

### 10.2 实施默认口径（无异议即按此执行）

1. **落地顺序**：先落 P0（含 `CrossSiteRateLimiter` 新增 `singleFlight`/`pace` 并过渡保留 `dedup`、数据模型、探测落盘、详情复用与统一单飞），紧随 P1（相关推荐按可见页懒补全 + 存量探测链路全面切 `singleFlight` + `pace` 并清理旧 `dedup`）；P2 创作者链路涉及文件较多，单独排期。
2. **提示表 TTL 与清理**：正向对齐 `cover_mappings` 的 30 天，负向 12 小时；`CacheManager` 清理 `CacheKind.PAGE` 时同步清空提示表，提示表不纳入 `BackupRepository`。
