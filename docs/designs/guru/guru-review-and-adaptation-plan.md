# `docs/designs/guru` 有效性审查与初步适配方案（面向 `123_exp_g`）

> 审查与起草日期：2026-12-25
> 审查对象：[`guru-analysis.md`](./guru-analysis.md)（v2，2026-12-17）及 [`guru-fixtures/`](./guru-fixtures/README.md)
> 目标分支：`exp/profile-refactor-g`（`C:/test_code/123_exp_g`，`661eb71`）
> 关联文档：[`navigation-profile-refactor-plan.md`](../../plans/v2.2.0-navigation-profile-refactor/navigation-profile-refactor-plan.md)
> 核验方式：多轮只读 HTTP 实测（含重试、会话复用、跨影片对照）+ 目标分支代码逐项核对，**未修改任何项目源码**。

---

## 一、`docs/designs/guru` 有效性审查结论

### 1.1 总体判断

- **站点侧主体结论仍然有效**（核心抓取链路、DOM 选择器、防盗链机制、路由陷阱与 404 分级均复现一致）。
- **发现 2 项站点侧新变化/异常**（均经多轮复核确认，其中裸域 `fpvcdn.com` 的 `403 'Wrong IP'` 直接影响播放成功率与白名单配置）。
- **发现多处代码侧前提已过时或遗漏关键阻塞点**：报告基准停留在 2026-12-17，未覆盖当前 `exp/profile-refactor-g` 的多空间重构方向、`HttpResponse.setCookies` 已落地现状、`123`/`LTX` 二元硬编码、以及播放器/校验器/离线下载的纯 HLS 假设。

---

### 1.2 站点侧逐项复核结果

#### A. 确认失效或发生变化的项目（多轮复核）

| # | 原报告结论 | 2026-12-25 复核结果 | 证据与复核过程 | 影响 |
| --- | --- | --- | --- | --- |
| 1 | 302 CDN 域名恒为 `d{6位数字}.fpvcdn.com`，`Server: Angie`，建议 `mediaHosts` 只配 `*.fpvcdn.com` | **不完整 / 存在裸域变体**。部分影片及部分 `/embed/` 源会 302 到**裸域 `fpvcdn.com`**（响应头 `Server: cloudflare`，路径仅含 `key/end/ip`，缺失 `country/speed/buffer/reftag`），且在同会话请求下返回 **`403`（8 字节 `text/plain`，正文 `'Wrong IP'`）** | 第 2–5 轮复核：① 某最新影片（`uploadDate: 2026-12-24`）3 档详情源与 embed 源全部 302 到裸域 `fpvcdn.com` → `403 'Wrong IP'`；② 另两部影片详情 `720p` 302 到 `d494211.fpvcdn.com`（Angie，`206 video/mp4`，含 `ftyp`）正常；其中一部的 embed 302 仍落到裸域 `fpvcdn.com`，另一部 embed 落到 `d923341.fpvcdn.com` | **高**。`HostAllowlist` 中 `*.fpvcdn.com` **不匹配**裸域 `fpvcdn.com`；且需在真机固定网络确认 `'Wrong IP'` 是出口 IPv4/IPv6 双栈差异还是站点侧资产故障 |
| 2 | `/latest-updates/` 时间筛选分页异常：`this-week`/`this-month` 的 `/3/` 硬 404；`3-days`/`3-months`/`6-months` 仅 2 页且第 2 页与第 1 页重叠 11 条 | **当前已不可复现**。5 个时间筛选（`3-days`、`this-week`、`this-month`、`3-months`、`6-months`）第 1/2/3 页均返回 `200`，分页器均显示 `1–5`，且 `ov12=0`、`ov23=0`（`3-days/3` 仅 4 条，其余 `/3/` 均为 25 条） | 第 2 轮发现 `this-week/3` 返回 `200` 与 `3-months` 零重叠后，第 3 轮对全部 5 个时间筛选分别抓取 p1/p2/p3 交叉核对 | **低**。原结论已随时间/站点调整失效，但客户端仍建议对翻页结果按 `slug` 去重作为防御 |
| 3 | `guru-analysis.md` §6.3 末尾称“仍沿用初版 14 个片段，本版新增结论尚未生成 fixture 文件” | **文档内部过时/不一致** | `guru-fixtures/README.md` 与实际目录均已包含 **26 个样本文件 + README（共 27 个）** | **低**。编写单测时可直接使用现有样本，无需重复抓取 |

