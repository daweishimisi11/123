# 跨站抓取重复请求深度排查报告（v1.8.6）

> 排查基线：`7b43155`（工作区仅含未跟踪的 `.workbuddy-ai/`，代码未改动）
> 排查方式：按「列表/详情/创作者/搜索/关注/下载与存储/播放」逐条链路静态走查，核对每个 `fetchByPath`、`fetchVideoDetail`、`search`、`httpFetcher` 调用点的触发条件、缓存读写、并发去重与限流粒度
> 关联方案：[首次请求数据复用与跨站请求治理实施方案](../../plans/v1.8.6-fetch-reuse/ltx-first-fetch-reuse-plan.md)
> 范围说明：仅讨论站点页面请求（`123` / `LTX` 的 HTML/JSON 页面与搜索接口）；图片 CDN 与媒体流不在本报告范围内

---

## 0. 结论摘要

- 用户观察到的现象**成立**：`LTX` 列表卡片首次取封面时已请求同编号的 `123` 详情页，但只保留了封面；进入 `LTX` 详情页后，为了「切换 123」版本标签与简介/发布日期，会再次请求同一个 `123` 详情页。
- 实际放大比观察到的更严重：冷进入一个 `LTX` 视频详情页时，同一张 `123` 详情页**最多被重复抓取 3 次、约 5 个 HTTP 请求**：
  1. 列表封面探测：`/cn/v/{slug}` 1 次（解析完整详情后丢弃）；
  2. 详情页版本探测：`/cn/v/{slug}` + `/ja/v/{slug}` 2 次（`fetchVideoDetail` 固定主/日双语并发）；
  3. 详情页简介/发布日期补全：再次 `/cn/v/{slug}` + `/ja/v/{slug}` 2 次（与第 2 路并发、去重 key 不同、不共享结果）。
- 同类模式在代码库中还有多处，共确认 **17 项**（P0 级 4 项、P1 级 5 项、P2 级 8 项），集中在四条链路：
  - **详情页跨站增强**（封面/版本/简介三路各自探测同一页）；
  - **创作者头像与日文名补全**（同一创作者页被多个入口重复抓取且多数不落缓存）；
  - **限流粒度**（按「探测任务」而非「HTTP 请求」限速，单次探测内部可连续发多次请求）；
  - **缓存/负缓存读取缺口**（版本探测与简介补全不读封面负缓存与本地详情缓存）。

---

## 1. 主链路现状（用户反馈的现象）

### 1.1 列表页首次取封面：解析完整详情但只留封面

触发入口（`LTX` 站点）：

| 页面 | 触发点 |
| --- | --- |
| 首页 `Jasna LTX Restored` 区块 | `FeedRepository.scheduleCoverEnrichmentIfNeeded`（`FeedRepository.kt:291-335`） |
| 分类 / 频道 / 创作者详情页 | `CategoryRepository.scheduleCategoryCoverEnrichment`（`857-891`）、`scheduleChannelCoverEnrichment`（`893-928`） |
| 搜索结果 | `SearchRepository.scheduleCoverEnrichmentIfNeeded`（`SearchRepository.kt:139-170`） |
| 已关注创作者作品流 | `FollowedViewModel.scheduleCoverEnrichment`（`FollowedViewModel.kt:706-736`） |
| 详情页相关推荐 | `DetailViewModel.scheduleRelatedCoverEnrichment`（`DetailViewModel.kt:1094-1109`） |

执行过程：

