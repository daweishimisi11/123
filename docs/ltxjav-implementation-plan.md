# LtxJav (`https://ltxjav.com`) 适配改造计划

> 规划日期：2026-11-30（已于 2026-12-01 对齐最新重构架构）  
> 文档状态：已完成架构对齐与 5 阶段核心改造，并纳入 Compose 稳定性配置与全量验证。  
> 技术调研依据：[ltxjav-analysis.md](file:///c:/code/123_android/docs/ltxjav-analysis.md)、[ltxjav-fixtures/](file:///c:/code/123_android/docs/ltxjav-fixtures/)。

---

## 一、已对齐的核心架构决策汇总

1. **全局显式 `siteId` 与存储隔离（无历史包袱最优方案）**
   - `Video`、`Actress`、`VideoVersionLink`、`HomeFeed`、`CategoryPage`、`IndexEntry` 统一显式持有 `siteId`（`"123av"` / `"ltxjav"`），`video.id` 保持纯粹站点 `slug`（如 `"snos-461"`），不再拼接前缀。
   - 导航契约收敛在 [VideoHubNavGraph.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/navigation/VideoHubNavGraph.kt) 与 [VideoHubNavigation.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/navigation/VideoHubNavigation.kt)：`Routes.DETAIL = "detail/{siteId}/{videoId}?autoPlay={autoPlay}"`、`Routes.CHANNEL = "channel?siteId={siteId}&title={title}&path={path}"`。
   - Room 升级至 **v4 (`MIGRATION_3_4`)**：`watch_history`、`favorites`、`favorite_group_items` 重建为 `(siteId, videoId)` 复合主键；[PageCacheStore.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/repository/PageCacheStore.kt) 的 `cacheKey` 按 `{siteId}:...` 命名空间隔离；媒体缓存键抽离为无 Media3 `@UnstableApi` 依赖的 [MediaStorageKeys.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/playback/MediaStorageKeys.kt)（`123av` 保持原 `videoId` 兼容，其余站采用 `"$siteId:$videoId"`），由 [MediaCache.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/playback/MediaCache.kt)、[MediaCacheDataSources.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/playback/MediaCacheDataSources.kt)、[MediaCacheIndex.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/playback/MediaCacheIndex.kt)、[OfflineCoverStore.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/playback/OfflineCoverStore.kt) 与 [OfflineDownloadManager.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/playback/OfflineDownloadManager.kt) 协同隔离分片、离线清单、离线封面与分集进度。
2. **多站点注册表与配置演进（面向 N 站点扩展）**
   - [site-config.json](file:///c:/code/123_android/app/src/main/assets/site-config.json) 升级为 `schemaVersion = 2` 多站 Bundle（包含 `123av` 与 `ltxjav` 配置），[SiteConfigLoader.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/SiteConfigLoader.kt) 同时兼容解析旧版 v1 单站远程下发以局部更新对应站点。
   - 新增 [SiteRegistry.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/SiteRegistry.kt)，将 `JsoupSiteConfig`、`HostAllowlist`、`VideoSite`（含 `JsoupSiteAdapter` 与 `LtxJavVideoDataSource`）以及目标域名 `routeHeadersForUrl` 策略内聚绑定到每个 `siteId`。
3. **跨站 Header 路由**
   - 按目标 URL 域名路由请求头：`123av` 及关联媒体域维持既有 `Referer`/`Origin` 策略；`ltxjav.com` 与 `media*.ltxjav.com` 直出 `HttpClient.DEFAULT_USER_AGENT` 与 `Accept-Language`，不伪造多余干扰头。
4. **全局激活站点与首页/分栏/搜索联动**
   - 在 [SettingsStore.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/prefs/SettingsStore.kt) 持久化 `activeSiteId`（并在 `StartupSettings` 同步镜像供容器冷启动初始化）。在顶栏通过独立组件 [SiteSwitcherPill.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/components/SiteSwitcherPill.kt) 切换 `[123av | LTX]` 后，首页 `HomeScreen`、分栏 `ChannelsScreen` 与搜索 `SearchScreen` 统一跟随当前激活站点（搜索页亦支持顺手切站重试）。
   - LTX 模式下 `HomeFeed` 扩展通用附加区块：**`All` 态依次展示 `Jasna LTX Restored` 与 `Uncensored`（隐藏 `New Videos` 板块）**，卡片懒加载优先读 `src` 再回退 `data-src`；`Top Idols` 与 `Top Studios` 收敛至 `ChannelsScreen` 分栏及快捷横条；顶部 `CategoryChips` 由 `#topChipsRow` 动态驱动，点击即走 `/videos/list`（32 条/页）分页加载。
   - `ChannelFilter`：`duration` 暂不接入；`tag` 先做最小化单选支持，同时在 `FilterGroup` 预留 `maxSelections: Int = 1` 扩展点以便后续升级多选（最多 5 项）。
5. **视频直解优先抓流与跨站版本聚合**
   - LTX 播放解析先对 `https://ltxjav.com/embed/{slug}` 发起轻量 `GET`（~6.8 KB），正则提取 `jwplayer('vidPlayer').setup({ file: ... })` 并反转义 `\/` 为直链 `playlist.m3u8`；仅当未命中时回退至 [M3U8CaptureWebView.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/detail/M3U8CaptureWebView.kt) / [PlaybackResolver.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/detail/PlaybackResolver.kt)。
   - 详情页进入后**异步并发**检索对端站同番号版本并聚合进版本切换器：按钮文案保持纯版本语义（`123av` 保留 `有码版` / `无码版` / `无码流出`，`ltxjav` 使用 `LTX`，FC2 等无码片通过 `无码版` vs `LTX` 区分）；点击版本切换时**原地替换当前详情路由/状态**，不堆叠返回栈。
6. **跨站 `123av` 封面复用与防限流策略**
   - 在 Room v4 新增 `cover_mappings`（与 `actress_mappings`）持久化表；LTX 卡片与详情先消费 `CoverMappingCache`，未命中时先渲染 LTX 原封面（`/thumbnail/...` 或 `media6.ltxjav.com`）兜底，并将原封面保存在 `Video.fallbackCoverUrl`。
   - 后台以 **最大 2 并发 + 令牌桶限流（约 2~3 req/s，按番号去重、支持离屏取消）** 动态从 [SiteRegistry.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/SiteRegistry.kt) 读取 `123av` `baseUrl`（严禁硬编码域名）直探 `/cn/v/{slug}`；仅在**详情页**或 **`slug != 标准化番号`** 时额外兜底检索 `123av` `/cn/search?keyword={code}`。命中后写库并局部刷新 UI；未命中写入 **12 小时短时负缓存**。
7. **跨站女优映射与统一关注实体**
   - 以 LTX `/idol/{slug}` `#aliasOf`（或 `/ja/idol/{slug}` `h1`）中的日文原名经 `ActressNameNormalizer.normalizeJapaneseKana()` 归一化作为双站映射键（禁用英文 Slug 猜词），结果写入 Room `actress_mappings`。
   - `123av -> ltxjav` 通过日文原名直查 `/search/list?q={jpName}` 精确匹配 `idols[]`；`ltxjav -> 123av` 用归一化日文原名检索 `123av` 女优。
   - `FollowedActressEntity` 扩展为统一关注实体（保存 `normalizedJapaneseName` 与 `sitePathsJson` 映射），跨站共享关注状态；“我的关注”页同一女优合并仅展示 1 条（优先按当前激活站点拉取最新作品）。
8. **仓库职责分拆与 Compose 稳定性对齐（适配近期深度重构）**
   - 原单一 [VideoRepository.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/repository/VideoRepository.kt) 已按业务拆分为 [FeedRepository.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/repository/FeedRepository.kt)、[CategoryRepository.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/repository/CategoryRepository.kt)、[SearchRepository.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/repository/SearchRepository.kt)、[DetailRepository.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/repository/DetailRepository.kt) 与 [PlaybackCache.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/repository/PlaybackCache.kt)，`VideoRepository` 作为门面协调多站状态与兼容调用。
   - 为带 `List`/`Map`/`Set` 字段的 UI 状态与跨站模型（`HomeUiState`、`CategoryFilter`、`ChannelsUiState`、`ActressFeedState`、`FavoritesUiState`、`FavoritesFilter`、`StatsUiState`、`DiagnosticsData`、`CategoryPageState`、`SearchState`、`CrossSiteActressMatch`、`AppSettingsState`）补齐 `@Immutable` 注解，并在 [compose_compiler_config.conf](file:///c:/code/123_android/app/compose_compiler_config.conf) 注册跨站/仓库/配置/缓存不可变模型，避免无效重组。

---

## 二、分阶段详细改造与文件清单

### 阶段 1：配置、域名白名单与请求头路由
- **[修改]** [site-config.json](file:///c:/code/123_android/app/src/main/assets/site-config.json)
  - 升级为 `schemaVersion = 2` 多站列表，保留 `123av` 全部选择器并新增 `ltxjav` 条目（`id = "ltxjav"`、`baseUrl = "https://ltxjav.com/"`、`embedHosts = []`、`mediaHosts = ["media*.ltxjav.com"]`、`allowDynamicMediaHosts = true`、`sendSiteReferer = false`、`parserKind = "ltxjav"`）。
- **[修改]** [JsoupSiteConfig.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/JsoupSiteConfig.kt)
  - 为 `JsoupSiteConfig` 补充 `displayName`、`shortBadge`、`parserKind`、`sendSiteReferer` 等带默认值的多站字段；新增 `SiteConfigBundle` 序列化结构（`schemaVersion = 2, sites: List<JsoupSiteConfig>`）。
- **[修改]** [SiteConfigLoader.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/SiteConfigLoader.kt) 与 [SiteConfigStore.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/SiteConfigStore.kt)
  - 支持读取与校验多站 Bundle，同时向下兼容单站 v1 JSON（远程拉取返回 v1 时按 `id` 局部合并到多站注册表）。
- **[修改]** [HostAllowlist.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/HostAllowlist.kt) 与 [SiteUrls.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/SiteUrls.kt)
  - 验证并确保 `media*.ltxjav.com` 与同源 `ltxjav.com/embed/{slug}` 在 `isAllowedEmbed`、`isAllowedConfiguredMedia`、`isAllowedNavigation` 下的放行与私有 IP 防护一致。
- **[新增]** [SiteRegistry.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/SiteRegistry.kt)
  - 定义 `SiteRegistry` 与动态 `VideoSite` 工厂（按 `parserKind` 路由至 `JsoupSiteAdapter` 或 `LtxJavVideoDataSource`），提供 `allConfigs()`、`siteConfig()`、`siteFor()`、`allowlistFor()` 与 `routeHeadersForUrl()` 能力。
- **[修改]** [HttpClient.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/net/HttpClient.kt) 与 [VideoHubApp.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/VideoHubApp.kt)
  - 在共享 `OkHttpClient` 拦截器（同时作用于抓取与 Coil 图片加载）及 `AppContainer.dataSourceProbeFor(siteId)` 中接入 `HttpClient.siteHeaderRouter`（委托至 `SiteRegistry.routeHeadersForUrl`）：按目标 URL 域名决定是否注入 `123av` `Referer`/`Origin`；`ltxjav.com` 与 `media*.ltxjav.com` 仅保留标准 `User-Agent` 与 `Accept-Language`。
- **[修改]** [M3U8CaptureWebView.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/detail/M3U8CaptureWebView.kt) 与 [PlaybackResolver.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/detail/PlaybackResolver.kt)
  - `M3U8CaptureWebView` 从 `SiteRegistry` 读取视频所属 `siteId` 对应的站点配置、`HostAllowlist` 与 `sendSiteReferer` 策略；`PlaybackResolver` 在 `ltxjav` 回退走 WebView 嗅探时，回调的 `PlaybackSource.headers` 不强制塞入多余的跨站/防盗链干扰头（`WebViewSecurity.kt` 保持原有无头安全加固逻辑不变）。

---

### 阶段 2：`ltxjav` 数据源、解析器与直解抓流层
- **[修改]** [Models.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/model/Models.kt)
  - `Video`、`VideoVersionLink`、`HomeFeed`、`CategoryPage`、`IndexEntry` 补充 `siteId: String = DEFAULT_SITE_ID`、`extraSections: List<HomeSection> = emptyList()`（含标题、`morePath`、视频列表）以及 `FilterGroup.maxSelections: Int = 1`（预留多选扩展点）。
  - 在 `Video` 补充 `fallbackCoverUrl` 与 `isCoverResolvedFromPeer` 字段，支持渲染 LTX 兜底封面 → 平滑升级为 `123av` 高清封面。
- **[修改]** [VideoDataSource.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/VideoDataSource.kt)、[JsoupVideoDataSource.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/JsoupVideoDataSource.kt)、[JsoupDetailParser.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/JsoupDetailParser.kt)、[JsoupIndexParsers.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/JsoupIndexParsers.kt)、[JsoupSiteAdapter.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/JsoupSiteAdapter.kt)
  - `VideoSite` 新增 `siteId` 与可选直解播放契约 `suspend fun resolveDirectPlayback(video: Video, episodeIndex: Int = 0): PlaybackSource? = null`。
  - 重构拆分后的 `JsoupVideoDataSource`（列表/首页）、`JsoupDetailParser`（详情与静态推荐、版本链接 `siteId`）和 `JsoupIndexParsers`（索引/女优网格与头像）统一为解析出的全部模型填充 `siteId = config.id`（筛选与分页解析器 `JsoupListParsers.kt` 无需改动即可复用）。
- **[新增]** [LtxJavJsonModels.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/LtxJavJsonModels.kt)
  - 定义 `/videos/list`、`/search/list`、`/idols/list`、`/idol/media` 的 `@Serializable` DTO（含 `slug`, `title`, `thumbnail`, `player`, `dur`, `views`, `views_label`, `published_iso`, `ago`, `idol_name`, `user_name`, `avatar`, `total`, `totalPages`）。
- **[新增]** [LtxJavParsers.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/LtxJavParsers.kt)
  - 拆分纯本地 HTML/JSON 解析函数（脱离网络便于单测）：
    - 首页：解析 `#topChipsRow` 分类与标签、解析 `#restoredRow`（`Jasna LTX Restored`）与 `#uncensoredRow`（`Uncensored`），**过滤不展示 `#vidsRow`（`New Videos`）**；提取 `#studiosRow`（`a.hx-studio`）与 `#topIdolsRow`（`a.idol-card`）作为分栏/快捷条目；卡片封面统一 `src.ifBlank { data-src }`；
    - `/videos/list` JSON 与 `/videos` HTML 兜底解析（固定每页 32 条，解析 `sort`、`category`、`cat`、`studio`、`tag`、`country`、`series` 筛选结构，不解析 `duration`）；
    - `/search/list?q=` JSON 与 `/search` HTML（精确限定 `a.vid-card` 排除 `#searchIdolRow`，且强约束 `pagination = null`）；
    - `/idols/list` JSON 与 `/idol/{slug}` 详情（单次请求从 `#aliasOf` 提取日文原名并兼容 `/ja/idol/{slug}` 的 `h1` 兜底，解析 `/idol/media` 分页与头像 `/avatars/{user_name}.webp`）；
    - `/video/{slug}` 详情：解析 `.prop-row` 中的精确 `Code:` 与 `Released:`、`Type:`、`Studio:`、`a.pill-tag`、`div.deck-main`、`iframe#vidFrame`、`#vidPoster`（缺少详情结构标识的软 404 / 首页重定向页面返回 `null`，避免详情误渲染或跨站版本误判）；
    - `/embed/{slug}` 直解：匹配 `jwplayer('vidPlayer').setup({... file: "..." ...})` 并做 `\/` 与 `\u0026` 反转义拿到 `playlist.m3u8`。
- **[新增]** [LtxJavVideoDataSource.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/LtxJavVideoDataSource.kt)
  - 实现 `VideoDataSource`，串联 `HttpClient` 请求与 `LtxJavParsers`，实现 `resolveDirectPlayback()` 1 步直解 `/embed/{slug}`；`DetailViewModel` / [DetailScreen.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/detail/DetailScreen.kt) 优先调用 `resolveDirectPlayback()`，仅返回 `null` 或校验失败时才挂载 `M3U8CaptureWebView` 兜底。

---

### 阶段 3：跨站匹配、限流、仓库分拆与缓存隔离引擎
- **[新增]** [VideoCodeNormalizer.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/VideoCodeNormalizer.kt)
  - 统一提取并标准化番号（兼容 `.prop-row` `Code:`、`[Jasna LTX Restored CODE]` / `[CODE]` 标题前缀与 `{slug}`，剥离版本后缀得到归一化 `normalizedCode` 及请求用的 `canonicalSlug`）。
- **[修改]** [ActressNameNormalizer.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/ActressNameNormalizer.kt)
  - 抽取跨站通用日文名解析辅助方法（兼容 LTX `#aliasOf: Also known as: xxx` 与 `別名: xxx` 剥离前缀，统一经 `normalizeJapaneseKana()` 与 `normalizeActressMatchKey()` 输出匹配键）。
- **[修改]** [Entities.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/db/Entities.kt)、[Daos.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/db/Daos.kt)、[VideoHubDatabase.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/db/VideoHubDatabase.kt)、[LegacyDataMigrator.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/db/LegacyDataMigrator.kt)
  - 数据库升级至 **`version = 4`** 并导出 [4.json](file:///c:/code/123_android/app/schemas/com.av123.video.data.db.VideoHubDatabase/4.json)：
    - `MIGRATION_3_4` 重建 `watch_history`、`favorites`、`favorite_group_items` 为 `(siteId, videoId)` 复合主键；
    - 升级 `followed_actresses` 表新增 `primarySiteId`、`japaneseName`、`sitePathsJson`（按归一化女优实体合并关注态）；
    - 新增两张映射缓存表：`cover_mappings`（`normalizedCode`, `canonicalSlug`, `coverUrl123av`, `isNegativeHit`, `expiresAt`, `updatedAt`）与 `actress_mappings`（`normalizedJapaneseName`, `site123avPath`, `siteLtxPath`, `displayName`, `avatarUrl`, `isNegativeHit`, `expiresAt`, `updatedAt`）。
- **[新增]** [CrossSiteRateLimiter.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/crosssite/CrossSiteRateLimiter.kt)
  - 实现轻量协程并发闸门 + 令牌桶限流器（`maxConcurrency = 2`，最小间隔 350ms ≈ 2.8 req/s，按 key 去重 in-flight 任务，支持协程取消与后台共享结果落库）。
- **[新增]** [CrossSiteCoverResolver.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/crosssite/CrossSiteCoverResolver.kt)
  - 驱动 LTX 视频卡片与详情页封面异步补全：先查 `cover_mappings`（命中负缓存 TTL=12h 且未过期则跳过）→ 通过 `SiteRegistry` 动态读取 `123av` `baseUrl`（禁止硬编码域名），列表模式直探 `/cn/v/{slug}`，详情模式或 `slug != normalizedCode` 时允许二次回退 `/cn/search?keyword={code}` → 写库并更新 `Video.coverUrl` / `fallbackCoverUrl` / `isCoverResolvedFromPeer`。
- **[新增]** [CrossSiteVersionResolver.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/crosssite/CrossSiteVersionResolver.kt)
  - 详情页异步聚合对端版本：根据当前影片 `normalizedCode`，在 `123av` 检索同番号及其站内 `alternateVersions`（`有码版`/`无码版`/`无码流出`），并在 `ltxjav` 检索对应 `/video/{slug}`（版本标签 `LTX`），合并去重后回填详情状态。
- **[新增]** [CrossSiteActressResolver.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/crosssite/CrossSiteActressResolver.kt)
  - 基于日文原名实现双站女优解析与 `actress_mappings` 缓存：`123av -> ltxjav` 先补全 `/ja/actresses/{slug}` 日文名再去 `/search/list?q={jpName}` 精确匹配 `idols[]`；`ltxjav -> 123av` 从 `/idol/{slug}` `#aliasOf` 取日文名检索 `123av` 女优并校验 `normalizeActressMatchKey`。
- **[修改]** 分拆后的视频仓库家族：
  - [PageCacheStore.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/repository/PageCacheStore.kt)：按 `siteId` 隔离 `feed`、`cat:*`、`ch:*`、`detail:*` 磁盘缓存键并向下兼容无前缀旧缓存键；
  - [FeedRepository.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/repository/FeedRepository.kt)：维护多站 `feedsBySite`、`switchSite()`、SWR 静默刷新与 LTX 首页附加区块异步封面增强；
  - [CategoryRepository.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/repository/CategoryRepository.kt)：维护多站分类映射 `categoryPages` 与全站隔离分栏映射 `channelPagesBySite`（`siteId|path`）、精确女优翻页与列表封面增强；
  - [SearchRepository.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/repository/SearchRepository.kt)：管理 `SearchState(siteId, ...)`、搜索页就地切站重查与结果封面增强；
  - [DetailRepository.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/repository/DetailRepository.kt)：处理 `pendingDetailPaths`（`siteId|videoId`）、SWR 详情缓存、`resolveDirectPlayback()` 与 `enrichCrossSite()` 并发聚合封面与版本；
  - [PlaybackCache.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/repository/PlaybackCache.kt)：按 `siteId:videoId#episodeIndex` 隔离进程内播放源缓存；
  - [VideoRepository.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/repository/VideoRepository.kt)：作为门面协调上述 5 个子仓库、注入 `SiteRegistry` 与跨站解析器，并保留单站构造兼容重载供单测使用。
- **[新增/修改]** 业务数据与媒体存储隔离：
  - **[修改]** [FollowedActressRepository.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/repository/FollowedActressRepository.kt)、[HistoryRepository.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/repository/HistoryRepository.kt)、[FavoriteRepository.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/repository/FavoriteRepository.kt)、[BackupRepository.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/repository/BackupRepository.kt)（兼容导入无 `siteId` 旧备份默认 `"123av"`，保留现有隐私备份边界）；
  - **[新增]** [MediaStorageKeys.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/playback/MediaStorageKeys.kt)；**[修改]** [MediaCache.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/playback/MediaCache.kt)、[MediaCacheIndex.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/playback/MediaCacheIndex.kt)、[OfflineDownloadManager.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/playback/OfflineDownloadManager.kt)、[CacheManager.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/repository/CacheManager.kt)（[MediaCacheDataSources.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/playback/MediaCacheDataSources.kt) 消费已隔离的 `videoMeta.videoId`、[OfflineCoverStore.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/playback/OfflineCoverStore.kt) 基于 `coverUrl` SHA-256 哈希落盘，均天然兼容双站隔离无需修改）。

---

### 阶段 4：UI 切换入口（首页 / 视频页 / 女优页 / 全局路由与辅助页）
- **[修改]** [SettingsStore.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/prefs/SettingsStore.kt) 与 [VideoHubApp.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/VideoHubApp.kt)
  - 持久化 `activeSiteId` 并暴露 `switchActiveSite(siteId)` 与全部跨站解析器实例。
- **[修改]** [VideoHubNavGraph.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/navigation/VideoHubNavGraph.kt) 与 [VideoHubNavigation.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/navigation/VideoHubNavigation.kt)
  - `Routes.DETAIL`、`Routes.CHANNEL` 与全部 `onVideoClick(siteId, videoId)`、`onPlayVideoClick`、`onChannelClick`、`onOpenChannel` 回调统一携带 `siteId`；
  - `CompactShell` 与 `ExpandedShell` 传入 `onSwitchVersionNavigate`（`popBackStack()` + `navigate(...)` 原地替换详情），`listDestinations` 为 `ChannelScreen` 传入 `onSwitchActressSite` 实现女优跨站原地替换；[AppBottomBar.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/navigation/AppBottomBar.kt) 保持一级 Tab 无缝切换。
- **[新增/修改]** [SiteSwitcherPill.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/components/SiteSwitcherPill.kt)、[VideoCards.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/components/VideoCards.kt)、[HomeScreen.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/home/HomeScreen.kt)、[HomeViewModel.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/home/HomeViewModel.kt)
  - 顶栏通过 `SiteSwitcherPill` 展示紧凑 `[123av | LTX]` 切换器；`HomeViewModel` 监听 `activeSiteId` 切换并自动复位分类至 `All`；
  - `HomeContent` 支持渲染 `feed.extraSections`（LTX 首页展示 `Jasna LTX Restored` 与 `Uncensored` 且不渲染 `New Videos`），判空条件兼容 `feed.items.isEmpty() && feed.extraSections.isEmpty()` 防止 LTX 首页误判空态；`VideoCards` 卡片封面加载支持 `fallbackCoverUrl` 降级兜底。
- **[修改]** [ChannelsScreen.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/channels/ChannelsScreen.kt)、[ChannelScreen.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/channels/ChannelScreen.kt)、[ChannelComponents.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/channels/ChannelComponents.kt)、[ChannelVideoComponents.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/channels/ChannelVideoComponents.kt)
  - `ChannelsScreen` 顶栏嵌入 `SiteSwitcherPill` 随 `activeSiteId` 展示对应站点分栏；
  - `ChannelScreen` 使用 `key = "$resolvedSiteId|$path"` 绑定 `ChannelViewModel`，并在 `ActressHeroCard` 嵌入对端站点切换按钮（通过 `CrossSiteActressResolver` 异步解析日文原名匹配，命中后原地切换作品列表与统一关注态）。
- **[修改]** [DetailScreen.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/detail/DetailScreen.kt)、[DetailViewModel.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/detail/DetailViewModel.kt)、[DetailComponents.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/detail/DetailComponents.kt)
  - 详情页接入 `siteId` 与 `MediaStorageKeys` 隔离缓存；优先调用 `resolveDirectPlayback()` 1 步直解 LTX 流，未命中再自动降级 `M3U8CaptureWebView`；异步并发拉取跨站版本列表合并到版本切换器（`有码版` / `无码版` / `无码流出` / `LTX`）并支持原地无堆叠切换；自动补全并刷新 `123av` 封面。
- **[修改]** [SearchScreen.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/search/SearchScreen.kt)、[SearchViewModel.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/search/SearchViewModel.kt)、[FollowedScreen.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/followed/FollowedScreen.kt)、[FollowedViewModel.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/followed/FollowedViewModel.kt)、[HistoryScreen.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/history/HistoryScreen.kt)、[HistoryViewModel.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/history/HistoryViewModel.kt)、[FavoritesScreen.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/favorites/FavoritesScreen.kt)、[FavoritesViewModel.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/favorites/FavoritesViewModel.kt)、[FavoritesContent.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/favorites/FavoritesContent.kt)、[StorageDetailScreen.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/storage/StorageDetailScreen.kt)、[DiagnosticsScreen.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/diagnostics/DiagnosticsScreen.kt)
  - 搜索页跟随 `activeSiteId` 并在顶栏/结果区提供 `SiteSwitcherPill` 切站重试（处理 LTX 搜索 `pagination = null`）；关注页按 `activeSiteId` 聚合统一女优并优先拉取当前站新片；历史/收藏/存储明细页（`StorageDetailScreen`）统一使用 `MediaStorageKeys` 隔离键并在点击时透传 `siteId`；诊断页并发展示全部站点连通探测结果。
- **[修改]** [compose_compiler_config.conf](file:///c:/code/123_android/app/compose_compiler_config.conf) 与 UI 状态类 `@Immutable` 注解
  - 为 `HomeUiState`、`CategoryFilter`、`ChannelsUiState`、`ActressFeedState`、`FavoritesUiState`、`FavoritesFilter`、`HistorySection`、`StatsUiState`、`DiagnosticsData`、`CategoryPageState`、`SearchState`、`CrossSiteActressMatch`、`AppSettingsState` 补齐 `@Immutable`（同步在 [CategoryFilter.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/home/CategoryFilter.kt)、[HistoryList.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/history/HistoryList.kt)、[StatsViewModel.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/stats/StatsViewModel.kt) 生效），并在 `compose_compiler_config.conf` 收录跨站/配置/仓库/缓存/诊断不可变数据类型（含 `DiagnosticsMetricsSnapshot`），确保 Compose 编译期稳定。

---

### 阶段 5：单元测试、Fixture 与数据库迁移验证
- **[新增 Fixture]** 基于 [docs/ltxjav-fixtures/](file:///c:/code/123_android/docs/ltxjav-fixtures/) 整理置入 `app/src/test/resources/fixtures/ltxjav/`：
  - `home.html`、`category-videos.html`、`idols-list.html`、`idols-search.html`、`idol-detail.html`、`video-search.html`、`video-detail.html`、`embed-player.html`
  - 外加真实接口脱敏 JSON 样本：`videos-list.json`、`search-list.json`、`idols-list.json`、`idol-media.json`
- **[修改]** 既有兼容单测：
  - [SiteConfigStoreTest.kt](file:///c:/code/123_android/app/src/test/java/com/av123/video/data/source/SiteConfigStoreTest.kt)（以及兼容校验 [SiteConfigLoaderTest.kt](file:///c:/code/123_android/app/src/test/java/com/av123/video/data/source/SiteConfigLoaderTest.kt)、[HostAllowlistTest.kt](file:///c:/code/123_android/app/src/test/java/com/av123/video/data/source/HostAllowlistTest.kt)、[SiteFixtureContractTest.kt](file:///c:/code/123_android/app/src/test/java/com/av123/video/data/source/SiteFixtureContractTest.kt)、[HttpClientTest.kt](file:///c:/code/123_android/app/src/test/java/com/av123/video/data/net/HttpClientTest.kt)）
  - [VideoRepositoryDetailCacheTest.kt](file:///c:/code/123_android/app/src/test/java/com/av123/video/data/repository/VideoRepositoryDetailCacheTest.kt)、[FollowedActressRepositoryTest.kt](file:///c:/code/123_android/app/src/test/java/com/av123/video/data/repository/FollowedActressRepositoryTest.kt)、[FavoriteRepositoryTest.kt](file:///c:/code/123_android/app/src/test/java/com/av123/video/data/repository/FavoriteRepositoryTest.kt)（以及 [CategoryRepositoryTest.kt](file:///c:/code/123_android/app/src/test/java/com/av123/video/data/repository/CategoryRepositoryTest.kt)、[SearchRepositoryTest.kt](file:///c:/code/123_android/app/src/test/java/com/av123/video/data/repository/SearchRepositoryTest.kt)、[BackupCodecTest.kt](file:///c:/code/123_android/app/src/test/java/com/av123/video/data/repository/BackupCodecTest.kt)、[MediaCacheIndexTest.kt](file:///c:/code/123_android/app/src/test/java/com/av123/video/data/playback/MediaCacheIndexTest.kt)、[CategoryFilterTest.kt](file:///c:/code/123_android/app/src/test/java/com/av123/video/ui/screens/home/CategoryFilterTest.kt)、[DetailPlaybackPolicyTest.kt](file:///c:/code/123_android/app/src/test/java/com/av123/video/ui/screens/detail/DetailPlaybackPolicyTest.kt)）
- **[修改]** 既有 Android 仪器测试：
  - [VideoHubDatabaseMigrationTest.kt](file:///c:/code/123_android/app/src/androidTest/java/com/av123/video/data/db/VideoHubDatabaseMigrationTest.kt)（补充 `MIGRATION_3_4` 校验复合主键、存量默认值、以及 `cover_mappings`/`actress_mappings` 新表结构）
  - [PageCacheStoreTest.kt](file:///c:/code/123_android/app/src/androidTest/java/com/av123/video/data/repository/PageCacheStoreTest.kt)、[BackupRepositoryTest.kt](file:///c:/code/123_android/app/src/androidTest/java/com/av123/video/data/repository/BackupRepositoryTest.kt)
- **[新增单测]**
  - [LtxJavParsersTest.kt](file:///c:/code/123_android/app/src/test/java/com/av123/video/data/source/LtxJavParsersTest.kt)（覆盖首页跳过 `New Videos`、懒加载 `data-src`、`/videos/list`、`/search/list` 无分页、`.prop-row` 与 `/embed/{slug}` `jwplayer` 直解）
  - [VideoCodeNormalizerTest.kt](file:///c:/code/123_android/app/src/test/java/com/av123/video/data/source/VideoCodeNormalizerTest.kt)（覆盖 `SNOS-461`、`[Jasna LTX Restored SNOS-461]`、`fc2-ppv-4025269`、`91kcm-145`）
  - [CrossSiteCoverResolverTest.kt](file:///c:/code/123_android/app/src/test/java/com/av123/video/data/crosssite/CrossSiteCoverResolverTest.kt)（验证 2 并发限流、去重、负缓存 12h 拦截与 `123av` 封面回写刷新）
  - [CrossSiteVersionAndActressResolverTest.kt](file:///c:/code/123_android/app/src/test/java/com/av123/video/data/crosssite/CrossSiteVersionAndActressResolverTest.kt)（验证 `无码版` vs `LTX` 聚合与 8 组长音/别名日文名归一化跨站匹配）
