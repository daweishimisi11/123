# `docs/designs/guru` 有效性审查与初步适配方案（面向 `123_exp_g`）

> 审查与起草日期：2026-12-25（同日晚间合入另一网络环境交叉复核结论）
> 审查对象：[`guru-analysis.md`](./guru-analysis.md)（v2，2026-12-17）及 [`guru-fixtures/`](./guru-fixtures/README.md)
> 目标分支：`exp/profile-refactor-g`（`C:/test_code/123_exp_g`，`661eb71`）
> 关联文档：[`navigation-profile-refactor-plan.md`](../../plans/v2.2.0-navigation-profile-refactor/navigation-profile-refactor-plan.md)
> 核验方式：两地不同网络环境多轮只读 HTTP 探测（含强制 IPv4-only 与 IPv6 出口对照、`Origin` 矩阵、11 部跨时期影片样本、同/新会话复测）+ 目标分支代码逐项核对，**未修改任何项目源码**。

---

## 一、`docs/designs/guru` 有效性审查结论

### 1.1 总体判断

- **站点侧主体结论仍然有效**（核心抓取链路、DOM 选择器、防盗链主矩阵、路由陷阱与 404 分级在两地网络下均复现一致）。
- **两地交叉复核已定位全部关键悬念**：
  1. **`fpvcdn.com` 裸域与 `403 'Wrong IP'` 根因已确认**：属于「近 1–2 天部分新片（主要集中在详情 `480p` 与全部 `/embed/` 档）走裸域首跳」+「裸域严格校验来源 IP，在新建隧道轮换 IPv6 的代理网络下必现 `403 'Wrong IP'`」；**IPv4 固定出口下裸域会再 302 跳至二跳 `ip<9位>.ahcdn.com` 并正常返回 `206 video/mp4`**。而常规 `d*.fpvcdn.com`（Angie）对 IP/协议族变化容忍度高，稳定 `206`。
  2. **`Origin` 头兼容性已解除顾虑**：两地/双协议族对照确认 `Origin: https://www.guru.porn` 完全兼容，不会引入额外 `403`。
  3. **`/latest-updates/` 时间筛选“分页修好但语义失效”**：5 个时间窗口第 1–3 页均 `200` 且零重叠，但第 1 页 25 条结果集两两 `25/25` 完全相同（抽样 `uploadDate` 均仅覆盖最近几天）。
  4. **仅带真实 `PHPSESSID` 现可 `302`**：与 v2 报告不同，但实现仍应固定透传 `kt_acctoken`。
- **代码侧前提过时与阻塞点不变**：报告基准停留在 2026-12-17，未覆盖当前 `exp/profile-refactor-g` 的多空间重构方向、`HttpResponse.setCookies` 已落地现状、`123`/`LTX` 二元硬编码、以及播放器/校验器/离线下载的纯 HLS 假设。

---

### 1.2 站点侧逐项复核结果

#### A. 确认失效或发生变化的项目（多轮复核）