1. 先 `applyCachedCovers` 零网络命中 `cover_mappings`；未命中项进入 `CrossSiteCoverResolver.resolveCover`（命中 `manual_covers`、`cover_mappings` 正缓存、`isCoverResolvedFromPeer` 或 `local123CoverLookup` 时会直接返回，不进入探测），其余进入 `probeAndCache`（`CrossSiteCoverResolver.kt:572-701`）。
2. `probeAndCache` 用原始 `httpFetcher` 请求 `123` 的 `{base}/cn/v/{candidateSlug}`（`628` 行），再用 `JsoupVideoDataSource.parseDetailDocument` 解析详情主体（`639-650` 行；注：`parseDetailDocument` 仅解析 `Video` 主体，不解析相关推荐）。
3. **只取 `parsed.coverUrl`**（`651-655` 行），调用 `upsertPositiveMapping` 仅把 `normalizedCode / canonicalSlug / coverUrl123av` 写入 `cover_mappings`；解析出的 `synopsis`、`infoRows`（含「发布日期」）、`alternateVersions` 全部丢弃。若页面返回 200 但解析出的 `coverUrl` 为空（`656-658` 行），也会标记 `sawDefinitiveMiss = true`。
4. 候选未命中时继续尝试下一个候选 slug，再走搜索兜底（`probeSearchFallback`，`771-808`）；需注意 **`probeSearchFallback` 只解析搜索结果列表页卡片（`parseChannelDocument`），命中时仅取搜索卡片的 `videoId` 与 `coverUrl`，并未抓取 `123` 详情页**；仍未命中则写 12 小时负缓存（`tryAutoHornyjavOrCacheNegative`）。
5. `CrossSiteCoverResolver` 不持有 `PageCacheStore`，也不经过 `VideoSite`，因此不会写 `123` 详情缓存、也不与其它探测共享去重 key（自身 key 为 `cover:{code}:{bool}`）。

### 1.2 进入 `LTX` 详情页：两路并发再次抓 `123`

`DetailViewModel.loadDetailOnce` → `DetailRepository.getVideo`（`DetailRepository.kt:113-148`）：

- 磁盘有 `LTX` 详情缓存直接返回；否则 `fetchDetailFromNetwork` 请求 `LTX` 自己的 `/video/{slug}`（必要时补 `/ja/video/{slug}`），与 `123` 无关。
- 随后 `applyDetail` → `scheduleCrossSiteEnrichment` → `DetailRepository.enrichCrossSite`（`163-226`）并发启动三路：

| 分支 | 代码位置 | 是否请求 123 | 说明 |
| --- | --- | --- | --- |
| 封面 `coverResolver.resolveCover` | `168-173` | 通常否 | 命中 `cover_mappings` 正缓存；仅未命中/负缓存标记未试完时才再探 |
| 版本 `versionResolver.resolveVersions` | `174-185` | **是** | `CrossSiteVersionResolver.probePeerVersionsUncached`（`CrossSiteVersionResolver.kt:165-319`）对候选 slug 调 `peerSite.fetchVideoDetail`（`246` 行），命中后回调 `persistProbedPeerDetail` 写完整 `123` 详情缓存 |
| 简介/日期 `resolvePeerDetailForLtx` | `186-192` | **是** | `needsPeerDetail` 对 `LTX` 几乎恒为 true（`LtxJavParsers.parseVideoDetail` 从不填 `synopsis`，`LtxJavParsers.kt:616-637`）；先查 `123` 详情缓存，未命中再调 `peerSite.fetchVideoDetail`（`DetailRepository.kt:1033-1044`） |

关键放大点：