> **说明（非失效，属正常数据增长）**：`/latest-updates/` 总页数 `6474 → 6485`、`/models/` `771 → 773`、`/tags/` `1985 → 1988`、`/sitemap.xml` 子图 `374 → 375`；`/categories/` 仍为 `354`、`/sites/` 仍为 `34` 页。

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
| Embed 降级通道 | ✅ 有效 | 约 3.8 KB；3 档仍复用同一文件，`4K/720p/480p` 的 `reftag` 全部落到 `_480.mp4` |
| `/get_file` 防盗链矩阵 | ✅ 有效 | 带 `kt_acctoken` + 同源 Referer → `302`；带 `kt_acctoken` + 无 Referer → `302`；缺 cookie → `403`；外站 Referer → `403`；伪造 cookie → `403`；去 `v-acctoken` → `403` |
| CDN 直链 Range（正常节点） | ✅ 有效 | `d494211.fpvcdn.com` 支持 `206` / `200`，`video/mp4`，首部含 `ftyp`，`end - now ≈ 3600s` |
| 图片 / 预览片 CDN | ✅ 有效 | `img.guru.porn` 与 `cast.guru.porn` 带外站 Referer 仍 `206` |
| 404 分级 / RSS / Sitemap / JS | ✅ 有效 | 硬 404（459 B，JS 跳 `404.php`）、软 404（248 KB，含 `thumb-404` 与推荐块）、embed 404（314 B）、`/login/` 0 B 404、`/upgrade/` 0 B 403；`/rss/` XML 12 条、`/rss/models/2/` 仍返回 HTML；`/js/main.js` `200` |

> **网络波动提示**：首轮探测使用 `urllib` 时遇到若干 `IncompleteRead` / 连接中断；改用带重试的 `requests.Session` 后第二轮全部正常（单页耗时约 `1.0–1.8 s`）。提示客户端侧保留合理的超时（20–30 s）与有限重试策略是必要的。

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
| 5 | **`routeHeadersForUrl` 会同时注入 `Origin`** | [`SiteRegistry.kt`](../../../app/src/main/java/com/av123/video/data/source/SiteRegistry.kt) | 报告只测了 `Referer` 未测 `Origin`；需要在真机核实 `Origin` 对 `/get_file` 与 `fpvcdn.com` 是否兼容 |
| 6 | **`HostAllowlist` 通配符不覆盖裸域** | [`HostAllowlist.kt`](../../../app/src/main/java/com/av123/video/data/source/HostAllowlist.kt) | `*.fpvcdn.com` 无法匹配实测出现的裸域 `fpvcdn.com` |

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
     - 观看数支持整数与 `K/M/B` 缩写，时长用正则提取时间段（兼容多语言前缀），发布时间优先读 JSON-LD `uploadDate` 并忽略恒坏的 `duration`。
  3. **多语种与脱敏**：全部解析逻辑基于 class / 结构 / URL 模式，不依赖英文文案；公开文档与提交信息保持中性简体中文表述。