| # | 原报告结论 | 2026-12-25 两地交叉复核结果 | 证据与复核过程 | 影响 |
| --- | --- | --- | --- | --- |
| 1 | 302 CDN 域名恒为 `d{6位数字}.fpvcdn.com`，`Server: Angie`，建议 `mediaHosts` 只配 `*.fpvcdn.com` | **不完整 / 存在裸域两跳变体**。部分新片（主要为详情 `480p` 与全部 `/embed/` 档）会 302 到**裸域 `fpvcdn.com`**（`Server: cloudflare`，首跳 **6 键**：`key,end,ip` 逗号分隔，后续 `speed/buffer/initial_buffer` **以 `/` 分隔**，缺 `country` 且无 `reftag`）。修正混用分隔符解析后，`loc_ip == decoded(kt_acctoken)` 为 `true`。**IPv6 隧道轮换网络下必现 `403 'Wrong IP'`**；**IPv4 固定出口下首跳再 302 到二跳 `ip<9位>.ahcdn.com`（`Server: nginx`，`206 video/mp4`，含 `ftyp`）** | 早前审查发现裸域 + `'Wrong IP'`（当时仅按逗号切分误记为 3 键）；晚间跨网络复核通过强制 IPv4-only 与 IPv6 隧道对照 + 11 部跨时期影片样本彻底确认：11 部中仅 1 部最新片命中裸域（详情仅 `480p`，`2160p/720p` 仍在 `d*`；embed 全档命中裸域）；而另一次最新前 4 部抽样中 3 部命中裸域。老片/榜单片基本全部在 `d*` | **高**。`*.fpvcdn.com` 不匹配裸域，且二跳在跨域 `*.ahcdn.com`；不能把 `/embed/` 当可靠兜底，客户端也严禁拆解重写 `Location` |
| 2 | `/latest-updates/` 时间筛选分页异常：`this-week`/`this-month` 的 `/3/` 硬 404；`3-days`/`3-months`/`6-months` 仅 2 页且重叠 11 条 | **分页已修复，但筛选语义失效**。5 个筛选第 1/2/3 页均 `200`、页码 `1–5`、`ov12=ov23=ov13=0`（`3-days/3` 4 条，其余 25 条）；但 **5 个筛选第 1 页两两 `25/25` 完全相同**，`3-months`/`6-months` 抽样 `uploadDate` 均为最近 1–4 天 | 早前审查验证了分页 200 且零重叠；晚间复核补充了 10 组两两集合对比与 JSON-LD `uploadDate` 抽样 | **中**。不应直接信任该路由参数提供时间筛选 UI；若需要时间筛选，应本地按 JSON-LD `uploadDate` 过滤 |
| 3 | v2 报告称“只带 `PHPSESSID`（无 `kt_acctoken`）必 `403`” | **已变化**。两地复测主矩阵不变，但晚间复核中仅带真实 `PHPSESSID` 在同/新 Session 下均为 **`4/4` 返回 `302`**（伪造 `PHPSESSID` 或外站 Referer 仍 `403`） | 2 部独立影片 × 同 Session/新连接 × 4 次重复 | **低**。说明服务端会话本身持有取流凭据；客户端仍应显式透传 `kt_acctoken`，不依赖此行为 |
| 4 | v2 报告称“所有 embed 302 的 `reftag` 尾恒为 `_480.mp4`” | **字面不完整，480p 实质不变**。落 `d*` 的 embed 仍为 `_480.mp4`；命中裸域的 embed 首跳**无 `reftag`**，IPv4 二跳 `*.ahcdn.com` 才出现含 `_480` 且以 `.mp4` 结尾的 `reftag` | 晚间复核跨时期影片与强制 IPv4 对照 | **低**。不要解析 `reftag` 尾做断言 |
| 5 | `guru-analysis.md` §6.3 末尾称“仍沿用初版 14 个片段，本版新增结论尚未生成 fixture 文件” | **文档内部过时/不一致** | `guru-fixtures/README.md` 与实际目录均已包含 **26 个样本文件 + README（共 27 个）** | **低**。编写单测时可直接使用现有样本，无需重复抓取 |

> **测量避坑备忘（供后续复核者）**：① 裸域 `Location` 混用 `,` 与 `/` 分隔符，仅按 `,` 切分会漏键并污染 `ip` 字段；② 部分 CDN 节点对 `Range` 可能返回 `200` 全量流，探测脚本必须有界读取（如 8 KiB）后立即关闭连接；③ `requests.Response` 在 403 下 `bool(r)` 为 `False`，需用 `r is not None`。
>
> **网络波动与延迟基线**：晚间 14 个不同页面连续探测 `14/14` 返回 `200`、0 失败、0 重试、0 `IncompleteRead`（min 517 ms / median 860 ms / max 1,679 ms，gzip 45–68 KB）；早前另一网络首轮 `urllib` 曾出现 `IncompleteRead`。客户端保留 20–30 s 超时与有限重试仍然必要。
>
> **正常数据增长（非失效）**：`/latest-updates/` 总页数 `6474 → 6485`、`/models/` `771 → 773`、`/tags/` `1985 → 1988`、`/sitemap.xml` 子图 `374 → 375`；`/categories/` 仍为 `354`、`/sites/` 仍为 `34` 页。

#### B. 确认仍然有效的核心结论