- `JsoupVideoDataSource.fetchVideoDetail`（`JsoupVideoDataSource.kt:328-346`）会**同时请求主页面与 `/ja/` 日文页**（`336-344` 行）；因此版本探测与简介补全每路各 2 个 HTTP 请求。而这两路实际只需要 `123` 主页面里的版本链接、简介、发布日期。
- 版本探测去重 key 为 `version:123av:{slug}`（`CrossSiteVersionResolver.kt:337`），简介补全去重 key 为 `synopsis:123av:/cn/v/{slug}`（`DetailRepository.kt:1043`），**互不合并**；两者并发执行，简介补全检查 `pageCacheStore` 时版本探测往往尚未写回 → 同一页抓两次，且两边命中后都会调用 `persistProbedPeerDetail`（`DetailRepository.kt:178`、`1049`）重复写库。
- 版本探测与简介补全均**不读 `cover_mappings` 的负缓存**：若封面阶段已确认 `123` 无同编号（404/搜索无结果），进入详情页仍会分别再探测一轮（版本路每候选 2 请求 + 搜索，简介路每候选 2 请求）。
- 版本探测也**不读 `pageCacheStore`**：即使本地早已缓存该 `123` 详情（例如用户先看过 `123` 页），只要当前 `LTX` 详情缓存未带 `alternateVersions`，仍会重新探测。
- `resolvePeerDetailForLtx` 对 `123` 详情缓存有 locale 校验（`matchesCurrentLocale`，`1081-1091`）：若缓存条目是 `/ja/...` 路径（如从日文页进入过），会被判定不匹配而跳过；此外命中本地缓存但该 `123` 页面本身无简介和发布日期时（`fromCache.isEmpty`，`1025-1027`）会执行 `continue` 跳过该候选（单候选直接结束返回 `null`，多候选时仍可能对后续候选发起网络请求）。

### 1.3 单视频冷进入请求数对照

| 场景 | 列表封面阶段 | 详情页阶段 | 123 合计 | 同页抓取次数 |
| --- | --- | --- | --- | --- |
| `123` 有同编号（命中） | 1（`/cn/v/`） | 版本 2 + 简介 2 | **5** | 3 |
| `123` 无同编号（404/搜索无结果） | 候选数 + 搜索（约 2~3） | 版本候选×2 + 搜索 + 简介候选×2 | **约 7~9+** | 3+ |
| 再次进入同一视频（10 分钟 TTL 内/已回写缓存） | 0 | 0 | 0 | 0 |

> 另：详情页底部相关推荐会触发 `enrichRelatedCovers`（`DetailRepository.kt:1094-1107`），对最多 30 条相关卡片（`RELATED_MAX_POOL=30`）各做一次 `123` 封面探测，属于详情页打开时的额外批量流量（见 R-05）。

---

## 2. 问题清单

> 严重级别：**P0** 直接造成用户可感知的重复请求/限流风险；**P1** 明显放大流量或削弱治理效果；**P2** 局部重复、缓存缺口或体验/维护性问题。

### R-01 [P0] 封面探测解析完整 `123` 详情页却只保留封面，数据全部丢弃

- 证据：`CrossSiteCoverResolver.kt:628-655`（`probeAndCache`）、`526-554`（`probeCanonical123AvCover` 同样只取封面）；搜索兜底 `probeSearchFallback`（`771-808`）则仅解析搜索列表页卡片，未抓取详情页。
- 影响：直连命中 200 时已拿到简介、发布日期、版本链接、创作者链接等，但全部丢弃，进入详情页仍按 1.2 再抓 2~4 个请求；这是用户反馈问题的根因。
- 方向：命中 200 时把精简的「对端详情提示」落库（含正/负结果及是否含完整详情字段标记），详情页优先消费（见方案 P0）。

### R-02 [P0] 版本探测与简介补全并发重复抓同一 `123` 页

- 证据：`DetailRepository.kt:174-192`（并发两路）、`1043`（key `synopsis:...`）与 `CrossSiteVersionResolver.kt:337`（key `version:...`）不同；`persistProbedPeerDetail` 只在探测完成后才写缓存，存在竞态窗口且两路命中后都会回调 `persistProbedPeerDetail`（`178`、`1049`）。
- 影响：同一页多抓 2 个请求（主 + 日文）并重复写库；若候选 slug 不匹配或需搜索兜底，放大更多。
- 方向：统一「对端详情」单飞入口（按 `peerSiteId + normalizedCode` 合并候选序列与搜索兜底），版本与简介共享同一结果与单次写回。

### R-03 [P0] 对端探测统一调用 `fetchVideoDetail`，固定多抓一次日文页