- **留给实现者的开放空间**：
  - **首期 MVP 范围**：先打通首页、分类/榜单列表、搜索、详情、直解播放、静态相关推荐，还是首期一并接入 `/tags/`、创作者/厂牌索引筛选、`/get_related_videos.php` 翻页、`/search_suggestion.php` 联想；
  - **清晰度与 `Episode` 映射**：`<source>`（2 或 3 档）直接映射为 `Episode` 切换清晰度，还是另做清晰度选择器；默认选 `720p` 还是记忆用户偏好；
  - **`Cookie` 管理方案**：沿用手动从 `Set-Cookie` 提取 `kt_acctoken` 填入 `PlaybackSource.headers["Cookie"]`（改动最小、无全局副作用），还是引入按域隔离的内存 `CookieJar`（更贴合浏览器同会话行为，需确保不影响 `123`/`LTX`）；
  - **配置加载方式**：将新站点作为独立配置加入配置包，还是给 `SiteConfig` 增加 `workspaceId` / `hiddenFromDefault` 等隔离属性（注意兼容现有远程配置与旧版缓存）；
  - **语言前缀**：是否默认启用 `/zh/`，或留作空间级偏好。

### 2.3 播放、校验与缓存层（渐进式 MP4）

- **必须满足的硬约束**：
  1. **白名单补全**：`mediaHosts` 必须包含 `img.guru.porn`、`cast.guru.porn`、`*.fpvcdn.com`，并考虑裸域 `fpvcdn.com`（至少不要被误拦截后无法诊断）。
  2. **`PlaybackValidator` 适配非 HLS**：按流类型区分校验逻辑——HLS 继续看 `#EXTM3U`；MP4 通过 `Range` / `Content-Type: video/mp4` / `ftyp` 等特征校验，或对明确的非 HLS 直解源走专用判定，避免 100% 误杀。
  3. **签名时效与 `403` 恢复**：
     - CDN 直链 1 小时 TTL + 绑 IP，且实测裸域 `fpvcdn.com` 可能返回 `403 'Wrong IP'`；
     - 不要把 302 后的 CDN 直链长期持久化；
     - 播放器遇 `403` 时应尝试重新拉取一次详情页刷新 `kt_acctoken` 与 `v-acctoken`；若刷新后仍命中同一失败原因（如 `'Wrong IP'`），应及时报错提示而非无限重试。
  4. **缓存键卫生**：若让渐进式 MP4 走 `MediaCache`，需把 `v-acctoken` 纳入 `EPHEMERAL_AUTH_QUERY_PARAMS`（或单独设计 MP4 缓存键），避免同一片跨次取流缓存失配；同时关注大文件 MP4（数百 MB–1.5 GB）与 `exo-media` 空间预算的关系。
- **留给实现者的开放空间**：
  - **首期缓存/离线策略**：首期是否明确「在线直播为主，暂不开放 Guru 离线下载」（避免为 MP4 大改造 `OfflineDownloadManager`），仅保留后续扩展接口；还是评估引入独立 MP4 Range/下载器方案；
  - **`PlaybackCache` 策略**：对该空间是缩短 TTL 缓存 `/get_file` 入口，还是直接关闭持久化、每次点播现拉详情页（额外仅约 0.5–1.5 s，换取最新 token 与 cookie）；
  - **首帧与预览优化**：是否利用 `embed/{id}/` 做降级或预览，是否利用 `data-preview` 或雪碧图做增强（均为可选）。

### 2.4 建议的推进阶段（参考顺序）

1. **阶段 0 — 真机网络确认（前置）**
   - 在真机（Wi-Fi 与移动网络各一次）核实：裸域 `fpvcdn.com` 的 `403 'Wrong IP'` 是否仍出现（区分双栈 IPv4/IPv6 差异与站点节点故障），以及携带 `Origin` 头请求 `/get_file` 与 `fpvcdn.com` 是否正常。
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
- [ ] **播放关键边界**：正常 `d*.fpvcdn.com` 节点可播、可 seek、可切档；遇 `403` 能刷新一次 token/cookie；裸域 `fpvcdn.com` `'Wrong IP'` 失败可控、不死循环；`PlaybackValidator` 不会把 MP4 误判为不可播。
- [ ] **工程规范与校验**：提交信息与公开文档使用简体中文并保持中性表述；若涉及大文件改动，按仓库规范先评估并拆分提交。