| 类别 | 实测确认状态 | 关键摘要 |
| --- | --- | --- |
| 首页结构与压缩 | ✅ 有效 | `200`，gzip 后约 50 KB / 解压 353 KB；`server: cloudflare`，`cf-cache-status: DYNAMIC`，`x-frame-options: SAMEORIGIN`；`div.new_page` ×2（`#list_videos_videos_watched_right_now` 15 卡全 `data-src`、`#list_videos_most_recent_videos` 25 卡全 `src`）；`cookiesBanner hidden` 仍在 |
| 分页器陷阱 | ✅ 有效 | `/latest-updates/2/` 中容器 `current="1"` 仍错误，必须读 `a.current`（`2`）；与首页第 2 块零重叠 |
| 分类 / 创作者 / 站点索引 | ✅ 有效 | `/categories/` 与 `/categories/2/` 逐条相同（伪分页，354 条）；`/models/` 30 卡/页且头像走 `data-original`；`/sites/` 30 卡/页（34 页） |
| 坏排序路由 | ✅ 有效 | `/models/top-rated/` 与 `/sites/most-popular/`、`/sites/top-rated/` 仍返回 `200` 但 `canonical` 指向全站视频榜 |
| 双命名空间 | ✅ 有效 | `/networks/brazzers-com/` `200`、`/sites/brazzers-com/` `404`；`/sites/daughter-swap/` `200`、`/networks/daughter-swap/` `404` |
| 标签 | ✅ 有效 | `/tags/` 1,988 个；`/tags/anal/` 的 `h1` 不含标签名，`<title>` 正确；`/tags/anal/top-rated/` `404` |
| 搜索与分页陷阱 | ✅ 有效 | `?q=lily` 与 `/search/lily/` 24/24 完全一致，但第 1 页 `a.next` 仍指向坏的 `/search/2/?q=lily`（与第 1 页 24/24 重复）；`/search/lily/2/` 与第 1 页 0 重叠且 `a.next` 指向 `/search/lily/3/` |
| 自动补全 JSON | ✅ 有效 | `/search_suggestion.php?query=ana&lang=en` 返回 `200 application/json`，20 条；`lang=zh` 翻译分类名 |
| 多语言 `/zh/` | ✅ 有效 | `200`，`lang="zh"`，351 KB |
| 详情页与 JSON-LD | ✅ 有效 | `<video><source>` 3 档（`2160p/720p/480p`，`selected="true"` 在 `720p`，均含 `v-acctoken`）；响应下发 `kt_acctoken`（Base64 公网 IP）；JSON-LD `uploadDate` 正常，`duration` 仍恒为坏值 `PTHMS` |
| 相关推荐与广告卡 | ✅ 有效 | SSR `#list_videos_related_videos_items > .item` 15 项含 1 个 `.ourdreamai-native` 广告卡；`get_related_videos.php?id=...&count=15&offset=15` 同样 15 项含 1 广告卡，`offset=60` 返回 0 字节 |
| Embed 降级通道 | ✅ 有效（降级谨慎） | 约 3.8 KB；3 档仍复用同一文件（实际 480p，直落 `d*` 时 `reftag` 尾为 `_480.mp4`，落裸域时首跳无 `reftag`）；受影响新片 embed 全档易落裸域，**不宜作为可靠兜底** |
| `/get_file` 防盗链矩阵 | ✅ 有效（`Origin` 已解除顾虑） | 带 `kt_acctoken` + 同源 Referer → `302`；**带 `Origin: https://www.guru.porn` 同样全通**；带 `kt_acctoken` + 无 Referer → `302`；缺 cookie → `403`；外站 Referer → `403`；伪造 cookie → `403`；去 `v-acctoken` → 立即 `403`；`HEAD` 与 `GET` 一致 |
| CDN 直链 Range（`d*` 正常节点） | ✅ 有效 | `d*.fpvcdn.com`（Angie）支持 `206` / `200`，`video/mp4`，首部含 `ftyp`，`end - now ≈ 3600s`；对来源 IP / 协议族变化及 Referer/Origin 均不敏感 |
| 图片 / 预览片 CDN | ✅ 有效 | `img.guru.porn` 与 `cast.guru.porn` 带外站 Referer 仍 `206` |
| 404 分级 / RSS / Sitemap / JS | ✅ 有效 | 硬 404（459 B，JS 跳 `404.php`）、软 404（248 KB，含 `thumb-404` 与推荐块）、embed 404（314 B）、`/login/` 0 B 404、`/upgrade/` 0 B 403；`/rss/` XML 12 条、`/rss/models/2/` 仍返回 HTML；`/js/main.js` `200` |