- 证据：`JsoupVideoDataSource.kt:328-346`、`LtxJavVideoDataSource.kt:231-271`（对端为 `LTX` 时同样主 + 日文并发）。
- 调用点：`CrossSiteVersionResolver.kt:179`（探测 `LTX`）、`246`（探测 `123`）；`DetailRepository.kt:1033`（简介补全）；`CrossSiteActressResolver.kt:1318,1337`（按编号反查创作者）。
- 影响：所有探测类请求翻倍；探测只需要主页面字段，日文页只对「真正打开对端详情页后的日文标题/创作者日文名」有价值，且界面已有按需拉取入口（`DetailViewModel.ensureLocaleTitle` → `fetchLocaleTitle`）。
- 方向：探测改用 `fetchVideoDetailMainOnly`（两个数据源均已提供）；日文页改为切到对端页后按需懒补。

### R-04 [P0] 版本探测与简介补全不读封面负缓存与本地 `123` 详情缓存

- 证据：`CrossSiteVersionResolver.kt:46-97` 只查自身 10 分钟内存 LRU；`DetailRepository.kt:1009-1063` 查 `pageCacheStore` 但不查 `cover_mappings` 负缓存；`resolvePeerDetailForLtx` 的 locale 校验会跳过 `/ja/` 缓存（`1081-1091`），命中但字段为空时执行 `continue` 跳过该候选（`1025-1027`；单候选直接返回空，多候选仍可能对后续候选发网络请求）。
- 影响：`123` 无同编号的 `LTX` 独占视频，每次冷进入详情（或 10 分钟 TTL 过期后）仍会重复探测 `123`；本地已有 `123` 缓存时仍可能发网络请求。
- 方向：负向提示与正向提示统一落库；版本解析注入本地详情缓存查询回调；locale 匹配放宽为「同站点任意语种缓存均可提取字段」，已有本地详情缓存但简介/日期为空时视为权威无该字段，直接结束不再试后续候选。

### R-05 [P1] 详情页相关推荐一次最多 30 条 `123` 封面探测

- 证据：`DetailRepository.kt:1094-1107`（未传 `maxCount`，默认 `Int.MAX_VALUE`）、`DetailViewModel.kt:1094-1109`；相关推荐池上限 `RELATED_MAX_POOL=30`（`DetailRepository.kt:1426`）。
- 影响：首次打开 `LTX` 详情页时，除当前视频外还会对最多 30 条相关卡片各发 1 次 `123` 详情页请求；按 350ms 间隔约需 10 秒以上队列，且相关推荐界面默认只展示 6 条（`RELATED_PAGE_SIZE=6`）。
- 方向：按可见页懒补全（首批 6 条，`loadMoreRelated` 时再补下一批），并设置总上限；列表页 `LIST_COVER_ENRICH_CAP=32`、搜索 24、关注 `COVER_ENRICH_CAP` 也可按「可见/首屏优先」评估。

### R-06 [P1] 限流粒度是「探测任务」而非「HTTP 请求」

- 证据：`CrossSiteRateLimiter.kt:34-79`（`dedup` 内部 `runWithPermit` 只取一次令牌）；外层探测内部循环直接调用 `httpFetcher` / `fetchByPath` / `fetchVideoDetail`（`CrossSiteCoverResolver.kt:624-667`、`CrossSiteVersionResolver.kt:243-294`、`CrossSiteActressResolver.kt:607-661, 857-868`）。
- 影响：一次探测内的候选 slug 重试、主/日文并发、创作者多查询搜索会连续发出，不受 350ms 间隔约束；`probeLtxIdol` / `probe123AvActress` 单次预算 12（逻辑调用），其中 `LTX fetchByPath` 每次实际 2 个 HTTP，最坏可达约 20 个请求无间隔发出。
- 备注：`VideoHubApp.kt:285-310` 已确认三个 resolver 共用同一个 `CrossSiteRateLimiter` 实例；问题在嵌套请求不再过令牌桶。
- 方向：新增无许可单飞 `singleFlight` 与每请求 `pace`，迁移路径外层用 `singleFlight` 并将「每实际 HTTP 请求取令牌」下沉到循环内每个抓取调用；过渡期保留带许可的旧 `dedup` 给未迁移存量点，待 P1 全量切换后再下线（详见方案 P0/P1）。

### R-07 [P1] `LTX` 创作者页被多入口重复抓取，多数不落缓存

- 证据：
  - 详情页头像补全：`DetailRepository.kt:770-789` 为取日文名调用 `LTX.fetchByPath("/idol/{slug}")`（`LtxJavVideoDataSource.fetchIdolDetail` 每次主 `/idol/{slug}` + `/ja/idol/{slug}` 共 2 请求，`LtxJavVideoDataSource.kt:436-500`），虽有 `dedup` 但结果只取 `actressProfile`，**不写 `pageCacheStore`**。
  - 首页 Top Idols 补全：`FeedRepository.kt:490-498` 同样调用 `ltxSite.fetchByPath`（2 请求）只取资料，**无 `dedup` 包装、不落缓存**。
  - 已关注页头像升级：`FollowedViewModel.kt:535-540` 同样调用 `fetchByPath`（2 请求）只取日文名，**无 `dedup`、不落缓存**。
  - 频道页创作者补全：`CategoryRepository.kt:1062-1083` 调用 `fetchByPath`（2 请求），会写 `pageCacheStore`，但自身无 `dedup` 包装。
  - 跨站匹配探测：`CrossSiteActressResolver.probeLtxIdol.verifyLtxCandidateDetail`（`565-605`）调用 `ltxSite.fetchByPath`（2 请求/候选）只读资料，**不落缓存**。
- 影响：同一创作者页可被首页、详情页、已关注页、频道页、匹配探测反复抓取；且 `LtxJavVideoDataSource` 自身无单飞去重，并发入口可同时各发 2 请求。
- 方向：抽统一的创作者页加载器（先读 `pageCacheStore` 频道缓存 → 单飞 → 抓取后写回），替换上述直接 `fetchByPath` 调用。

### R-08 [P1] `123` 创作者页被多路径重复抓取、不落缓存或去重 key 不一致

- 证据：
  - `CrossSiteActressResolver.resolveMissing123AvatarFromKnownPeerPath`（`185-219`）：为取头像抓 `/ja/actresses/{slug}` 完整个人页（含作品列表），只读 `avatarUrl`，**不写 `pageCacheStore`**，不先查已有频道缓存；负缓存仅内存 `missing123AvatarPaths` 12 小时（`61` 行），重启失效。
  - `CrossSiteActressResolver.probe123AvActress.verifyCandidateProfile`（`696-740`）：抓 `/ja/actresses/{slug}` 只做匹配，不落缓存；`fetchActressSearch`（`742-762`）搜索也不落缓存。
  - `DetailRepository.resolveMissingActressAvatarFromNetwork`（`807-830`）：`123` 分支为取头像抓 `/cn/actresses/{slug}`，`JsoupVideoDataSource.fetchByPath` 对创作者个人页 `page=1` 会并发抓 `/cn/actresses/{slug}` + `/ja/actresses/{slug}`（`JsoupVideoDataSource.kt:199-217`），即 2 请求；结果会 `putList`，但去重 key 为 `actress-page:123av:/cn/actresses/{slug}`，与上两条路径的 `actress-avatar:...` / 探测内部直连互不合并。
- 影响：同一创作者页在不同链路（详情页头像、频道页、关注页、匹配探测）重复抓取；多创作者视频每个 chip 可能 2 请求，2 并发。
- 方向：同 R-07 统一创作者页缓存/单飞加载器；`/ja/actresses/{slug}` 与 `/cn/actresses/{slug}` 缓存共享；负结果持久化。

### R-09 [P1] 创作者手动绑定「按编号反查」调用完整 `fetchVideoDetail`