---

### 1.3 代码侧前提核对（相对 `exp/profile-refactor-g`）

#### 三个实验分支与 `main` 的差异确认

| 分支 | 数据层 / 网络层 / 播放层 / 资源差异 | 对 Guru 适配的影响 |
| --- | --- | --- |
| `main` (`15d2620`) | 基线 | — |
| `exp/profile-refactor-g` (`661eb71`) | 与 `main` 完全一致；仅改导航/个人页/设置 UI，已落位 `WorkspaceOverviewCard`、`SettingsScope.WORKSPACE` | **最适合作为首发适配分支** |
| `exp/profile-refactor-d` (`57af893`) | 仅多出 `data/workspace/WorkspaceModels.kt`（54 行） | 数据层方案可直接平移 |
| `exp/profile-refactor-k` (`633a75e`) | 与 `main` 完全一致；仅做设置组件纯机械拆分 | 数据层方案可直接平移 |

#### 已过时条目（报告误判为“缺口”）

1. **`HttpResponse.headers` 丢多值 `Set-Cookie` 已解决**：[`HttpClient.kt`](../../../app/src/main/java/com/av123/video/data/net/HttpClient.kt) 的 `HttpResponse` 已包含 `setCookies: List<String> = headers.values("Set-Cookie")`，且 `LtxJavVideoDataSource` 已通过它提取并透传 `lxp` Cookie。
2. **直解与按域名路由模式已成熟**：`VideoSite.resolveDirectPlayback()` 与 `SiteRegistry.routeHeadersForUrl()` 均已上线，无需从零建立基础设施。

#### 报告遗漏的关键阻塞点（必须解决）

| # | 阻塞点 | 所在位置 | 风险说明 |
| --- | --- | --- | --- |
| 1 | **默认站点集群是二元硬编码（`123` ↔ `LTX`）** | `CrossSiteActressResolver`、`CrossSiteCoverResolver`、`CrossSiteVersionResolver`、`DetailCrossSiteEnricher`、`CategoryRepository`、`CoverCacheManager`、`CoverUrlPolicy`、`MediaCache`、`MediaCacheIndex`、`OfflineDownloadManager`、`PlaybackCache`、`FollowedViewModel`、`ChannelScreen`、`ChannelViewModel`、`SearchScreen` 等多处 | 普遍存在 `if (siteId == LTXJAV_SITE_ID) DEFAULT_SITE_ID else LTXJAV_SITE_ID` 或 `siteId != LTXJAV_SITE_ID`。**若不做显式白名单守卫就直接把新站点传给共用/跨站链路，会被误当作 `123av` 处理**，触发错误的跨站补全与封面缓存策略 |
| 2 | **`PlaybackValidator` 仅认 HLS（`#EXTM3U`）** | [`PlaybackValidator.kt`](../../../app/src/main/java/com/av123/video/data/net/PlaybackValidator.kt) | 只检查响应前 2 KB 是否以 `#EXTM3U` 开头，渐进式 MP4 会被 100% 误判为不可播 |
| 3 | **离线下载与覆盖率缓存是纯 HLS 模型** | `OfflineDownloadManager.kt`、`MediaCache.kt`（`resolveAndSnapshotManifest`、`buildHlsDataSpecs`、`getOfflinePlaybackSource`、`hasLocalCachedSegmentAt`） | 均依赖 `.m3u8` 清单与分片列表；MP4 无法直接复用该离线链路 |
| 4 | **`buildMediaCacheKey` 未剥离 `v-acctoken`** | [`MediaCache.kt`](../../../app/src/main/java/com/av123/video/data/playback/MediaCache.kt) 的 `EPHEMERAL_AUTH_QUERY_PARAMS` | 跨次拉取详情页时若 `v-acctoken` 变更，同一影片 MP4 的 Range 缓存键会失配（另外 `DynamicAutoOrStagingDataSource` 遇到无长度上限的流式 MP4 会触发 `captureOverflowed`，跳过内存暂存） |
| 5 | `routeHeadersForUrl` 会同时注入 `Origin` | [`SiteRegistry.kt`](../../../app/src/main/java/com/av123/video/data/source/SiteRegistry.kt) | **✅ 已解除顾虑**：晚间跨网络复核已验证 `Origin: https://www.guru.porn` 对 `/get_file`、`d*.fpvcdn.com` 与裸域 `fpvcdn.com`（IPv4）均完全兼容 |
| 6 | **`HostAllowlist` 通配符不覆盖裸域与 `*.ahcdn.com` 二跳** | [`HostAllowlist.kt`](../../../app/src/main/java/com/av123/video/data/source/HostAllowlist.kt) | `*.fpvcdn.com` 无法匹配裸域 `fpvcdn.com`，且 IPv4 裸域二跳落在 `ip<9位>.ahcdn.com`（跨域新后缀）；`ahcdn.com` 建议真机验证稳定性后再决定是否静态放行 |