- 证据：`CrossSiteActressResolver.lookupPeerActressesByVideoCode`（`1288-1356`），对最多 2 个候选 slug 调 `peerSite.fetchVideoDetail`（`1318` 行，命中 `123` 或 `LTX` 均主 + 日文 2 请求/候选），未命中再 `search` + 再 `fetchVideoDetail`（`1330-1338`）；只为读 `infoRows` 里的创作者 chips。
- 影响：一次反查最多 4~6+ 请求；不读本地 `pageCacheStore`/提示缓存，也不写回缓存。
- 方向：优先读本地详情缓存/对端提示；网络探测改 `fetchVideoDetailMainOnly` 并写回提示缓存。

### R-10 [P2] 创作者头像负缓存仅内存、跨重启失效

- 证据：`CrossSiteActressResolver.kt:61`（`missing123AvatarPaths`）、`192-215`；`CrossSiteActressResolver.kt:1365` 预算常量 `ACTRESS_PROBE_REQUEST_BUDGET=12`。
- 影响：App 重启后对已知无头像的创作者页会重新抓取；预算按逻辑调用而非 HTTP 请求计数，实际请求数高于 12。
- 方向：负结果写入持久化缓存（`actress_mappings` 负行或提示表）；预算按实际 HTTP 请求计数。

### R-11 [P2] 详情页重复调度跨站增强

- 证据：`DetailViewModel.kt:753-774`（每次 `applyDetail` 都 `scheduleCrossSiteEnrichment`）；`699-746` 中 `staleFromDisk` 时先 `applyDetail` 再 `silentRefreshDetail`（`1188-1200`）成功后又 `applyDetail`，取消并重启跨站增强；`retryResolve`（`1549-1587`）同样 `refreshDetail` → `applyDetail`。
- 影响：缓存过期或重试播放时可能取消在飞探测并重新调度；多数会被 TTL/缓存/单飞挡住，但在首轮探测已完成但尚未写缓存的窗口可能重复。
- 方向：把跨站增强按「已补全字段」短路（已有 `needsPeerDetail`/`localVersions` 判断），并在取消重启前复用在飞任务；或对同一 `(siteId, videoId)` 的增强做防抖/去重。

### R-12 [P2] `resolvePeerDetailForLtx` 对 `/ja/` 缓存的 locale 排斥与空字段跳过

- 证据：`DetailRepository.kt:1020-1028`、`1081-1091`。
- 影响：若本地 `123` 详情缓存由日文页写入，简介/发布日期明明可直接提取，却因 locale 前缀不匹配而跳过该候选继续走网络；此外若本地缓存存在但该页本身无简介和日期（`fromCache.isEmpty`），会执行 `continue` 跳过该候选（单候选直接返回空，多候选仍可能对后续候选发网络请求）。
- 方向：`synopsis` 与「发布日期」行与语种无关，缓存条目任意语种均可提取；仅在需要日文标题/创作者日文名时区分 locale，且命中本地缓存但字段为空时视为权威结果、不再试后续候选。

### R-13 [P2] `123` 详情页中的创作者 chips 未回填映射表

- 证据：`JsoupDetailParser.kt:69-88` 解析出的 `InfoChip(name, path, jaName)` 已包含 `123` 创作者路径；`CrossSiteCoverResolver.probeAndCache` / `DetailRepository.persistProbedPeerDetail` 未据此写入 `actress_mappings`。
- 影响：后续创作者头像补全/关联仍需从搜索探测开始（最多 12 次预算），浪费已抓页面里的高置信路径信息。
- 方向：解析对端详情页时顺带为创作者 chips 播种 `site123avPath`（以及来源侧 `siteLtxPath`），可显著减少后续搜索探测。

### R-14 [P2] `fetchPeerActressProfile` 回退路径重复抓日文页