---

## 二、初步技术方案（面向 `123_exp_g`，保持开放）

> **定位说明**：本文只定义**架构边界、必须避开的硬坑与分阶段建议**；具体的类命名、文件拆分、UI 视觉细节、缓存策略与二期功能取舍刻意留白，交由后续实施的 AI 模型结合上下文与真机反馈自主权衡。

### 2.1 顶层定位：前端 `[123 | LTX | Guru]` 无缝横滑切换，后端按 `Workspace` 分库隔离

将「前端切换体感」与「底层数据隔离」彻底解耦（注：本决策覆盖 [`navigation-profile-refactor-plan.md`](../../plans/v2.2.0-navigation-profile-refactor/navigation-profile-refactor-plan.md) 第 2 节中“单站空间不展示 `SiteSwitcherPill`”的原约定，但完全保留其 `videohub.db` 零改动与分库隔离原则）：

- **前端统一三项切换 `[123 | LTX | Guru]`**：
  - 首页（`HomeScreen`）、分栏页（`ChannelsScreen`）与搜索页（`SearchScreen`）统一使用 `SiteSwitcherPill`（三格）与 `SiteHorizontalPager` 提供点按、滑块联动与无缝左右横滑体验（`SiteSwitcherPill` 与 `SiteHorizontalPager` 现有实现已支持任意数量站点，直接可用；`SearchScreen` 目前仅接入胶囊未接 `SiteHorizontalPager`，按需补一层横滑容器即可）。
  - 切换时只切活跃空间的状态引用并尽量预热/保留各页状态，**不要重建整个导航图**，避免横滑到第 3 页时卡顿。
  - 短标文案与窄屏（~360dp）顶栏 `BrandLogo + 3 格胶囊 + 右侧图标` 的宽度/内边距需协调处理，避免挤压或截断。
- **后端按 `siteId → workspaceId` 自动路由、分库隔离**：
  - `123` / `LTX` → `default` 空间（`videohub.db`，保留现有 `CrossSite*` 互查、封面/版本补全及共用历史/收藏/关注/备份）；
  - 新站点（Guru）→ 独立空间（示例占位 `workspaceId` 如 `space_g`，数据库为 `workspace_<workspaceId>.db`，独立的 `VideoRepository` / `History` / `Favorite` / `Followed` / `Search` / `Backup`，不触发跨站查询、不混用 TPDB）。
  - **无需额外空间切换按钮**：横滑或点按切到 `Guru` 时 `activeWorkspaceId` 自动切至 `space_g`，「关注 / 历史 / 收藏 / 我的 / 备份」及首页每页各自的「继续观看」均自动读写对应空间的库；切回 `123` / `LTX` 自动回到 `default`。
  - 全局偏好（外观、应用锁、播放器基础手势/倍速等）继续复用现有 `SettingsStore`。
- **默认空间（`default`）数据零侵入 & 跨站逻辑白名单化**：
  - `videohub.db` **不改表结构**；`default` 空间内部的 `VideoRepository` / `FeedRepository` / `CrossSite*` **依然只看见 `123` 与 `LTX`**。
  - **必须修正共用层二元硬编码判断**：将共用层（`CoverCacheManager`、`CoverUrlPolicy`、`MediaCache`、`MediaCacheIndex`、`OfflineDownloadManager` 等）中的 `!= LTXJAV_SITE_ID` / `else` 改为显式判断是否属于 `default` 双站（`123` / `LTX`），确保新站点**绝不会误入 `123 ↔ LTX` 跨站逻辑**或被误判为 `123av`。
- **留给实现者的开放空间**：
  - 空间注册表与容器切换的组织形式（例如应用启动时多容器映射 vs 按需懒加载独立空间容器）；
  - `SearchScreen` 补接 `SiteHorizontalPager` 时的搜索词同步与各空间搜索历史隔离方式；
  - 窄屏下 `SiteSwitcherPill` 三格短标（如 `Guru` / `G`）与字号/内边距细节；
  - `WorkspaceOverviewCard` 是否同步展示当前活跃空间标识（仅供状态感知，非必需切换入口），以及 `离线下载` / `观看统计` 是仅看当前空间还是支持全局分组聚合。

### 2.2 数据源适配层：独立 `VideoSite` 实现

- **推荐方向**：仿照 `LtxJavVideoDataSource` 新增独立数据源与解析器（不把 Guru 的 DOM 硬塞进 `JsoupSiteConfig` 的 `123av` 专属字段）。
- **必须满足的硬约束**：
  1. **防盗链透传**：`resolveDirectPlayback()` 必须携带详情页响应 `setCookies` 中的 `kt_acctoken` 与同源 `Referer`（`HttpResponse.setCookies` 已现成可用）；严禁服务端代解析。
  2. **已知站点陷阱兜底**：
     - 搜索分页自行拼 `/search/{kw}/{page}/`（排序页同理），绝不跟随第 1 页的 `a.next`；
     - 分页当前页只读 `a.current`，不读容器 `current` 属性；
     - 封面按 `src(非 data:) → data-src → data-original` 回退；
     - 卡片限定在视频列表容器内，并过滤 `.ourdreamai-native` 广告卡；
     - 严格区分 404（先判 HTTP 状态码，再防 `thumb-404` / `404_page`）；
     - 保留 `/networks/` 与 `/sites/` 的原始路径类型，禁用 `/models/top-rated/`、`/sites/top-rated/`、`/sites/most-popular/` 等坏排序路由；
     - **不直接信任 `/latest-updates/` 时间筛选路由参数**（5 个窗口返回同一列表）；如需时间筛选应本地按 JSON-LD `uploadDate` 过滤；
     - 观看数支持整数与 `K/M/B` 缩写，时长用正则提取时间段（兼容多语言前缀），发布时间优先读 JSON-LD `uploadDate` 并忽略恒坏的 `duration`；
     - **不要解析/重写 302 `Location` 参数**（裸域混用 `,` 与 `/` 分隔符），直接原样交给播放器跟随跳转。
  3. **多语种与脱敏**：全部解析逻辑基于 class / 结构 / URL 模式，不依赖英文文案；公开文档与提交信息保持中性简体中文表述。
- **留给实现者的开放空间**：
  - **首期 MVP 范围**：先打通首页、分类/榜单列表、搜索、详情、直解播放、静态相关推荐，还是首期一并接入 `/tags/`、创作者/厂牌索引筛选、`/get_related_videos.php` 翻页、`/search_suggestion.php` 联想；
  - **清晰度与 `Episode` 映射**：`<source>`（2 或 3 档）直接映射为 `Episode` 切换清晰度，还是另做清晰度选择器；默认选 `720p` 还是记忆用户偏好；
  - **`Cookie` 管理方案**：沿用手动从 `Set-Cookie` 提取 `kt_acctoken` 填入 `PlaybackSource.headers["Cookie"]`（改动最小、无全局副作用），还是引入按域隔离的内存 `CookieJar`（更贴合浏览器同会话行为，需确保不影响 `123`/`LTX`）；
  - **配置加载方式**：将新站点作为独立配置加入配置包，还是给 `SiteConfig` 增加 `workspaceId` / `hiddenFromDefault` 等隔离属性（注意兼容现有远程配置与旧版缓存）；
  - **语言前缀**：是否默认启用 `/zh/`，或留作空间级偏好。