- 证据：`CrossSiteActressResolver.kt:1048-1075`：`123` 站点先请求 `/ja/actresses/{slug}`，若 profile 为空再请求 `cleanPath`（如 `/cn/actresses/{slug}`）；后者经 `fetchByPath` 又会并发抓 `/cn/actresses/{slug}` + `/ja/actresses/{slug}`（`JsoupVideoDataSource.kt:199-217`），最坏同一创作者 3 请求。
- 影响：手动绑定候选头像补全（`ChannelViewModel.kt:887`）与 `resolveMissingJapaneseNameFromPeer`（`ChannelViewModel.kt:210,969`）等路径放大请求。
- 方向：复用统一创作者页缓存/单飞；回退只抓主页面，不再重复带日文页。

### R-15 [P2] `123` 创作者个人页与 `LTX` 创作者页的固定双抓

- 证据：`JsoupVideoDataSource.kt:199-217`（`/cn/actresses/{slug}` 与创作者索引页自动并发抓 `/ja/...`）；`LtxJavVideoDataSource.kt:448-457`（`/idol/{slug}` 固定并发抓 `/ja/idol/{slug}`）。
- 影响：频道页首次打开固定 2 请求；日文页用于创作者日文名，属功能性需要，但在已有缓存或仅需头像的场景中可避免。
- 方向：保留频道页功能抓取，但通过统一缓存复用；仅头像/匹配场景走缓存/单页。

### R-16 [P2] 探测请求预算按逻辑调用计数

- 证据：`CrossSiteActressResolver.kt:563-573`、`694-704`、`742-745`（`requestBudget--` 对应一次 `fetchByPath`/`searchIdols`），而 `LTX fetchByPath` 一次调用含 2 个 HTTP。
- 影响：名义 12 次预算实际可发约 16~20 个 HTTP；结合 R-06 无间隔发出，更易触发站点限流。
- 方向：预算按实际 HTTP 请求扣减，并与 R-06 每请求限速一起落地。

### R-17 [P2] 已确认无网络风险的部分（无需改动）

- `applyCachedCovers`、`cacheKnown123AvCovers` 仅读写 Room，零网络（`CrossSiteCoverResolver.kt:180-236`）。
- `VideoHubApp.kt:285-310` 三个 resolver 共用同一限流器实例；版本切换双写缓存的现有测试（`VersionSwitchNoRefetchTest`）已覆盖「切到 `123` 不二次探测」。
- 离线/存储/下载页仅 `applyCachedCovers`（`DownloadsScreen.kt:151`、`StorageDetailScreen.kt:1401`），不会触发 `123` 页面请求。

---

## 3. 优先级与收益汇总

| 优先级 | 问题 | 主要收益 | 对应方案阶段 |
| --- | --- | --- | --- |
| P0 | R-01 / R-02 / R-03 / R-04 | 冷进入 `LTX` 详情页 `123` 请求 5 → 1（详情阶段 4 → 0），同页抓取 3 → 1；`123` 无同编号场景同样消除详情阶段探测 | 方案 P0 |
| P1 | R-05 | 详情页相关推荐 `123` 探测 30 → 6（按需追加），打开详情页的突发流量与等待队列显著下降 | 方案 P1 |
| P1 | R-06 / R-16 | 探测内部多请求纳入 350ms 间隔与并发上限，降低触发限流概率 | 方案 P0（限流下沉基础）/ P1（全量接入） |
| P1 | R-07 / R-08 | `123`/`LTX` 创作者页抓取 2 次/入口 → 命中缓存后 0 次，多入口共享复用 | 方案 P2 |
| P1 | R-09 | 按编号反查创作者（对端视频详情）最坏 4~6+ 请求 → 命中提示/缓存后 0 次，未命中改主页面单抓 | 方案 P2 |
| P2 | R-10 / R-11 / R-12 / R-13 / R-14 / R-15 | 减少边角重复、跨重启重试与可避免的日文页请求 | 方案 P2 |

> 说明：本报告仅记录现状与证据，未修改任何业务代码；实施方案见 `docs/plans/v1.8.6-fetch-reuse/ltx-first-fetch-reuse-plan.md`。