### 2.3 播放、校验与缓存层（渐进式 MP4）

- **必须满足的硬约束**：
  1. **白名单补全**：`mediaHosts` 建议同时包含 `img.guru.porn`、`cast.guru.porn`、`*.fpvcdn.com`、裸域 `fpvcdn.com` 以及 `*.ahcdn.com`（2026-12-25 真机 Media3 已确认最新第 1–3 条 `720p`/`480p` 均走 `fpvcdn.com → ip*.ahcdn.com` 且 IPv4 下 `206` + Seek 正常；若 WebView/校验/缓存/下载路径接触最终地址，只配 `*.fpvcdn.com` 会漏拦截）。
  2. **`PlaybackValidator` 适配非 HLS 与超时放宽**：按流类型区分校验逻辑——HLS 继续看 `#EXTM3U`；MP4 通过 `Range` / `Content-Type: video/mp4` / `ftyp` / `Content-Range` 等特征校验，或对明确的非 HLS 直解源走专用判定，避免 100% 误杀。**特别注意**：当前 `PlaybackValidator` 默认超时仅 `6s/6s/8s`，而真机代理下裸域 `fpvcdn.com → ip*.ahcdn.com` 的 `open` 耗时实测达 **12.6 s**（`d*` 约 5.2 s），必须为 Guru 或 MP4 校验适当放宽超时（建议 20–30 s，与 `HttpClient` 一致），否则会把可播源误判失败。
  3. **签名时效、`403 'Wrong IP'` 与默认清晰度策略**：
     - CDN 直链 1 小时 TTL + 绑 IP；裸域 `fpvcdn.com` 严格比对来源 IP，在 IPv6 轮换网络下会返回 `403 'Wrong IP'`（此时重刷详情页 cookie 也无效），在固定 IPv4 真机代理下可稳定走通 `ip*.ahcdn.com`（`206`）；
     - 不要把 302 后的 CDN 直链长期持久化；
     - 默认清晰度仍优先沿用详情页 `720p`（虽然最新 1–3 条 `720p` 也会落裸域，但老片/常规片 `720p` 主要走更快的 `d*` 节点）；**不要把 `/embed/{id}/` 当可靠降级兜底**；
     - 播放器遇 `403` 时应区分原因：普通鉴权失效重拉一次详情页刷新 `kt_acctoken` 与 `v-acctoken`；若响应体为 `'Wrong IP'`，直接停止重试并提示用户切换清晰度或网络，防止死循环。
  4. **缓存键卫生**：若让渐进式 MP4 走 `MediaCache`，需把 `v-acctoken` 纳入 `EPHEMERAL_AUTH_QUERY_PARAMS`（或单独设计 MP4 缓存键），避免同一片跨次取流缓存失配；同时关注大文件 MP4（数百 MB–1.5 GB）与 `exo-media` 空间预算的关系。
- **留给实现者的开放空间**：
  - **首期缓存/离线策略**：首期是否明确「在线直播为主，暂不开放 Guru 离线下载」（避免为 MP4 大改造 `OfflineDownloadManager`），仅保留后续扩展接口；还是评估引入独立 MP4 Range/下载器方案；
  - **`PlaybackCache` 策略**：对该空间是缩短 TTL 缓存 `/get_file` 入口，还是直接关闭持久化、每次点播现拉详情页（额外仅约 0.5–1.5 s，换取最新 token 与 cookie）；
  - **首帧与预览优化**：是否利用 `embed/{id}/` 做降级或预览，是否利用 `data-preview` 或雪碧图做增强（均为可选）。

### 2.4 建议的推进阶段（参考顺序）

1. **阶段 0 — 真机精简验证（✅ 2026-12-25 已通过）**
   - 在 USB 连接的 Android 真机（当前日常代理、IPv4 出口）上以 Media3 `DefaultHttpDataSource`（`setAllowCrossProtocolRedirects(true)`，携带 `kt_acctoken` + 同源 `Referer`/`Origin`，原样跟随 302）实测通过：
     - **常规 `d*` `720p`（Most Recent 第 4 条）**：首段 `0–65535` → `206`（`Angie` / `video/mp4`，`ftyp=true`，`open` 5.2 s）；1 MiB Seek → `206`（`open` 4.8 s）。
     - **裸域 `480p`（Most Recent 第 1 条）**：`fpvcdn.com → ip*.ahcdn.com` 首段 `0–65535` → `206`（`nginx/1.22.0` / `video/mp4`，`ftyp=true`，`open` 12.6 s）；1 MiB Seek → `206`（`open` 8.9 s）。未出现 `403 'Wrong IP'`，跨域请求头转发无异常。
     - **新观察**：首页 Most Recent 第 1–3 条的 `720p` 与 `480p` **均**落裸域（并非仅限 `480p`）；详情页抓取偶发 1 次代理超时，重试后成功。
   - **已敲定决策**：① 白名单需覆盖 `*.fpvcdn.com`、`fpvcdn.com` 与 `*.ahcdn.com`；② `PlaybackValidator` / 播放器连接与读取超时须放宽至 20–30 s（避开 `6s/8s` 误超时）；③ 保留 IPv6 轮换网络下的 `'Wrong IP'` 熔断提示逻辑；④ **可直接进入阶段 1 开发**。
2. **阶段 1 — 最小多空间隔离骨架与前端三项无缝切换（`exp/profile-refactor-g`）**
   - 建立最小 `Workspace` 定义与分库机制（`videohub.db` 不动，新空间用 `workspace_<id>.db`）；首页、分栏、搜索页接入 `[123 | LTX | Guru]` 三项胶囊与横滑并自动联动活跃空间（`SearchScreen` 补横滑容器）；收口共用层的 `!= LTX` / `else` 二元判断为显式白名单，确保 `default` 空间内部只看见 `123` 与 `LTX`、行为 100% 不变。
3. **阶段 2 — Guru 只读数据源与本地样本单测**
   - 实现列表/搜索/详情/直解解析器；直接基于 [`guru-fixtures/`](./guru-fixtures/) 编写 JVM 单元测试覆盖全部已知陷阱（分页 `a.current`、搜索第 1 页陷阱、三种封面属性、广告卡过滤、404 分级、双命名空间、缩写观看数、JSON-LD `uploadDate`）。
4. **阶段 3 — MP4 播放链路打通与真机端到端验收**
   - 完成 `HostAllowlist`、`PlaybackValidator`、`v-acctoken` 缓存键、`403` 重刷等最小改动；真机验证起播、拖动 seek、切清晰度、弱网/断连恢复、应用锁遮罩与后台/画中画行为。
5. **阶段 4 — 按需扩展**
   - 根据实际使用体验决定是否补充：自动补全联想、标签/创作者筛选、相关推荐分页加载、空间级统计聚合、MP4 离线缓存等。

---

## 三、自查与验收重点

- [ ] **默认空间零回归**：`123` + `LTX` 的首页/搜索/分栏切换体验、跨站封面/版本/创作者补全、历史/收藏/关注、备份导出均未受影响，`videohub.db` 零 schema 变更。
- [ ] **前端横滑与空间隔离验证**：首页、分栏、搜索页的三格胶囊与左右横滑流畅且不重建导航栈（窄屏顶栏无挤压/截断）；切到新空间后「关注 / 历史 / 收藏 / 我的 / 备份」及继续观看自动读写独立库，不影响 `default` 空间，且不会误触发 `123 ↔ LTX` 跨站逻辑。
- [ ] **弹窗与应用锁规范**：任何新增空间切换或错误提示弹窗均使用 `AppModalOverlays.kt` 封装组件，无裸调用残留。
- [ ] **播放关键边界**：正常 `d*.fpvcdn.com` 节点可播、可 seek、可切档；默认优先 `720p` 且不把 `/embed/` 当可靠兜底；遇普通 `403` 能刷新一次 token/cookie；裸域 `fpvcdn.com` `'Wrong IP'` 直接熔断提示切换清晰度/网络、不死循环；`PlaybackValidator` 不会把 MP4 误判为不可播；302 `Location` 原样交给播放器、不做参数拆解重写。
- [ ] **工程规范与校验**：提交信息与公开文档使用简体中文并保持中性表述；若涉及大文件改动，按仓库规范先评估并拆分提交。
