# Guru 接入跨对话交接状态板

> 每批执行完成后必须更新本文件（状态、提交哈希、实测结果、遗留问题与下批注意事项），供下一个独立对话无缝接续。

## 当前基线

- **规划日期**：2026-12-27
- **起点分支 / 提交**：`main` @ `7172292`（v2.4.0 液态玻璃 UI 与性能优化后）
- **规划时已知工作区未提交项**：`docs/plans/v2.4.0-liquid-glass-explore/PROGRESS.md`、`VERIFY.md`、`docs/plans/liquid-glass-performance-followup/`（与 Guru 接入无关，执行时勿误提交）
- **真机验证证据**：统一归档于 `verify/verify-batch*/`（已由 `.gitignore` 忽略，仅本地留存，不随代码提交）

## 批次进度总表

| Batch | 名称 | 状态 | 提交哈希 | 门禁验证 | 真机验收 | 备注 |
| --- | --- | --- | --- | --- | --- | --- |
| Batch 1 | 边界重构与多空间分库骨架 | 已完成 | `9905eae` / `9758523` | 全套通过（837/837 单测 + androidTest/release 编译 + lintDebug） | 无需真机 | 拆出 4 个纯工具文件；新增 `SiteCapabilities`、`WorkspaceRegistry`、`WorkspaceContainer`（`space_guru.db`）、`GuruStubVideoDataSource`；收口全仓二元站点判断；`assets/site-config.json` 预留 `guru`（`enabled = false`） |
| Batch 2 | Guru 只读数据源与全量解析单测 | 已完成 | `bcbff4c` | 全套通过（860/860 单测 + release 编译 + lintDebug） | 无需真机 | 新增 `GuruModels.kt`、`GuruParsers.kt`、`GuruVideoDataSource.kt`（移除 `GuruStubVideoDataSource.kt` 并接入 `SiteRegistry`）；覆盖 26 份 fixture 与全部已知陷阱（23 项新单测） |
| Batch 3 | MP4 在线播放、独立 TPDB 与 UI 接入 | 已完成 | `a170091` / `9e58518` / `aa2ba1f` | 全套通过（869/869 单测 + androidTest/release 编译 + lintDebug + 弹窗扫描） | 真机通过（`b67bb66c` / `com.av123.video.glass.debug`，0 崩溃） | 启用 `guru`、MP4 校验/403/`Wrong IP` 分流、离线置灰提示、三格横滑 + 双库隔离、`16:9` 封面/历史/收藏、`WESTERN` TPDB 自动补全、`LazyRow`+`animateItem()`；真机修复 5 项验收问题并复测通过 |
| Batch 4 | 全量浏览与检索功能补齐 | 已完成 | `92f6b0e` / `7d1922b` | 全套通过（876/876 单测 + androidTest/release 编译 + lintDebug + 弹窗扫描 + assembleDebug） | 真机通过（`b67bb66c` / `com.av123.video.glass.debug`，0 崩溃） | 标签/创作者筛选/厂牌与网络双命名空间/搜索联想/相关推荐翻页/独立 TPDB 手动重选与头像；真机复测全部通过 |
| Batch 5 | 统计总览、合并备份与三站等宽图标 | 已完成 | `30d3289` / `3bb654b` / `835511a` / `6fc6417` | 全套通过（899/899 单测 + androidTest/release 编译 + lintDebug + assembleDebug + 弹窗扫描） | 真机通过（`b67bb66c` / `com.av123.video.glass.debug`，0 崩溃） | 新增跨空间统计总览 Tab、`BackupBundle` 双空间合并备份与旧版单库兼容、`SiteSwitcherIcons` 三站字标图标（`123` / `LTX` / `GRU` 自然等比）；审阅收尾修复见 `6fc6417` |
| Batch 6 | MP4 Range 缓存与整片离线下载器 | 已完成 | `7796c2c` / `4e60aeb` / `5824a2e` / `91ce4f0` / `fbac27c` | 全套通过（911+2 新增单测 + androidTest/release 编译 + lintDebug + assembleDebug + 弹窗扫描） | 真机通过（`b67bb66c` / `com.av123.video.glass.debug`，0 崩溃） | 接入站点级 `ephemeralQueryParams`、完成在线 Range 缓存评估、实现独立 `Mp4DownloadManager` 整片下载（不做时间段下载）；真机修复 `callTimeout` 30s 中断（P0）与无编号 slug 前缀（P2），137.9 MB 整片下载/暂停/强杀续传/离线播放/清理闭环全通 |
| Batch 7 | MP4 多线程分片下载（可选增强） | 已完成 | `4ca7f81` / `1565786` / `3eadd83` | 全套通过（932/932 单测 + androidTest/release 编译 + lintDebug + assembleDebug + 弹窗扫描） | 真机通过（`b67bb66c` / `com.av123.video.glass.debug`，0 崩溃） | 开工前双节点 1/2/4 线程实测确认提速且 0 次 `403`/`429`/`'Wrong IP'`；实现默认不勾选、记住开关与 `2/4/8/16/32` 档位（默认 `4`）、302 预解析、`.part.{index}` 分片精确对账与合并、single-flight `403` 刷新；真机 4 线程稳态提速 **3.34×**（`210.8 → 704.6 KB/s`），强杀续传、`ftypisom` 与 `sha256sum` 校验通过，并修复任务卡片排版与勾选无障碍语义 |
| Batch 8 | 独立在线 MP4 字节块 Range 缓存池 | 已完成 | `6c7c2d5` / `5a9bf18` / `eddde7e` / `bdcfa67` / `5ab5cfa` / `698484d` / `15a5ab6` / `341fe4f` | 全套通过（956/956 单测 + androidTest/release 编译 + lintDebug + assembleDebug + 弹窗扫描） | 真机复测全部通过（`b67bb66c` / `com.av123.video.glass.debug`，0 崩溃） | 新建 `cacheDir/mp4-range-cache/`（4 MiB 零碎片 + 惰性 IO 初始化、离线下载复用在线缓存与完成后去重清理、存储页 UI 精简与空索引归零、离线 `file:/` 规范化与跨数据源播放器重建），与 `exo-media`、`offline-mp4` 三池隔离 |

## 已完成实测基线（开工前无需重测）

- **2026-12-25**：站点深度调研与两地交叉复核完成（`docs/designs/guru/guru-recheck-2026-12-25.md`）。
- **2026-12-25**：Android 真机 Media3 播放栈验证通过（`d*` 720p `open` 5.2s、裸域 `fpvcdn.com → ip*.ahcdn.com` 480p `open` 12.6s，均 `206` + `ftyp` + Seek 正常）。
- **2026-12-26**：5/5 抽样验证 Guru 标注 `2160p` 实为 `1920×1080`（`avc1`，3.46–3.49 Mbps），`moov` 在文件头且体积 1.2–2.3 MiB。
- **2026-12-27**：10/10 抽样验证 Guru 封面实为 `744×420`（`1.7714`，标准 `16:9`）；5/5 创作者头像实为 `333×393`（`0.8473`），`.png`/`.jpg` 并存。

## 变更日志（由各批收尾追加）

- **2026-12-27（Batch 1 完成，分支 `release/v2.4.5-glass`）**
  - **拆分提交**：`9905eae` — `refactor(data): 纯机械拆分 MediaCache、MediaCacheIndex 与 CategoryRepository 纯工具`
    - 迁出 `MediaCacheKeyAndEviction.kt`、`MediaCacheIndexModels.kt`、`MediaCacheCoverage.kt`、`CategoryPageMappers.kt`；同步更新 [大文件拆分最终实施方案](../../audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md)。
    - 验证：`:app:testDebugUnitTest` 全通过。
  - **重构提交**：`9758523` — `refactor(core): 引入 SiteCapabilities 与多空间分库骨架并收口二元站点判断`
    - 新增 `SiteCapabilities.kt`（含 `DEFAULT_CLUSTER_SITE_IDS`、`isDefaultClusterSite`、`defaultClusterPeerSiteId`、`StreamProtocol`、`TpdbProfile`、`GURU` 能力预设与 `2160p→1080p` 映射）。
    - 新增 `WorkspaceRegistry.kt` 与 `WorkspaceContainer.kt` / `WorkspaceContainerManager`：`default` 复用既有 `videohub.db`（schema v16 零改动），`guru` 懒加载独立 `space_guru.db` 与 `avatars/space_guru/` 且不挂载 `CrossSite*`；挂载至 `AppContainer`。
    - 新增 `GuruStubVideoDataSource.kt`；在 `JsoupSiteConfig` 增加 `enabled` 与 `capabilities`，在 `SiteConfigLoader.fallbackBundle` 与 `app/src/main/assets/site-config.json` 预留 `guru`（`enabled = false`，含全部实测 `mediaHosts`）。
    - 修复 `SiteRegistry.siteFor("guru")` 在 `enabled = false` 时不再误回退至 `123av`；新增 `allConfiguredConfigs()` / `hasConfiguredSite()` / `capabilitiesFor()`。
    - 收口全仓跨站、播放缓存、仓储与 UI 层二元站点判断（消除把未知/`guru` 站点误判为 `123av` 或 `LTX` 的路径）；`VideoCards.kt` / `StateViews.kt` / `DetailComponents.kt` 支持按站点 `coverAspectRatio`（默认 `3:2`，Guru `16:9`）渲染。
    - 新增 `SiteCapabilitiesAndWorkspaceTest.kt`（6 项用例覆盖能力默认、`2160p→1080p`、配置校验、空间映射、非默认聚类隔离与 stub 工厂）。
    - 门禁：`:app:testDebugUnitTest`（837/837）、`:app:compileDebugAndroidTestKotlin`、`:app:compileReleaseKotlin`、`:app:lintDebug` 全通过；`git grep` 弹窗原生调用仅 `AppLockGate.kt:830`。
  - **下批（Batch 2）注意**：
    - `docs/plans/v2.5.0-guru-integration/` 目录当前仍为未跟踪状态，后续按需纳入版本管理。
    - 当前执行分支为 `release/v2.4.5-glass`（非 `main`），接续 Batch 2 前请确认目标分支。
    - Batch 2 实现 `GuruVideoDataSource` 后替换 `SiteRegistry.createVideoSite()` 中的 `GuruStubVideoDataSource`；启用 UI 三站切换（`enabled = true`）留至 Batch 3 连同 `PlaybackValidator` / `HostAllowlist` / 真机验收一并打开。

- **2026-12-27（Batch 2 完成，分支 `release/v2.4.5-glass`）**
  - **提交**：`bcbff4c` — `feat(source): 新增 Guru 只读数据源、解析器与 26 份样本全量单测`
    - 新增 [GuruModels.kt](../../../app/src/main/java/com/av123/video/data/source/GuruModels.kt)、[GuruParsers.kt](../../../app/src/main/java/com/av123/video/data/source/GuruParsers.kt)、[GuruVideoDataSource.kt](../../../app/src/main/java/com/av123/video/data/source/GuruVideoDataSource.kt)，移除 `GuruStubVideoDataSource.kt`，在 [SiteRegistry.kt](../../../app/src/main/java/com/av123/video/data/source/SiteRegistry.kt) 完成替换（`app/src/main/assets/site-config.json` 仍保持 `enabled = false`，待 Batch 3 启用）。
    - 全面落实已拍板规则与已知陷阱：
      - 固定原站英文路由（剥离 `/zh/`，`Accept-Language: en-US,en;q=0.9`，联想接口固定 `lang=en`）；
      - 404 分级判定（硬 404 / 软 404 屏蔽附带 14 张真视频卡 / embed 404）与 `403 'Wrong IP'`（抛 `GuruWrongIpException` 供 Batch 3 熔断）；
      - 卡片限定在视频列表容器内，过滤 `.ourdreamai-native`、第三方广告域、`.thumb-404`、`.seo__tags`、`.page_desc`、`.k4` 伪 4K 角标与 SVG 文本污染；
      - 分页当前页只读 `a.current`（忽略容器恒 `"1"` 的 `current`）；分类索引强制 `pagination = null`；搜索分页统一自拼 `/search/{kw}/{page}/`；
      - 封面按 `src(非 data:) → data-src → data-original` 回退；创作者头像直接读 DOM（`.png`/`.jpg` 并存，排除国旗与 `.no-thumb`）；
      - 保留 `/sites/` 与 `/networks/` 独立命名空间；屏蔽坏排序路由（`/models/top-rated/`、`/sites/top-rated/`、`/sites/most-popular/`）、`/channels/`、`/login/`、`/upgrade/` 与失效 `/latest-updates/` 时间筛选；
      - 详情简介留空；忽略 JSON-LD 坏 `duration`（`PTHMS`），保留 `uploadDate`；观看数兼容整数与 `K/M/B`；清晰度 `2160p`/`4K` → `1080p`（默认选 `720p`），不使用 `/embed/` 兜底；
      - `resolveDirectPlayback()` 每次现拉详情页，通过 `HttpClient.execute` 从 `setCookies` 提取有效 `kt_acctoken`（跳过 `Max-Age=0`）并透传同源 `Referer`/`Origin`，原样保留 `/get_file/...` URL；
      - 预留 Batch 4 扩展方法：`fetchCategoriesIndex()`、`fetchTagsIndex()`、`fetchModelsIndex()`、`fetchSitesIndex()`、`fetchSearchSuggestions()`、`fetchRelatedVideos()`，以及 `parseRssFeed()` / `parseSitemapIndex()`。
    - 新增 [GuruParsersTest.kt](../../../app/src/test/java/com/av123/video/data/source/GuruParsersTest.kt)（19 项）与 [GuruVideoDataSourceTest.kt](../../../app/src/test/java/com/av123/video/data/source/GuruVideoDataSourceTest.kt)（4 项），并更新 [SiteCapabilitiesAndWorkspaceTest.kt](../../../app/src/test/java/com/av123/video/data/source/SiteCapabilitiesAndWorkspaceTest.kt)，直接基于 `docs/designs/guru/guru-fixtures/` 全部 26 份样本验证通过。
    - 门禁：`:app:testDebugUnitTest`（**860/860**，135 suites，0 失败）、`:app:compileReleaseKotlin`、`:app:lintDebug` 全通过。
  - **下批（Batch 3）注意**：
    - `PlaybackValidator` 须按 `StreamProtocol.PROGRESSIVE_MP4` 分流并放宽超时至 `25_000L`；
    - `GuruVideoDataSource.resolveDirectPlayback()` 会对 `403 'Wrong IP'` 抛出 `GuruWrongIpException`，Batch 3 播放重试层须捕获并直接熔断提示切换清晰度/网络（普通 `403` 自动重拉详情刷新一次 token/cookie）；
    - `enabled = true` 与三格横滑/16:9 封面/TPDB `WESTERN` 自动补全/`animateItem()` 一并在 Batch 3 启用并连真机 ADB 验收。
    - 本次 `docs/plans/v2.5.0-guru-integration/` 仍保持未跟踪状态；提交时注意分支仍为 `release/v2.4.5-glass`。

- **2026-12-27（Batch 3 代码完成，待真机验收，分支 `release/v2.4.5-glass`）**
  - **提交**：`a170091` — `feat(guru): 接入 MP4 在线播放校验、独立 TPDB 自动补全与三格切换`
    - 播放与校验：[PlaybackValidator.kt](../../../app/src/main/java/com/av123/video/data/net/PlaybackValidator.kt) 新增 `PlaybackValidationResult` 与 `StreamProtocol.PROGRESSIVE_MP4` 分流（`Range: bytes=0-2047`、`Content-Type: video/mp4` / `Content-Range` / `ftyp` 签名校验、区分 `FORBIDDEN_403` 与 `WRONG_IP`），支持按站点能力传入 `25_000L` 超时；[MediaCache.kt](../../../app/src/main/java/com/av123/video/data/playback/MediaCache.kt) 跳过 `.mp4`/`/get_file/` HLS 清单预拉；[PlayerViewModel.kt](../../../app/src/main/java/com/av123/video/ui/components/player/PlayerViewModel.kt) 支持 `useMediaCache = false` 直连 HTTP 数据源（保留 `setAllowCrossProtocolRedirects(true)`）；[VideoPlayer.kt](../../../app/src/main/java/com/av123/video/ui/components/player/VideoPlayer.kt) 与 [PlayerUiModels.kt](../../../app/src/main/java/com/av123/video/ui/components/player/PlayerUiModels.kt) 透传 `onPlaybackErrorDetail`；[DetailViewModel.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailViewModel.kt) 捕获 `GuruWrongIpException` / `403 'Wrong IP'` 直接熔断提示，MP4 普通 `403` 自动重拉详情刷新一次 token/cookie，并跳过 `cachePlaybackSource = false` 站点的直链缓存。
    - 启用站点与多空间路由：[site-config.json](../../../app/src/main/assets/site-config.json) 与 [SiteConfigLoader.kt](../../../app/src/main/java/com/av123/video/data/source/SiteConfigLoader.kt) 启用 `guru`（Bundle `version = 5`，`guru.version = 2`）；[VideoHubApp.kt](../../../app/src/main/java/com/av123/video/VideoHubApp.kt) 新增 `activeWorkspaceId`、`workspaceForSite()`、`activeWorkspace()`、`backupRepositoryForWorkspace()` 与 `westernTpdbEnricherForSite()`；首页、频道、搜索、详情、关注、历史、收藏、我的、统计、存储、备份设置全部接通空间仓储路由；[SearchScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/search/SearchScreen.kt) 与 [SearchViewModel.kt](../../../app/src/main/java/com/av123/video/ui/screens/search/SearchViewModel.kt) 补接 `SiteHorizontalPager` 实现三格横滑与搜索历史分空间切换。
    - `16:9` 封面与离线预留：首页/频道/相关推荐骨架屏补传 `CoverUrlPolicy.aspectRatioForSite(siteId)`；[DetailComponents.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailComponents.kt) 对 `supportsOfflineDownload = false` 站点将锁定与离线按钮置灰并点击提示「暂不支持该站点离线下载」。
    - 独立 `WESTERN` TPDB 自动补全与 `LazyRow` 动画：[TpdbModels.kt](../../../app/src/main/java/com/av123/video/data/tpdb/TpdbModels.kt)、[TpdbProfileMapper.kt](../../../app/src/main/java/com/av123/video/data/tpdb/TpdbProfileMapper.kt)、[TpdbClient.kt](../../../app/src/main/java/com/av123/video/data/tpdb/TpdbClient.kt) 补齐 `gender`、`classifyTpdbGender`、`X-RateLimit-Remaining` 与 `Retry-After` 解析及 `searchPerformersWestern()`；[SettingsStore.kt](../../../app/src/main/java/com/av123/video/data/prefs/SettingsStore.kt) 新增 `guruTpdbAutoEnrichEnabled = true`；[ActressNameNormalizer.kt](../../../app/src/main/java/com/av123/video/data/source/ActressNameNormalizer.kt) 兼容 `/models/{slug}/`；新增 [WesternTpdbCacheStore.kt](../../../app/src/main/java/com/av123/video/data/tpdb/WesternTpdbCacheStore.kt)（永久正缓存 + 21 天负缓存）与 [WesternTpdbAutoEnricher.kt](../../../app/src/main/java/com/av123/video/data/tpdb/WesternTpdbAutoEnricher.kt)（并发 3、余量 `<= 2` 降串行、`429` 按 `Retry-After` 或 `5s→10s→20s` 退避、精确名匹配写入 `space_guru.db` `actress_overrides`）；[DetailComponents.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailComponents.kt) 将创作者行改为横向 `LazyRow` + 稳定 `key` + `Modifier.animateItem()` 并上报交互态延后重排；[DetailScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailScreen.kt) 进度条头像对 `WESTERN` 站点仅传已确认非男性 URL。
    - 门禁：`:app:testDebugUnitTest`（**868/868**，137 suites，0 失败）、`:app:compileDebugAndroidTestKotlin`、`:app:compileReleaseKotlin`、`:app:lintDebug` 全通过；`git grep` 弹窗原生调用仅 `AppLockGate.kt:830`。
  - **真机验收修复提交**：
    - `9e58518` — `fix(guru): 修复真机验收发现的空间卡标签、历史封面比例、分类高亮与外链过滤`
      - 「我的」页空间概览卡按 `activeWorkspaceId` 动态显示 `Guru 空间 [Guru]` / `默认空间 [123] [LTX]`；
      - 观看历史与收藏夹封面比例改为 `CoverUrlPolicy.aspectRatioForSite(record.video.siteId)`；历史页 MP4 站点角标改为清晰度标签（如 `480p`）；
      - `CategoryFilter.fromLabel` 兼容 `"All"`（恢复 Guru 首页首个分类 chip `全部` 高亮）；
      - 详情页多行标签行左侧标题改为顶部对齐（单行创作者 `LazyRow` 保持居中）。
    - `aa2ba1f` — `fix(guru): 清洗旧缓存中的外链导航项并完善同域校验`
      - `GuruParsers` 将 `theporndude.com` 加入 `BLOCKED_AD_DOMAINS`、用 `SiteUrls.resolve` 做全路径同域校验并剔除 `path == "/"` 导航项；
      - `FeedRepository.decodeHydratedEntries` 读取缓存时自动调用 `GuruParsers.sanitizeHomeFeedNav` 清洗旧版本落盘的 `ThePornDude` 残留；
      - 新增单测 `sanitizeHomeFeedNav_dropsStaleExternalAndRootEntries`，全量单测增至 **869/869**（137 suites，0 失败）。
  - **独立真机 ADB 验收结果（`b67bb66c` / `PKG110` / `com.av123.video.glass.debug`）**：
    - **通过**：冷启动、首页/频道/搜索三格胶囊 `[123 | LTX | Guru]` 排版与横滑、Guru 首页 `全部` 高亮、频道页快捷入口清洗（无 `ThePornDude`，仅 6 项有效入口）、`16:9` 封面（首页 `559×314` / 搜索 `555×312` / 详情 `1264×711` / 历史 `434×244`）且 `123`/`LTX` 保持 `3:2` 零回归、无 SEO 假简介与伪 `4K`、锁定/离线置灰与提示「暂不支持该站点离线下载」、MP4 起播（约 `11.3s`，无 `403`/`Wrong IP`）、Seek 正常且历史精确落盘 `480p`、`720p→480p` 切档正常、双库物理隔离（`space_guru.db` vs `videohub.db`）及「我的」页空间标签切换、深浅色对比度正常、详情页 `Categories` 顶部对齐、无 Token 下进度条保持白圆点未闪男性头像、**全程 0 崩溃 / 0 ANR**。
    - **受限未测（供 Batch 4 顺带补测）**：① 测试设备新包未配置 TPDB Token，有 Token 场景下的头像回填与重排动画尚未实测；② 所选样本仅 2 位创作者，未超屏宽触发 `LazyRow` 横向滑动。
  - **下批（Batch 4）注意**：
    - 注意当前 Debug 独立共存包名为 `com.av123.video.glass.debug`（而非旧包 `com.av123.video.debug`），后续 ADB 验证请以此包名为准。
    - Batch 4 顺带补测多创作者（>屏宽）横滑以及配置 TPDB Token 后的 `WESTERN` 自动补全、重排动画与创作者详情页资料/手动换头像。
    - `docs/plans/v2.5.0-guru-integration/` 目录仍保持未跟踪状态，后续按需纳入版本管理。

- **2026-12-27（Batch 3–4 之间体验与交互修复，分支 `release/v2.4.5-glass`）**
  - **提交**：`cae8b17` — `fix(guru): 优化首页、搜索切换、详情信息与播放器清晰度交互并统一卡片及排序样式`
  - **修复范围（11 项全部完成）**：
    1. **搜索横滑历史闪现**：[SearchViewModel.kt](../../../app/src/main/java/com/av123/video/ui/screens/search/SearchViewModel.kt) 新增按空间分桶的 `historyByWorkspace`；[SearchScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/search/SearchScreen.kt) 未搜索态各页直接渲染本空间搜索历史，消除 LTX ↔ Guru 横滑时历史突然出现/消失。
    2. **移除首页上方横条**：[HomeScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/home/HomeScreen.kt) 移除三站首页顶部的 `CategoryChips` / `CategoryPill` 横条，直接展示核心内容分区。
    3. **搜索页站点切换策略**：[SearchScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/search/SearchScreen.kt) 新增 `resolveVisibleSearchSites()` 并用 `key(visibleSiteKey)` 重置分页器——搜索前显示三站切换胶囊支持预选；搜索后默认聚类（123 / LTX）保留互切，Guru 隐藏切换按钮并禁止跨无重合数据站点切换。
    4. **清晰度切换迁入播放器控制栏**：[PlayerUiModels.kt](../../../app/src/main/java/com/av123/video/ui/components/player/PlayerUiModels.kt)、[PlayerControlComponents.kt](../../../app/src/main/java/com/av123/video/ui/components/player/PlayerControlComponents.kt)、[PlayerControls.kt](../../../app/src/main/java/com/av123/video/ui/components/player/PlayerControls.kt) 新增外部清晰度档位支持（隐藏「自动」与全屏「选集」）；[DetailContent.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailContent.kt) 对 `PROGRESSIVE_MP4` 站点隐藏下方「选集」栏；[DetailViewModel.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailViewModel.kt) 新增 `selectQuality()` 切档保留当前播放位置；[DetailScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailScreen.kt) 关闭 MP4 站点的多集预取与自动连播。
    5. **`Upload date` / `Posted date` 去重**：核实 `Upload date` 来自内联 JSON-LD `VideoObject.uploadDate`、`Posted date` 来自详情 DOM `.video-info__row`，二者为同一发布时间的绝对/相对格式；[GuruParsers.kt](../../../app/src/main/java/com/av123/video/data/source/GuruParsers.kt) 合并为单行「日期」（优先 `uploadDate`）；[DetailContent.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailContent.kt) 顶部 meta 仅在 `publishedAgo` 为空时才补 `year`，消除重复。
    6. **详情页创作者一人一行排版**：[DetailComponents.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailComponents.kt) 将 1–8 位创作者改为竖向 `Column`（一人一行 + `animateContentSize()`），避免短名称挤在一行或横向滑出屏外；超过 8 位回退 `FlowRow`。
    7. **详情页与列表筛选标签中文化**：[GuruParsers.kt](../../../app/src/main/java/com/av123/video/data/source/GuruParsers.kt) 将 `Upload date`/`Posted date` → `日期`、`Channel` → `片商`、`Network` → `厂牌`、`Pornstars`/`Models` → `演员`、`Categories` → `类别`、`Tags` → `标签`，列表筛选维度同步中文化（`性别`/`字母`/`国家`/`排序`）。
    8. **统一观看量「次观看」单位**：[Models.kt](../../../app/src/main/java/com/av123/video/data/model/Models.kt) 新增 `formatViewsDisplay()` 并接入 `Video.viewsDisplay`，使 123/LTX/Guru 及既有缓存均统一显示「次观看」。
    9. **卡片 `1080p` 角标替代伪 `4K`**：[Models.kt](../../../app/src/main/java/com/av123/video/data/model/Models.kt) 为 `Video` 新增可选字段 `qualityBadge`（兼容旧 JSON）；[GuruParsers.kt](../../../app/src/main/java/com/av123/video/data/source/GuruParsers.kt) 将 `.k4` 映射为 `"1080p"`；[VideoCards.kt](../../../app/src/main/java/com/av123/video/ui/components/VideoCards.kt) 在封面右上角渲染紧凑 `QualityBadge`。
    10. **无编号卡片标题双行展示**：[VideoCards.kt](../../../app/src/main/java/com/av123/video/ui/components/VideoCards.kt) 对 `video.code.isBlank()` 放宽至 `maxLines = 2`（非默认聚类卡片同时 `minLines = 2` 保持双列等高）。
    11. **分类/片商/创作者排序位置与样式统一**：[GuruParsers.kt](../../../app/src/main/java/com/av123/video/data/source/GuruParsers.kt) 将列表排序组改为 `key = "sort", label = "排序"` 并中文化选项文案；[GuruVideoDataSource.kt](../../../app/src/main/java/com/av123/video/data/source/GuruVideoDataSource.kt) 修复 `fetchByPath` 未读取 `sort` 路由参数的断链问题；[ChannelScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/channels/ChannelScreen.kt) 与 [ChannelViewModel.kt](../../../app/src/main/java/com/av123/video/ui/screens/channels/ChannelViewModel.kt) 兼容既有缓存的 `sort_path`，三站排序统一落位顶栏右上角 `GlassGroupSortButton`。
  - **新增/更新单测**：更新 [GuruParsersTest.kt](../../../app/src/test/java/com/av123/video/data/source/GuruParsersTest.kt)、[GuruVideoDataSourceTest.kt](../../../app/src/test/java/com/av123/video/data/source/GuruVideoDataSourceTest.kt)，新增 [ViewsDisplayAndSearchSitesTest.kt](../../../app/src/test/java/com/av123/video/data/model/ViewsDisplayAndSearchSitesTest.kt)。
  - **门禁**：`:app:testDebugUnitTest`（**872/872**，0 失败）、`:app:compileDebugAndroidTestKotlin`、`:app:compileReleaseKotlin`、`:app:lintDebug` 全通过；`git grep` 弹窗原生调用仅 `AppLockGate.kt:830`。
  - **进入 Batch 4 前建议**：代码层面已具备进入 Batch 4 条件；待真机方便连接时，建议快速目测核验本次 11 项 UI 变更（搜索横滑、首页去横条、详情页中文标签/单行创作者/播放器内切清晰度、`1080p` 角标与双行标题、右上角排序按钮），确认无误即可开启 Batch 4（也可直接开启 Batch 4 编码并在 Batch 4 结尾一并真机验收）。

- **2026-12-28（Batch 4 完成，分支 `release/v2.4.5-glass`）**
  - **提交 1**：`92f6b0e` — `feat(guru): 接入标签与创作者筛选、厂牌双命名空间、搜索联想、相关推荐翻页及独立 TPDB 手动重选`
    - **索引与路由**：[ActressNameNormalizer.kt](../../../app/src/main/java/com/av123/video/data/source/ActressNameNormalizer.kt) 排除 `/models/title/`、`/models/total-videos/`、`/models/top-rated/` 与纯数字分页避免误判为创作者详情；[ChannelComponents.kt](../../../app/src/main/java/com/av123/video/ui/screens/channels/ChannelComponents.kt) 扩展 `isGenresIndexPath`（`/categories/`、`/tags/`）、`isActressesIndexPath`（`/models/` 索引）与 `isSitesIndexPath`（`/sites/` 索引渲染缩略图 `MakerCard`、无关注爱心）；[ChannelsScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/channels/ChannelsScreen.kt) 为 Guru 快捷区补齐 `Tags`（`/tags/`）入口（不加软 404 的 `/networks/` 索引）。
    - **搜索联想**：[SiteCapabilities.kt](../../../app/src/main/java/com/av123/video/data/source/SiteCapabilities.kt) 新增 `supportsSearchSuggestions`（Guru = `true`）；[VideoDataSource.kt](../../../app/src/main/java/com/av123/video/data/source/VideoDataSource.kt) 新增通用 `SearchSuggestion` 与 `VideoSite.fetchSearchSuggestions()`；[GuruVideoDataSource.kt](../../../app/src/main/java/com/av123/video/data/source/GuruVideoDataSource.kt)、[SearchRepository.kt](../../../app/src/main/java/com/av123/video/data/repository/SearchRepository.kt)、[VideoRepository.kt](../../../app/src/main/java/com/av123/video/data/repository/VideoRepository.kt) 透传；[SearchViewModel.kt](../../../app/src/main/java/com/av123/video/ui/screens/search/SearchViewModel.kt) 新增 250ms 防抖联想；[SearchScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/search/SearchScreen.kt) 与 [VideoHubNavGraph.kt](../../../app/src/main/java/com/av123/video/ui/navigation/VideoHubNavGraph.kt) 接入液态玻璃分组联想面板（支持 `演员`/`类别`/`网络` 直跳实体页，`厂牌` 改为关键词搜索）。
    - **相关推荐远端翻页**：[VideoDataSource.kt](../../../app/src/main/java/com/av123/video/data/source/VideoDataSource.kt) 新增 `RelatedPaginationMeta` 与 `fetchRelatedVideosBatch()`；[GuruVideoDataSource.kt](../../../app/src/main/java/com/av123/video/data/source/GuruVideoDataSource.kt)、[DetailRepository.kt](../../../app/src/main/java/com/av123/video/data/repository/DetailRepository.kt)、[VideoRepository.kt](../../../app/src/main/java/com/av123/video/data/repository/VideoRepository.kt) 透传；[DetailViewModel.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailViewModel.kt) 在本地池展开完毕后按远端偏移继续拉取并去重（排除自身），[DetailComponents.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailComponents.kt) / [DetailContent.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailContent.kt) / [DetailScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailScreen.kt) 支持加载态指示。
    - **独立空间 TPDB 手动重选与头像**：[ActressAvatarStore.kt](../../../app/src/main/java/com/av123/video/data/repository/ActressAvatarStore.kt) 支持 `dirOverride`（写入 `avatars/space_guru/`）；[ActressOverrideRepository.kt](../../../app/src/main/java/com/av123/video/data/repository/ActressOverrideRepository.kt) 支持 `crossSiteActressResolver = null` 的隔离模式并统一使用 `WesternTpdbCacheStore.normalizeWesternCreatorKey`（避免日文罗马音 `si→shi` 误折叠及单词艺名匹配失败，不写 `site123avPath`/`siteLtxPath`）；[WorkspaceContainer.kt](../../../app/src/main/java/com/av123/video/data/workspace/WorkspaceContainer.kt) 为独立空间创建专属 `ActressOverrideRepository`；[CategoryRepository.kt](../../../app/src/main/java/com/av123/video/data/repository/CategoryRepository.kt) / [VideoRepository.kt](../../../app/src/main/java/com/av123/video/data/repository/VideoRepository.kt) / [VideoHubApp.kt](../../../app/src/main/java/com/av123/video/VideoHubApp.kt) 接入 `actressOverrideRepositoryProvider`；[WesternTpdbCacheStore.kt](../../../app/src/main/java/com/av123/video/data/tpdb/WesternTpdbCacheStore.kt) / [WesternTpdbAutoEnricher.kt](../../../app/src/main/java/com/av123/video/data/tpdb/WesternTpdbAutoEnricher.kt) 增加 `syncManualMatch` / `clearManualMatch`；[ChannelViewModel.kt](../../../app/src/main/java/com/av123/video/ui/screens/channels/ChannelViewModel.kt) / [ChannelScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/channels/ChannelScreen.kt) / [ChannelVideoComponents.kt](../../../app/src/main/java/com/av123/video/ui/screens/channels/ChannelVideoComponents.kt) 接入 `WESTERN` 手动匹配（无番号 chip、隐藏手动日文名、隐藏空关注者与空出道列）。
    - 新增 [GuruBatch4Test.kt](../../../app/src/test/java/com/av123/video/data/source/GuruBatch4Test.kt) 并更新 [GuruVideoDataSourceTest.kt](../../../app/src/test/java/com/av123/video/data/source/GuruVideoDataSourceTest.kt)。
  - **真机验收修复提交 2**：`7d1922b` — `fix(guru): 修复搜索联想开关、创作者字母与排序同步、标题标签清洗及菜单可读性`
    - [site-config.json](../../../app/src/main/assets/site-config.json)（`version = 6`，`guru.version = 3`）与 [SiteConfigLoader.kt](../../../app/src/main/java/com/av123/video/data/source/SiteConfigLoader.kt) 补齐 `supportsSearchSuggestions: true`（修复反序列化默认 `false` 导致联想不触发）；
    - [GuruParsers.kt](../../../app/src/main/java/com/av123/video/data/source/GuruParsers.kt) 兼容线上 `Alphabet` 标签（恢复 `字母` 筛选胶囊）、在 `/models/` 与 `/sites/` 固定补齐全部有效排序项（修复原站选中项从 `<ul>` 移除导致顶栏胶囊滞留 `热门`）、补齐 `Alphabetically A-Z/Z-A/Many Videos` 中文化、新增 `sanitizeVideoTitle` 清理偶发泄漏的 `<v>`/`</v>` 标签；
    - [ChannelScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/channels/ChannelScreen.kt) 修正 `Tags`/`Sites`/`Categories` 索引副标题单位；[ChannelComponents.kt](../../../app/src/main/java/com/av123/video/ui/screens/channels/ChannelComponents.kt) 本地筛选框补清除 `×` 按钮；[AppModalOverlays.kt](../../../app/src/main/java/com/av123/video/ui/components/AppModalOverlays.kt) 微调浅色模式 `AppDropdownMenu` 底色不透明度提升可读性。
  - **门禁**：`:app:testDebugUnitTest`（**876/876**，139 suites，0 失败）、`:app:compileDebugAndroidTestKotlin`、`:app:compileReleaseKotlin`、`:app:lintDebug`、`:app:assembleDebug` 全通过；`git grep` 弹窗原生调用仅 `AppLockGate.kt:830`。
  - **独立真机 ADB 验收结果（`b67bb66c` / `com.av123.video.glass.debug`）**：
    - 首轮（`92f6b0e`）验证通过冷启动/首页（三格胶囊、双行标题、`1080p` 角标）、分栏与 `/tags/` 过滤翻页、`/sites/` 无爱心卡片、详情中文标签与 3 批不重复相关推荐远端翻页、创作者详情 `Gina Gerson`（已配 Token 实测搜出 `WESTERN` 候选、无番号 chip、无手动日文名、无空关注者/出道列）及浅深色稳定性；并精准发现搜索联想配置缺失、`字母` 标签名差异、排序选中同步、标题 `<v>` 残留与菜单穿透等缺陷。
    - 复测（`7d1922b`）**全部 6 项复测通过**：`ana` 秒出分组联想面板（`演员`/`类别`）、`bra` 命中 `网络` 分组且点击直跳实体页；`anal` 标题无 `<v>` 标签；`Pornstars` 三胶囊（`性别`/`字母`/`国家`）与 `视频数` 排序同步正常、`字母` A–Z 筛选正常；`Porn Sites` 全中文排序且浅色菜单可读；`Tags` 副标题 `1,988 个标签` + `×` 清除按钮正常；**全程 0 崩溃 / 0 ANR**。
  - **已知非阻断观察**：
    - Guru 服务端 `/models/?gender_id=0` 本身存在少量误标性别的创作者（与原站一致，客户端请求参数正确）。
    - 覆盖升级未清缓存时，旧缓存列表页首次进入仍短暂展示旧筛选结构，下拉刷新或切换条件即刷新为新结构。
  - **下批（Batch 5）注意**：
    - 跨空间统计总览（聚合 `videohub.db` + `space_guru.db` 的 `watch_daily`）、`BackupBundle` 合并备份（兼容导入旧单库 JSON）、`SiteSwitcherPill` 三站统一等宽矢量图标。
    - `docs/plans/v2.5.0-guru-integration/` 目录仍为未跟踪状态，后续按需纳入版本管理。

- **2026-12-28（Batch 4–5 间补充体验修复，分支 `release/v2.4.5-glass`）**
  - **提交 1**：`52904f7` — `fix(search): 移除搜索页整页横滑切站、修复历史闪现并将搜索历史上限提高至 100`
    - 根因定位：[SearchScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/search/SearchScreen.kt) 原先在 `SiteHorizontalPager` 内对 `!isActivePage` 裸渲染 `SearchIdlePageContent`、对 `isActivePage` 包裹 `Crossfade`，切站落定 `isActivePage` 翻转时触发组件树重建与闪现。
    - 移除搜索页 `SiteHorizontalPager` 与 `key(visibleSiteKey)`，改用单一 `Crossfade` 容器并向 `SiteSwitcherPill` 传 `selectionFraction = null`（仅保留按钮自身滑块动画）。
    - [SearchHistoryRepository.kt](../../../app/src/main/java/com/av123/video/data/repository/SearchHistoryRepository.kt) 将 `MAX_HISTORY` 从 `20` 提升至 `100`；`SearchHistoryPanel` 补充 `navigationBarsPadding()` / `imePadding()` 与底部留白确保超屏/键盘弹出均可滚动；同步更新 [SearchViewModel.kt](../../../app/src/main/java/com/av123/video/ui/screens/search/SearchViewModel.kt) 注释。
  - **提交 2**：`253a8b2` — `feat(ui): 统一卡片与详情页观看数图标并去除冗余文字，清晰度角标改为紧凑 HD`
    - [Models.kt](../../../app/src/main/java/com/av123/video/data/model/Models.kt) 新增 `formatViewsCompact()` 与 `Video.viewsCompactDisplay`（保留 `formatViewsDisplay()` 兼容既有行为与单测）。
    - [VideoCards.kt](../../../app/src/main/java/com/av123/video/ui/components/VideoCards.kt) 的 `VideoMetaLine` 与 [VideoPreviewDialog.kt](../../../app/src/main/java/com/av123/video/ui/components/VideoPreviewDialog.kt) 切换至紧凑观看数；[DetailContent.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailContent.kt) 详情页元信息改为与卡片统一的小眼睛 / 时钟图标行（三站统一）。
    - [VideoCards.kt](../../../app/src/main/java/com/av123/video/ui/components/VideoCards.kt) 的 `QualityBadge` 将 `1080p` 映射渲染为静态紧凑金色 `HD` 角标（纯色圆角矩形 + 2 字符，与右下时长角标同圆角同高，无模糊/着色器/动画开销）。
    - [ViewsDisplayAndSearchSitesTest.kt](../../../app/src/test/java/com/av123/video/data/model/ViewsDisplayAndSearchSitesTest.kt) 新增 `formatViewsCompact` 与 `MAX_HISTORY == 100` 单测。
  - **提交 3**：`59e4741` — `feat(workspace): 在关注总览与我的页面顶栏新增空间切换入口`
    - [VideoHubApp.kt](../../../app/src/main/java/com/av123/video/VideoHubApp.kt) 新增 `lastSiteByWorkspace` 记录与 `switchActiveWorkspace()`（切回空间时恢复上次站点）。
    - 新增 [WorkspaceSwitcherChip.kt](../../../app/src/main/java/com/av123/video/ui/components/WorkspaceSwitcherChip.kt)（液态玻璃胶囊 + `AppDropdownMenu` 包装在同一 `Box` 内，展示各空间名与已启用站点标签，独立空间轻度着色区分）。
    - [ProfileScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/profile/ProfileScreen.kt)（设置按钮左侧）与 [FollowedScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/followed/FollowedScreen.kt)（总览态顶栏右侧，空列表时仍保留入口）接入空间切换胶囊；[strings.xml](../../../app/src/main/res/values/strings.xml) 补充文案。
  - **门禁**：`:app:testDebugUnitTest`（878/878，0 失败）、`:app:compileDebugAndroidTestKotlin`、`:app:compileReleaseKotlin`（`Models.kt` 恢复 `formatViewsDisplay` 原始实现前已全量通过）、`:app:lintDebug` 全通过；`git grep` 弹窗原生调用仅 `AppLockGate.kt:830`。

- **2026-12-28（Batch 4–5 间二次调整：统一搜索历史、切换不自动搜索、`tpdbBirthday` 迁移与 TPDB 样本实拉，分支 `release/v2.4.5-glass`）**
  - **提交 1**：`412d92b` — `chore(git): 忽略本地 .local 目录以隔离调试凭据`
    - [.gitignore](../../../.gitignore) 新增 `.local/`，调试 Token 仅存于本地 `.local/tpdb-debug-token`（严禁入库或回显）。
  - **提交 2**：`724e131` — `feat(search): 搜索历史统一为主库单列表，结果页保留全部站点胶囊且切换不自动搜索`
    - [SearchScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/search/SearchScreen.kt) 统一接入主库 `container.searchHistoryRepository`（三站共享单列表、上限 100 条），`resolveVisibleSearchSites()` 搜索前后均保留全部已启用站点胶囊。
    - [SearchRepository.kt](../../../app/src/main/java/com/av123/video/data/repository/SearchRepository.kt)、[VideoRepository.kt](../../../app/src/main/java/com/av123/video/data/repository/VideoRepository.kt)、[SearchViewModel.kt](../../../app/src/main/java/com/av123/video/ui/screens/search/SearchViewModel.kt) 为 `switchSite()` 新增 `autoSearch` 参数：点胶囊传 `false`（取消在途请求、清空旧结果、保留输入框关键词，等待手动点搜索按钮）；空结果引导「在 XX 搜索」传 `true`。
    - 更新 [ViewsDisplayAndSearchSitesTest.kt](../../../app/src/test/java/com/av123/video/data/model/ViewsDisplayAndSearchSitesTest.kt) 并新增 [SearchRepositoryTest.kt](../../../app/src/test/java/com/av123/video/data/repository/SearchRepositoryTest.kt) 双用例。
  - **提交 3**：`5c0c6ab` — `feat(db): 升至 schema v17 新增 tpdbBirthday 并改为动态计算周岁`
    - [Entities.kt](../../../app/src/main/java/com/av123/video/data/db/Entities.kt) `ActressOverrideEntity` 新增 `tpdbBirthday`（`DEFAULT ''`，保留旧 `tpdbAge` 作历史数据兜底）；[Daos.kt](../../../app/src/main/java/com/av123/video/data/db/Daos.kt) `clearTpdbFields` 同步清空；[VideoHubDatabase.kt](../../../app/src/main/java/com/av123/video/data/db/VideoHubDatabase.kt) 升至 `version = 17` 并新增 `MIGRATION_16_17`（同步导出 `app/schemas/com.av123.video.data.db.VideoHubDatabase/17.json`）。
    - [TpdbModels.kt](../../../app/src/main/java/com/av123/video/data/tpdb/TpdbModels.kt)、[TpdbProfileMapper.kt](../../../app/src/main/java/com/av123/video/data/tpdb/TpdbProfileMapper.kt)、[WesternTpdbAutoEnricher.kt](../../../app/src/main/java/com/av123/video/data/tpdb/WesternTpdbAutoEnricher.kt) 与 [ActressOverrideRepository.kt](../../../app/src/main/java/com/av123/video/data/repository/ActressOverrideRepository.kt) 保存 `yyyy-MM-dd` 出生日期并在展示/合并时按当前日期动态计算周岁；新增 [ActressOverrideRepositoryTest.kt](../../../app/src/test/java/com/av123/video/data/repository/ActressOverrideRepositoryTest.kt) 动态生日跨天测试用例。
  - **实拉 4 位欧美演员 TPDB 响应**：已用本地 Token 成功拉取 `Kelly Collins`、`Jia Lissa`、`Kama Oxi`、`Bella Spark`（均有完整 `birthday` / `birthplace` / `nationality` / `ethnicity` / `astrology` / `hair_colour` / `eye_colour` / `weight` / `height` / `measurements` / `cupsize` / `fake_boobs` / `tattoos` / `piercings` / `career_start_year` / `bio` / `aliases` / `rating` / `links` / `posters` / `site_performers`），待用户勾选额外需要持久化与展示的字段。
  - **门禁**：Debug 全套（`:app:testDebugUnitTest` + `:app:compileDebugAndroidTestKotlin` + `:app:lintDebug`）与顺序执行后的 `:app:compileReleaseKotlin` 全部通过（注：并行执行 `kspDebugKotlin` 与 `kspReleaseKotlin` 时曾触发 `17.json` 并发读写竞争，后续 DB 变更应顺序执行 Debug 与 Release）。

- **2026-12-28（Batch 4–5 间三次调整：TPDB 扩展资料、Emoji 与 `aka` 别名展示，分支 `release/v2.4.5-glass`）**
  - **提交 1**：`7f7e533` — `feat(db): 升至 schema v18 持久化 TPDB 扩展资料、过滤占位值并新增国旗与星座 Emoji 映射`
    - [Entities.kt](../../../app/src/main/java/com/av123/video/data/db/Entities.kt) `ActressOverrideEntity` 新增 `tpdbCareerEndYear`、`tpdbRating`、`tpdbBirthplace`、`tpdbBirthplaceCode`、`tpdbNationality`、`tpdbAstrology`、`tpdbHairColour`、`tpdbEyeColour`、`tpdbWeight`、`tpdbTattoos`、`tpdbPiercings`（全部 `DEFAULT ''`）；[Daos.kt](../../../app/src/main/java/com/av123/video/data/db/Daos.kt) `clearTpdbFields` 同步清空；[VideoHubDatabase.kt](../../../app/src/main/java/com/av123/video/data/db/VideoHubDatabase.kt) 升至 `version = 18`（`MIGRATION_17_18`，导出 `18.json`）。
    - [TpdbModels.kt](../../../app/src/main/java/com/av123/video/data/tpdb/TpdbModels.kt) 新增 `countryCodeToFlagEmoji()`（`RU` → `🇷🇺`）与 `astrologyToEmoji()`（`Leo` → `♌`）并更新 `summaryLine`（评分、国旗地区、生日+周岁、`xxxx-xxxx` 生涯区间）。
    - [TpdbProfileMapper.kt](../../../app/src/main/java/com/av123/video/data/tpdb/TpdbProfileMapper.kt) 新增 `normalizeRatingText()`、`normalizeWeightText()`（兼容 `lb→kg`）与 `sanitizeBodyModText()`（过滤 `no`/`none`/`null`/`no tattoos`/`no piercings`/`-` 等占位值）；同步接入 [Models.kt](../../../app/src/main/java/com/av123/video/data/model/Models.kt)、[WesternTpdbAutoEnricher.kt](../../../app/src/main/java/com/av123/video/data/tpdb/WesternTpdbAutoEnricher.kt) 与 [ActressOverrideRepository.kt](../../../app/src/main/java/com/av123/video/data/repository/ActressOverrideRepository.kt)。
    - 新增 [TpdbProfileMapperTest.kt](../../../app/src/test/java/com/av123/video/data/tpdb/TpdbProfileMapperTest.kt) 与 [ActressOverrideRepositoryTest.kt](../../../app/src/test/java/com/av123/video/data/repository/ActressOverrideRepositoryTest.kt) 单测覆盖 Emoji、占位过滤与字段合并。
  - **提交 2**：`9ce0300` — `feat(ui): 创作者详情卡支持 aka 别名、生涯区间、评分及国旗/星座属性标签`
    - [ChannelVideoComponents.kt](../../../app/src/main/java/com/av123/video/ui/screens/channels/ChannelVideoComponents.kt) `ActressHeroCard`：`aliases` 移至演员名下方渲染为 `aka ...`（替代原无标题 chip 行）；有 `careerEndYear` 时将「出道」改为「生涯」并显示 `xxxx-xxxx`；统计行非空追加 `★ rating`（评分）；属性 `FlowRow` 补充国旗+出生地、国籍、星座 Emoji+星座、体重、发色、瞳色及有实际内容的纹身/穿孔；[strings.xml](../../../app/src/main/res/values/strings.xml) 新增 `生涯` / `评分` 文案。
  - **门禁**：顺序执行 Debug 全套（`:app:testDebugUnitTest` + `:app:compileDebugAndroidTestKotlin` + `:app:lintDebug`）与 `:app:compileReleaseKotlin` 全部通过；弹窗扫描仅剩 `AppLockGate.kt:830`。

- **2026-12-28（Batch 5 完成，分支 `release/v2.4.5-glass`）**
  - **提交 1**：`30d3289` — `feat(backup,stats): 新增跨空间统计总览、双空间合并备份与三站等宽矢量图标`
    - **跨空间统计总览**：[WatchStats.kt](../../../app/src/main/java/com/av123/video/data/repository/WatchStats.kt) 新增 `WorkspaceStatsSnapshot` 与 `buildCombinedWatchStats()`（同一天多空间 `watch_daily` 时长按天相加、观看历史直接合并）；[HistoryRepository.kt](../../../app/src/main/java/com/av123/video/data/repository/HistoryRepository.kt) 新增 `getWatchStatsSnapshot()`；[WorkspaceContainer.kt](../../../app/src/main/java/com/av123/video/data/workspace/WorkspaceContainer.kt) 新增 `containerForWorkspaceIfExists()`（不主动创建空库）；[VideoHubApp.kt](../../../app/src/main/java/com/av123/video/VideoHubApp.kt) 新增 `statsWorkspaceSources()`；[StatsViewModel.kt](../../../app/src/main/java/com/av123/video/ui/screens/stats/StatsViewModel.kt) 改为并行拉取全部已存在空间快照，同时产出 `overview` / `current` / `perWorkspace`；[StatsScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/stats/StatsScreen.kt) 新增「全部空间 / 当前空间」切换胶囊、总览「各空间明细」卡与单空间空态提示，保留原有单空间明细全部卡片；[strings.xml](../../../app/src/main/res/values/strings.xml) 补充对应文案。
    - **双空间合并备份**：新增 [BackupBundle.kt](../../../app/src/main/java/com/av123/video/data/repository/BackupBundle.kt)（`BackupBundle { bundleVersion, exportedAt, spaces, appSettings, secrets }`、统一解包与旧版单库识别、跨空间计数合并与上限校验）与 [BackupBundleRepository.kt](../../../app/src/main/java/com/av123/video/data/repository/BackupBundleRepository.kt)（一次导出全部空间合并备份；导入按 `workspaceId` 路由到各自数据库，旧版单库 JSON 固定导入 `default` 空间；外层设置与密钥仅保存/恢复一份）；[BackupRepository.kt](../../../app/src/main/java/com/av123/video/data/repository/BackupRepository.kt) 增加 `avatarDir` 以隔离独立空间本地头像，并扩展 `BackupPreview` 的 `spaceCounts` / `isBundle`；[ActressAvatarStore.kt](../../../app/src/main/java/com/av123/video/data/repository/ActressAvatarStore.kt) 的 `encodeLocalAvatarBase64()` / `decodeBackupAvatarToLocalFile()` 支持 `dirOverride`；[VideoHubApp.kt](../../../app/src/main/java/com/av123/video/VideoHubApp.kt) 挂载 `backupBundleRepository` 并为独立空间备份仓库传入专属头像目录；[SettingsCategoryScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/settings/SettingsCategoryScreen.kt) 与 [BackupDialogs.kt](../../../app/src/main/java/com/av123/video/ui/screens/settings/BackupDialogs.kt) 改用合并备份仓库并展示「合并导出全部空间」「包含空间」「旧版单库导入默认空间」提示。
    - **三站等宽矢量图标**：新增 [SiteSwitcherIcons.kt](../../../app/src/main/java/com/av123/video/ui/components/SiteSwitcherIcons.kt)，以统一 26×16 设计坐标绘制 `123` / `LTX` / 宽椭圆 `G` 三枚矢量图标（未知站点回退文字短标）；[SiteSwitcherPill.kt](../../../app/src/main/java/com/av123/video/ui/components/SiteSwitcherPill.kt) 接入矢量图标并保留 `contentDescription` 无障碍语义；同步更新 [SiteSwitcherPillTest.kt](../../../app/src/androidTest/java/com/av123/video/ui/components/SiteSwitcherPillTest.kt) 与 [SiteNavigationComponentsTest.kt](../../../app/src/test/java/com/av123/video/ui/components/SiteNavigationComponentsTest.kt)。
    - 新增/更新单测：[WatchStatsTest.kt](../../../app/src/test/java/com/av123/video/data/repository/WatchStatsTest.kt) 新增跨空间合并 2 项、新增 [BackupBundleTest.kt](../../../app/src/test/java/com/av123/video/data/repository/BackupBundleTest.kt) 6 项（双空间往返、旧版单库归入 `default`、计数聚合、版本/格式校验、本地头像计数）。
  - **提交 2 / 3（真机复验图标宽度）**：
    - `3bb654b` — `fix(ui): 加宽 Guru 矢量图标以对齐三站视觉宽度`（`radiusX 6.30f → 7.10f`）
    - `835511a` — `fix(ui): 微调 Guru 矢量图标宽度以对齐三站等宽`（`radiusX 7.10f → 7.80f`）
  - **门禁**：`:app:testDebugUnitTest`（**892/892**，0 失败）、`:app:compileDebugAndroidTestKotlin`、`:app:compileReleaseKotlin`、`:app:lintDebug`、`:app:assembleDebug` 全通过；`git grep` 弹窗原生调用仅 `AppLockGate.kt:830`。
  - **独立真机 ADB 验收结果（`b67bb66c` / `com.av123.video.glass.debug`，证据在 `verify/verify-batch5/`）**：
    - **通过**：覆盖安装保留数据、冷启动与全程 0 崩溃 / 0 ANR；首页/频道/搜索顶栏三枚矢量图标在浅/深色与 361dp 窄屏下无裁切/重叠，最终像素测量 `123=15.7dp`、`LTX=16.3dp`、`G=15.7dp`（最大差 0.6dp）、高度约 11dp；统计页「全部空间 / 当前空间」切换正常，实测全部空间累计 `27小时44分钟` = 默认 `27小时39分钟` + Guru `5分钟`（DB 原始毫秒值精确吻合），各空间明细两行展示正常；备份导出弹窗提示合并导出全部空间，导出 JSON 顶层含 `bundleVersion=1` 与 `appSettings`，`spaces` 同时含 `default`/`guru` 且空间内无重复设置/密钥；导入往返预览显示「包含空间：默认空间、Guru 空间」，导入前后两库各表计数与 `watch_daily` 毫秒值完全不变；旧版单库 JSON 预览提示导入到「默认空间」，导入后仅 `videohub.db` 新增测试搜索词、`space_guru.db` 保持隔离；统计页与备份弹窗浅/深色可读性正常，测试后已恢复系统浅色模式。
    - **已知非阻断观察**：搜索页搜索历史按既有设计统一读取主库 `videohub.db` 单列表（三站共享展示），与 `space_guru.db` 内历史搜索词不互通；备份导出仍按空间表分别导出 `searchKeywords`，属既有 UI 设计与备份口径差异，不在 Batch 5 范围内改动。
  - **下批（Batch 6）注意**：`docs/plans/v2.5.0-guru-integration/` 及 `verify/verify-batch5/` 仍保持未跟踪状态；Batch 6 涉及 `MediaCache` 站点级缓存键参数、MP4 Range 缓存评估与独立 `Mp4DownloadManager`（不做时间段下载），真机验收需另开新对话按 `PROMPTS.md` 执行。

- **2026-12-28（Batch 5 代码审阅收尾修复，分支 `release/v2.4.5-glass`）**
  - **提交**：`6fc6417` — `fix(backup,stats,ui): 优化三站字标比例、备份导入复用与统计空态口径`
    - **三站图标自然比例**：[SiteSwitcherIcons.kt](../../../app/src/main/java/com/av123/video/ui/components/SiteSwitcherIcons.kt) 改为系统 ExtraBold 字体轮廓字标 `123` / `LTX` / `GRU`，仅按统一字高等比缩放、不横向拉伸压扁字形，三枚三字符字标居中绘制并保留 `contentDescription`；设计画布 32×16，`GRU` 适当收紧字距平衡视觉宽度；同步更新 [SiteNavigationComponentsTest.kt](../../../app/src/test/java/com/av123/video/ui/components/SiteNavigationComponentsTest.kt)。
    - **消除备份重复编解码**：[BackupRepository.kt](../../../app/src/main/java/com/av123/video/data/repository/BackupRepository.kt) 提取 `internal suspend fun importDecodedBackup(data, rawSizeBytes, selection)`，对外 `importJson(raw, selection)` 签名与行为不变；[BackupBundleRepository.kt](../../../app/src/main/java/com/av123/video/data/repository/BackupBundleRepository.kt) 直接传入已解码 `BackupData`，移除逐空间 `encodeBackup` + 重新解析。
    - **边界处理与口径统一**：[BackupBundle.kt](../../../app/src/main/java/com/av123/video/data/repository/BackupBundle.kt) 新增 `hasBackupSecrets()`、`filterKnownBackupSpaces()`、`formatPartialImportFailure()`、`buildBackupPreview()`；部分导入失败文案明确「已导入生效空间 + 失败空间 + 其余空间未导入」；预览/导入结果显式列出被跳过的未注册 `workspaceId`；`exportBackup` 的 `includesSecrets` 与预览/解码统一按 Token 非空白判断；`maxSchemaVersion` 改为按子空间实际 `schemaVersion` 计算（`spaces` 为空时兜底 `BACKUP_SCHEMA_VERSION`）。
    - **空间名映射与导出文案**：新增 [WorkspaceNames.kt](../../../app/src/main/java/com/av123/video/ui/util/WorkspaceNames.kt) 统一 `workspaceDisplayName` 映射；[SettingsCategoryScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/settings/SettingsCategoryScreen.kt)、[StatsScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/stats/StatsScreen.kt)、[WorkspaceSwitcherChip.kt](../../../app/src/main/java/com/av123/video/ui/components/WorkspaceSwitcherChip.kt)、[ProfileScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/profile/ProfileScreen.kt) 复用该映射；`backup_export_all_spaces_note` 改为按实际导出空间动态拼接，并在导入预览/导入摘要展示跳过未知空间提示（[BackupDialogs.kt](../../../app/src/main/java/com/av123/video/ui/screens/settings/BackupDialogs.kt)、[strings.xml](../../../app/src/main/res/values/strings.xml)）。
    - **统计页空态与切换器**：[WatchStats.kt](../../../app/src/main/java/com/av123/video/data/repository/WatchStats.kt) 新增 `WatchStats.hasWatchData`（`totalVideos > 0 || totalMs > 0L`）；[StatsScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/stats/StatsScreen.kt) 空态判断改用该口径（仅有 `watch_daily` 时不再误显空态），`StatsScopeSwitcher` 改为渐变底 + 细描边的轻量玻璃外观（无模糊/阴影额外开销，颜色过渡 `tween(180)`）。
    - **单测补充**：[BackupBundleTest.kt](../../../app/src/test/java/com/av123/video/data/repository/BackupBundleTest.kt) 新增未知空间跳过与预览、空间过滤顺序、部分导入失败文案、`maxSchemaVersion` 实际值、`hasBackupSecrets` 口径与空白 Token 预览 6 项；[WatchStatsTest.kt](../../../app/src/test/java/com/av123/video/data/repository/WatchStatsTest.kt) 新增仅有 `watch_daily` 无历史记录的统计结果与 `hasWatchData` 口径 1 项。
  - **门禁**：`:app:testDebugUnitTest`（**899/899**，0 失败）、`:app:compileDebugAndroidTestKotlin`、`:app:compileReleaseKotlin`、`:app:lintDebug`、`:app:assembleDebug` 全通过；`git grep` 弹窗原生调用仅 `AppLockGate.kt:830`；真机 `b67bb66c` 覆盖安装并补拍浅/深色顶栏截图 `verify/verify-batch5/fix_icon_light.png` / `fix_icon_dark.png`，确认 `123` / `LTX` / `GRU` 自然比例、居中无裁切且 `logcat -b crash` 无崩溃。
  - **清理**：`docs/plans/v2.5.0-guru-integration/verify/verify-batch5/` 等临时截图/XML 保持未跟踪，未混入代码提交。

- **2026-12-28（Batch 6 代码完成，待真机验收，分支 `release/v2.4.5-glass`）**
  - **提交 1**：`7796c2c` — `feat(cache): 接入站点级 ephemeralQueryParams 缓存键过滤与本地 MP4 播放支持`
    - [MediaCacheKeyAndEviction.kt](../../../app/src/main/java/com/av123/video/data/playback/MediaCacheKeyAndEviction.kt)：`buildMediaCacheKey()` 新增 `extraEphemeralQueryParams`（大小写不敏感剥离站点级时效参数如 `v-acctoken`），并新增 `isLocalFilePlaybackUrl()`；
    - [SiteRegistry.kt](../../../app/src/main/java/com/av123/video/data/source/SiteRegistry.kt)：新增 `ephemeralQueryParamsFor(siteId, url)`（优先按站点能力查询，缺省按配置域名补查，绝不跨站泄露）；
    - [MediaCache.kt](../../../app/src/main/java/com/av123/video/data/playback/MediaCache.kt)：新增 `siteEphemeralParamsRouter` 并在全部 7 处 `buildMediaCacheKey` 调用点透传；[VideoHubApp.kt](../../../app/src/main/java/com/av123/video/VideoHubApp.kt) 完成挂载；
    - [PlayerViewModel.kt](../../../app/src/main/java/com/av123/video/ui/components/player/PlayerViewModel.kt)：支持通过 `DefaultDataSource.Factory` 离线播放本地 `file://` MP4 文件；
    - 单测补充：[MediaCacheKeyAndPrefetchTest.kt](../../../app/src/test/java/com/av123/video/data/playback/MediaCacheKeyAndPrefetchTest.kt)（`v-acctoken` 大小写剥离与 `file://` 判定）及 [SiteCapabilitiesAndWorkspaceTest.kt](../../../app/src/test/java/com/av123/video/data/source/SiteCapabilitiesAndWorkspaceTest.kt)。
  - **MP4 在线 Range 缓存评估结论（已记录，保持 `useMediaCache = false`）**：
    1. **内存暂存失效**：`DynamicAutoOrStagingDataSource` 对未达观看门槛的流要求整段 `open()` 读入内存（受 `DEFAULT_MEMORY_STAGING_MAX_ENTRY_BYTES` 限制）；渐进式 MP4 发起无长度上限的 `Range: bytes=0-`（`C.LENGTH_UNSET`），必然触发溢出丢弃；
    2. **预算挤压风险**：单片 Guru 720p/1080p MP4 体积通常为数百 MB–1.5 GB，直接写入 `exo-media` 会以 5 MB `.exo` 块迅速挤占默认 1 GB 自动缓存上限，误淘汰 `123` / `LTX` 已缓存 HLS 分片；
    3. **索引模型差异**：`exo-media-index.json` 以 HLS `#EXTM3U` / `segmentKeys` / `segmentDurationsMs` 为核心模型，不适合直接承载单文件字节区间；
    4. **结论**：在线流式 MP4 保持绕过 `exo-media`（`useMediaCache = false`），站点级 `ephemeralQueryParams` 过滤已就位以备后续独立 MP4 Range 磁盘池扩展；已完成整片离线下载的 MP4 直接经 `file://` 零流量离线播放。
  - **提交 2**：`4e60aeb` — `feat(download): 实现独立 Mp4DownloadManager 与断点续传持久化索引`
    - 新增 [Mp4DownloadModels.kt](../../../app/src/main/java/com/av123/video/data/playback/Mp4DownloadModels.kt)、[Mp4DownloadStore.kt](../../../app/src/main/java/com/av123/video/data/playback/Mp4DownloadStore.kt)、[Mp4DownloadManager.kt](../../../app/src/main/java/com/av123/video/data/playback/Mp4DownloadManager.kt)：
      - 独立目录 `filesDir/offline-mp4/` 与原子写入索引 `mp4-downloads-index.json`，下载中用 `.part`，完整落盘后原子重命名为 `.mp4`；
      - 重启自动对账（残留 `DOWNLOADING` → `PAUSED` 并同步 `.part` 真实字节，缺失最终文件的 `COMPLETED` 自动清理）；
      - 仅支持整片 Range 下载与续传（**不做时间段下载**）；续传及普通 `403` 自动经 `sourceResolver` 重拉详情刷新 `kt_acctoken` / `v-acctoken` / 302 地址；`403 'Wrong IP'` 直接熔断报错并保留 `.part`；处理 `206` 追加、`200` 忽略 Range 重置、`416` 已完整升格；播放中禁止删除；
    - [OfflineDownloadManager.kt](../../../app/src/main/java/com/av123/video/data/playback/OfflineDownloadManager.kt) 的 `OfflineDownloadTask` 新增 `totalBytes` / `isByteProgress`；[MediaCacheIndexModels.kt](../../../app/src/main/java/com/av123/video/data/playback/MediaCacheIndexModels.kt) 的 `CachedVideoMedia` 新增 `isMp4File`；
    - 新增 [Mp4DownloadTest.kt](../../../app/src/test/java/com/av123/video/data/playback/Mp4DownloadTest.kt)（Range 解析、启动对账、整片下载/播放中防删/清理、暂停+重启模拟+206 续传、普通 403 重刷与 `'Wrong IP'` 熔断、`200` 重置防拼接损坏）。
  - **提交 3**：`5824a2e` — `feat(guru): 启用 Guru 整片离线下载并接通详情、下载与存储页面`
    - [SiteCapabilities.kt](../../../app/src/main/java/com/av123/video/data/source/SiteCapabilities.kt)、[SiteConfigLoader.kt](../../../app/src/main/java/com/av123/video/data/source/SiteConfigLoader.kt) 与 [site-config.json](../../../app/src/main/assets/site-config.json) 启用 `Guru.supportsOfflineDownload = true`（Bundle `version = 7`，`guru.version = 4`）；
    - [CacheManager.kt](../../../app/src/main/java/com/av123/video/data/repository/CacheManager.kt) 与 [VideoHubApp.kt](../../../app/src/main/java/com/av123/video/VideoHubApp.kt) 挂载 `mp4DownloadManager`，将已完成 MP4 合并计入 `manualDownloadBytes` / `manualDownloadCount` 与 `manualDownloadVideos()`（不计入自动缓存 `totalBytes`），删除自动路由至 `Mp4DownloadManager.deleteDownload`；
    - [DetailViewModel.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailViewModel.kt) 接入 `offlineMp4SourceProvider` 与 `offlineMp4SnapshotProvider`（断网自动回落已下载档位，本地 `file://` 跳过 HTTP 校验）；
    - [DetailComponents.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailComponents.kt)、[DetailContent.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailContent.kt)、[DetailOfflineSheet.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailOfflineSheet.kt) 与 [DetailScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailScreen.kt)：MP4 详情页显示对称双按钮「收藏 / 离线」，离线弹层仅保留「整片下载」（隐藏「仅锁定已看缓存」「指定时间段缓存」与「移回自动缓存池」），展示字节级进度；
    - [DownloadsScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/downloads/DownloadsScreen.kt)、[StorageDetailScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/storage/StorageDetailScreen.kt)、[ProfileScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/profile/ProfileScreen.kt) 与 [strings.xml](../../../app/src/main/res/values/strings.xml)：合并展示 MP4 下载任务与已完成条目（`16:9` 缩略图、`整片 MP4` 文案、字节进度、独立删除确认文案及个人页计数汇总）。
  - **门禁**：`:app:testDebugUnitTest`（**911/911**，141 suites，0 失败）、`:app:compileDebugAndroidTestKotlin`、`:app:lintDebug`、`:app:assembleDebug`、`:app:compileReleaseKotlin` 全通过；`git grep` 弹窗原生调用仅 `AppLockGate.kt:830`。
  - **真机验收修复提交**：
    - `91ce4f0` — `fix(download): 关闭 MP4 下载客户端 callTimeout 并增加瞬时断流自动续传重试`
      - 根因：首轮真机验收中 `Mp4DownloadManager.create()` 经 `HttpClient.client.newBuilder()` 继承了 `callTimeout(30_000L)`，导致耗时超过 30 秒的整片 MP4 下载均在 HTTP/2 下报 `stream was reset: CANCEL`；
      - 提取 `internal fun buildDownloadHttpClient()` 显式 `.callTimeout(0L, TimeUnit.SECONDS)`（保留 `connectTimeout(25s)` / `readTimeout(30s)`），并在 `runDownloadLoop()` 增加瞬时 `IOException` 有界自动 Range 续传重试（退避 `1s→2s`，单次无增长上限 2 次、总上限 6 次）；
      - [Mp4DownloadTest.kt](../../../app/src/test/java/com/av123/video/data/playback/Mp4DownloadTest.kt) 新增 2 项单测验证 `callTimeoutMillis == 0` 与中途断流自动 Range 续传完整落盘。
    - `fbac27c` — `fix(ui): 无编号 MP4 下载条目不再拼接大写 slug 前缀`
      - [DownloadsScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/downloads/DownloadsScreen.kt) 与 [StorageDetailScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/storage/StorageDetailScreen.kt) 对 `code` 为空的 MP4 下载任务/已完成条目及标题预览弹窗不再拼装大写 slug 前缀。
  - **独立真机 ADB 验收结果（`b67bb66c` / `com.av123.video.glass.debug`，证据在 `verify/verify-batch6/`）**：
    - **首轮（`5824a2e`）**：冷启动、Guru 详情对称双按钮「收藏 / 离线」、弹层仅保留「整片下载」（无时间段滑块与锁定选项）、字节进度刷新、暂停与 `am force-stop` 强杀进程恢复 `PAUSED`（`12,320,768` B 精确一致）、续传、取消清理 `.part` 与索引、深浅色可读性、`123`/`LTX` 回归与 `0` 崩溃均通过；精准发现 30s `callTimeout` 中断（P0）与无编号 slug 前缀（P2）。
    - **复测（`fbac27c`）全部通过**：
      - 样本 `[BrattySis] - Angel Gostosa Deepthroats My Dick - S32:E1`（`22:09`、`480p`、`144,646,137` B / `137.9 MB`）：`23:27:01` 启动，突破 30s（78.7s 时单击「暂停」立即停在 `14,811,136` B 与 `.part` 完全一致，单击「继续缓存」立即续传），最终于 `23:42:36` 完成并由 `.part` 原子提交为 `823a18a3e0c6cdc64099b189.mp4`（`144,646,137` B），索引 `status=COMPLETED`；
      - 「正在下载」「已离线」「手动下载」三处均仅显示正文标题、无 slug 前缀、`16:9` 封面、`整片 MP4` 文案、无分片条；
      - 「我的」页「离线」计数 `1`、「存储空间」自动缓存 `65.2 MB`（不含该 MP4），「手动下载」`137.9 MB`（`1 部 · 独立统计`）；
      - 详情页按钮变为 `已缓存`，弹层显示「当前清晰度已完整离线」（无「移回自动缓存池」）；断网（关闭 Wi-Fi/移动数据，测后恢复）可正常起播本地 `480p` 并推进进度（`01:51 → 02:42`）；
      - 删除弹窗文案为「整片 MP4 离线文件」（无「1 分片」），清理后列表清空、`.mp4` 文件删除、索引归空、「我的 → 离线」计数回落为 `0`；
      - 系统已恢复浅色模式与网络连接，全程 `logcat -b crash` 为空（**0 崩溃**）。
  - **已知非阻断 P3 体验建议（已于 2026-12-29 收尾修复）**：
    1. ~~详情页已完成 MP4 离线弹层顶部提示条与下方卡片副标题重复展示了同一句描述文案~~ → 已在 `DetailOfflineSheet.kt` 隐藏重复顶部卡片；
    2. ~~退出播放返回栈下已打开的「手动下载」时，`播放中` 状态未实时订阅刷新（退出重进恢复删除按钮）~~ → 已在 `MediaCache` 新增 `activePlaybackRevision` `StateFlow` 并在 `StorageDetailScreen` / `DownloadsScreen` 实时订阅；
    3. ~~删除弹窗对 Guru 多清晰度 MP4 显示 `（选集 3）`，可优先取 `episodeLabel`（如 `480p`）~~ → 已在 `StorageDetailScreen` 与 `DownloadsScreen` 优先使用 `episodeLabel`；
    4. ~~断网从「手动下载」刚进入详情页时，先尝试联网拉取详情约 10s 后才回退本地 MP4 起播~~ → 已在 `DetailViewModel.init` 直接优先挂载已完成离线 MP4（同步更新 `episodeSwitchState`），实现本地秒开；
    5. 同步调整备份导出策略：**导出备份不再包含搜索历史（`searchKeywords`）**，导入旧版备份仍保留兼容还原。
  - **清理与后续**：`docs/plans/v2.5.0-guru-integration/`（含 `verify/verify-batch5/`、`verify/verify-batch6/` 临时截图）仍保持未跟踪；**Batch 1–6 及 P3 体验修复已完成，Batch 7（MP4 多线程分片下载，开工前务必先提示用户测速）与 Batch 8（独立在线 MP4 字节块 Range 缓存池）已登记为后续规划。**
  - **补充记录（2026-12-29）**：
    - 已提交 `0021521`（导出备份不再包含搜索历史，导入保留旧版兼容）与 `5ced472`（修复上述 4 条 P3 离线 MP4 体验问题）；门禁 914/914 单测、`compileReleaseKotlin`、`lintDebug` 与弹窗扫描全部通过。
    - 确认 `WesternTpdbAutoEnricher.persistToWorkspaceOverrideDao()` 在视频详情页自动补全时已一次写入全部 TPDB 扩展字段到 `space_guru.db` 的 `actress_overrides`，无需在创作者详情页重复手动拉取。
    - 确认 `PageCacheStore` 目前对三站（`123`/`LTX`/`Guru`）均无 `parserVersion` 字段；后续若再改解析结构，可考虑补版本号自动失效旧缓存。

- **2026-12-29（Batch 7 完成，分支 `release/v2.4.5-glass`）**
  - **开工前真机双节点 1/2/4 线程并发 Range 测速（`b67bb66c` / `PKG110`，12s 并发采样）**：
    - `d305369.fpvcdn.com`（480p，`67.159.54.178`）：1T `19 KB/s` → 2T `94 KB/s` → 4T **`405 KB/s`**，全 `206`；
    - `fpvcdn.com → ahcdn.com`（1080p/标 2160m，`45.143.251.149`）：1T `107 KB/s` → 2T `305 KB/s` → 4T `234 KB/s`（其中 1 路卡在裸域 `fpvcdn.com` IPv6 302 握手超时），有效路全 `206`；
    - 全程 **0 次 `403` / `429` / `'Wrong IP'`**；据此确定由主协调器**先单次探测预解析 302 最终 CDN 直链**再下发并发分片。
  - **提交 1**：`4ca7f81` — `feat(download): 实现 MP4 多线程分片下载、并发配置记忆与断点续传`
    - **设置持久化**：[SettingsStore.kt](../../../app/src/main/java/com/av123/video/data/prefs/SettingsStore.kt) 新增 `mp4MultiThreadEnabled`（默认 **`false` 不勾选**）、`mp4MultiThreadCount`（默认 **`4`**，可选 **`2 / 4 / 8 / 16 / 32`**）及 `normalizeMp4DownloadThreadCount()`，自动纳入 `BackupBundle` 全局设置备份；[VideoHubApp.kt](../../../app/src/main/java/com/av123/video/VideoHubApp.kt) 新增对应 setter。
    - **分片并发引擎**：[Mp4DownloadModels.kt](../../../app/src/main/java/com/av123/video/data/playback/Mp4DownloadModels.kt)、[Mp4DownloadStore.kt](../../../app/src/main/java/com/av123/video/data/playback/Mp4DownloadStore.kt)、[Mp4DownloadManager.kt](../../../app/src/main/java/com/av123/video/data/playback/Mp4DownloadManager.kt)、[OfflineDownloadManager.kt](../../../app/src/main/java/com/av123/video/data/playback/OfflineDownloadManager.kt)：
      - `planMp4Segments()` 连续无重叠区间切分，小文件自动钳位；
      - 独立 `.part.{index}` 分片文件落盘，重启/强杀对账以磁盘真实长度夹紧同步进度，完成后校验每片长度与总字节、经 `.merge` 原子提交为 `.mp4` 后清理全部分片；
      - 启动时单次 `Range: bytes=0-0` 探测并预解析 302 最终直链，跨域名自动剥离 `Cookie`，服务端不支持 Range 或返回 `200` 时自动降级单线程；
      - `Mutex` + `sourceGeneration` 实现 single-flight `403` 统一刷新（避免并发风暴），遇 `'Wrong IP'` 立即熔断并取消全部兄弟请求、保留 `.part.*`；
      - `buildDownloadHttpClient()` 扩大 `ConnectionPool(36, 2, TimeUnit.MINUTES)` 以支撑最高 32 并发。
    - **UI 接入**：[DetailOfflineSheet.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailOfflineSheet.kt)、[DetailScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailScreen.kt)、[DownloadsScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/downloads/DownloadsScreen.kt)、[strings.xml](../../../app/src/main/res/values/strings.xml)：默认不勾选多线程，勾选展开 `2 / 4 / 8 / 16 / 32` 芯片并记忆选择（暂停/失败续传态也可调整）；进度行与任务卡展示 `N线程` 标识。
    - **单测**：[Mp4DownloadTest.kt](../../../app/src/test/java/com/av123/video/data/playback/Mp4DownloadTest.kt) 新增 9 项用例（设置默认值/归一化、分片切分、`.part.*` 对账、4/16/32 线程 SHA-256 完整性、302 单次预解析、`200` 降级单线程、多线程暂停重启续传、single-flight `403` 刷新、`'Wrong IP'` 熔断清理）。
  - **门禁**：`:app:testDebugUnitTest`（**932/932**，0 失败）、`:app:compileDebugAndroidTestKotlin`、`:app:lintDebug`、`:app:assembleDebug`、`:app:compileReleaseKotlin` 全通过；`git grep` 弹窗原生调用仅 `AppLockGate.kt:830`。
  - **独立真机 ADB 验收结果（`b67bb66c` / `com.av123.video.glass.debug`，证据在 `verify/verify-batch7/`）**：
    - 测试样本：`Brunette and Redhead Quickie Blowjob`（`11:23`、`480p`、`75,624,970` B / `72.1 MB`）；
    - **UI 与记忆**：默认未勾选隐藏档位；勾选展开 `2/4/8/16/32` 且默认选中 `4`（浅/深色无裁切重叠）；切换 `8` 后 `force-stop` 重启仍保持勾选与 `8线程`；
    - **测速对比（0 → 30.5s）**：单线程总平均 `180.5 KB/s`（稳态 `210.8 KB/s`） vs **4 线程总平均 `604.3 KB/s`（`3.35×`） / 稳态 `704.6 KB/s`（`3.34×`）**，续传阶段达 `882.6 KB/s`；
    - **强杀续传**：强杀前索引 `31,465,472` B，磁盘 4 个 `.part.*` 实际 **`32,243,712` B**，重启后自动精确校准为 `已暂停 · 4线程` / `32,243,712` B（**100% 字节一致**），续传未归零；
    - **完整性与播放**：完成仅剩正式 `.mp4`（`75,624,970` B，无 `.part.*`/`.merge` 残留），文件头 `ftypisom` / `isomiso2avc1mp41`，`sha256sum = 56f51bb334204f04297a8e325c7265d9698573693dc282fdef055d853d31e861`，本地播放正常推进至 `00:30 / 11:23`，删除清理干净，系统已恢复浅色模式，**全程 0 崩溃**。
  - **验收修复提交 2 / 3**：
    - `1565786` — `fix(ui): 优化离线任务卡片进度排版并补齐多线程勾选项无障碍语义`（状态/线程与百分比置进度条上方、字节进度置下方，消除 `正在下载 · 4线程27` / `已暂停12.6 MB/` 裁切；勾选行改为 `toggleable(Role.Checkbox)` + `Checkbox(onCheckedChange = null)` 透出准确 `checked` 语义）；
    - `3eadd83` — `fix(ui): 同单位合并显示离线下载字节进度避免小屏省略`（`12.6/328.9 MB`、`2.2/203.8 MB` 等真机复拍 `downloads_fixed2.png` 完整无省略）。
  - **下批（Batch 8）**：独立在线 MP4 字节块 Range 缓存池（与 `exo-media`、`offline-mp4` 三池彻底隔离并接入存储空间页）。

- **2026-12-29（Batch 8 代码完成，待真机验收，分支 `release/v2.4.5-glass`）**
  - **提交 1**：`6c7c2d5` — `feat(cache): 新增独立在线 MP4 字节块 Range 缓存池与流式数据源`
    - 新增 [Mp4RangeCacheModels.kt](../../../app/src/main/java/com/av123/video/data/playback/Mp4RangeCacheModels.kt)：`mp4-range-cache/` 目录与索引结构、1 MiB 块目标、64 KiB 提前 `close` 刷盘门槛、半开区间差集 `subtractByteIntervals()`、块查找/裁剪、保护优先块级 LRU `selectMp4RangeSpansToEvict()` 与启动对账 `reconcileMp4RangeEntriesOnStartup()`。
    - 新增 [Mp4RangeCacheStore.kt](../../../app/src/main/java/com/av123/video/data/playback/Mp4RangeCacheStore.kt)：无 Context 依赖磁盘存储，`.tmp → .blk` 与索引 `.tmp` 原子重命名、`touch` 批量节流刷盘、自动清理残留 `.tmp` 与孤儿文件/目录、独立容量上限与块级 LRU 淘汰。
    - 新增 [Mp4RangeCacheDataSource.kt](../../../app/src/main/java/com/av123/video/data/playback/Mp4RangeCacheDataSource.kt)：拆分为零 `android.net.Uri` 依赖的 `Mp4RangeStreamSession` 与 Media3 薄适配器 `Mp4RangeCacheDataSource`；固定 1 MiB 写盘缓冲（免疫 `Range: bytes=0-` 无上限流内存膨胀）、跨块无缝衔接、后方缓存块裁剪上游空洞、原样透传上游异常（保留 `403` 重刷与 `'Wrong IP'` 熔断）、兼容写盘门槛与「仅内存不写闪存」开关（已有磁盘块仍只读命中）。
    - 新增 [Mp4RangeCache.kt](../../../app/src/main/java/com/av123/video/data/playback/Mp4RangeCache.kt)：单例池管理、复用 `buildMediaCacheKey` + `siteEphemeralParamsRouter` 剥离 `v-acctoken` 等时效参数、解锁前有界头部暂存（上限 4 MiB，覆盖 `moov` 文件头，30s 解锁后零流量落盘）。
    - 新增 [Mp4RangeCacheTest.kt](../../../app/src/test/java/com/av123/video/data/playback/Mp4RangeCacheTest.kt)（9 项纯 JVM 单测覆盖区间差集、边界查找、块级 LRU、启动对账/孤儿清理、重叠写入、`v-acctoken` 剥离、无上限流/Seek 零流量命中/空洞裁剪、写盘门槛/仅内存模式、异常原样透传）。
  - **提交 2**：`5a9bf18` — `feat(storage): 接入在线 MP4 Range 缓存配额、播放器路由与存储空间页`
    - [SettingsStore.kt](../../../app/src/main/java/com/av123/video/data/prefs/SettingsStore.kt)：新增 `mp4RangeCacheLimitBytes`（默认 `1.0 GB`，复用 `clampMediaCacheLimitBytes`，自动纳入 `BackupBundle` 全局设置备份）。
    - [CacheManager.kt](../../../app/src/main/java/com/av123/video/data/repository/CacheManager.kt)：新增 `CacheKind.MP4_RANGE`（纳入 `clearableKinds` 独立统计与清理，单次扫盘独立归桶且 `clearOtherFiles()` 跳过 `mp4-range-cache`）、`applyMp4RangeLimit()` 与 `CacheClearRoute.clearMp4Range` 隔离路由。
    - [VideoHubApp.kt](../../../app/src/main/java/com/av123/video/VideoHubApp.kt)：挂载 `Mp4RangeCache.siteEphemeralParamsRouter`、同步 `memoryOnlySegmentCache` 与 `mp4RangeLimitBytes` 配额下发。
    - [PlayerUiModels.kt](../../../app/src/main/java/com/av123/video/ui/components/player/PlayerUiModels.kt)、[PlayerViewModel.kt](../../../app/src/main/java/com/av123/video/ui/components/player/PlayerViewModel.kt)、[VideoPlayer.kt](../../../app/src/main/java/com/av123/video/ui/components/player/VideoPlayer.kt)、[DetailScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailScreen.kt)、[DetailViewModel.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailViewModel.kt)：`PROGRESSIVE_MP4` 在线播放切换至 `useMp4RangeCache = true`（本地 `file://` 仍走 `FileDataSource`），30s 观看门槛触发 `Mp4RangeCache.unlockDiskCache()`，生命周期独立追踪 `Mp4RangeCache.onPlayerCreated/Released`。
    - [StorageComponents.kt](../../../app/src/main/java/com/av123/video/ui/screens/storage/StorageComponents.kt)、[StorageScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/storage/StorageScreen.kt)、[StorageDetailScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/storage/StorageDetailScreen.kt)、[strings.xml](../../../app/src/main/res/values/strings.xml)：存储空间页新增「在线 MP4 缓存」分区行、环形占比、独立上限设置弹窗（预设 `0.5/1/2/4 GB` + 自定义）与明细页（字节块数、条目数、独立上限、块级 LRU 策略）。
    - [CacheManagerClearRouteTest.kt](../../../app/src/test/java/com/av123/video/data/repository/CacheManagerClearRouteTest.kt)：补充 `CacheKind.MP4_RANGE` 隔离路由断言。
  - **门禁**：`:app:testDebugUnitTest`（**941/941**，0 失败）、`:app:compileDebugAndroidTestKotlin`、`:app:lintDebug`（0 错误）、`:app:assembleDebug`、`:app:compileReleaseKotlin` 全通过；`git grep` 弹窗原生调用仅 `AppLockGate.kt:830`。
  - **独立真机 ADB 验收结果（`b67bb66c` / `com.av123.video.glass.debug`，证据在 `verify/verify-batch8/`）**：
    - **基线**：`cache/exo-media` = `295` 文件 / `426,997,120` B；`cache/mp4-range-cache` = 不存在（`0`）；`files/offline-mp4` = `15` 文件 / `2,616,544,369` B。
    - **30s 写盘门槛与时效参数剥离**：播放未离线样本 `Ellie Nova Refuses to Take No - Stepsis Seduction`（1080p，`851,140,678` B），全程无 `403` / `'Wrong IP'`；`<25s`（`00:10`）时 `mp4-range-cache` 为 `0` 个 `.blk` 无索引；`>35s` 后瞬间（`54ms`）将 4 MiB 头部暂存块（`0-1048576.blk`..`3145728-4194304.blk`）刷盘并续写 1 MiB 顺序块，`cacheKey` 已完整剥离 `v-acctoken` 等时效参数，所有 `.blk` 字节严格等于 `end - start` 且无 `.tmp` 残留。
    - **拖动 Seek 与重开复用**：回拖 `00:00` 秒开；前拖至 61%（`20:06`）续播 20s 后索引共 `53` 块、`0` 重叠、`2` 处稀疏空洞；退出重开同视频完全复用同一 `entryId=28f34cf95d7c1fbf918a0aef` 与 `cacheKey`，头部块 `lastTouchMs` 命中更新（确认未因 `v-acctoken` 刷新分裂新条目）。最终落盘 `73` 个 `.blk` + `1` 索引 JSON（`75,704,254` B / `72.2 MB`）。
    - **存储空间页、配额与三池零挤压**：浅/深色总览页（总计 `593.6 MB`：`视频分片 407.2 MB` / `在线 MP4 缓存 72.2 MB` / `图片缓存 112.6 MB`）、上限弹层（`0.5/1/2/4 GB` + 自定义 `0.1 GB` 持久化并已恢复 `1 GB`）与明细页展示完整。真机单片峰值 `72.2 MiB` 未超 `100 MiB` 配额下限，物理 LRU 淘汰算法已由 `Mp4RangeCacheTest` JVM 单测覆盖。单独勾选清理 `在线 MP4 缓存` 后该目录归空（`0 B`），而 `cache/exo-media`（`295` 文件 / `426,997,120` B）与 `files/offline-mp4`（`15` 文件 / `2,616,544,369` B）**100% 一致（零误删、零挤压）**。
    - **回归与稳定性**：切回 `123` 播放 `IPZZ-163-L` 正常（`1.30 MB/s`）且 `mp4-range-cache` 保持为空；已恢复浅色模式；**全程 0 崩溃 / 0 ANR**。
  - **非阻断 UI 观察（已于后续 `eddde7e` 修复）**：
    1. ~~存储总览顶部摘要行未并列展示 `在线 MP4` 配额且 `页 / 面` 在 `1264px` 屏宽下断行~~ → 已改为居中 `FlowRow` 展示 4 项不折行配额（含 `在线 MP4`）；
    2. ~~自定义弹窗标题「自定义在线 MP4 缓存上限」在第二行落单一个「限」字~~ → 已精简为「自定义 MP4 缓存上限」；
    3. ~~既有 `图片缓存 / 页面数据 / 网页与临时文件` 副标题存在省略号截断~~ → 已分别精简为 `%1$d 张封面`、`列表 %1$d · 详情 %2$d 条`、`网页缓存与临时文件`。

- **2026-12-29（Batch 8 性能优化与 UI 微调，代码完成待真机复测，分支 `release/v2.4.5-glass`）**
  - **提交 1**：`eddde7e` — `style(storage): 补齐在线 MP4 配额摘要并精简副标题与弹窗标题`
    - [strings.xml](../../../app/src/main/res/values/strings.xml)、[StorageScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/storage/StorageScreen.kt)：总览卡片顶部摘要改用居中 `FlowRow` 并列展示 `分片` / `在线 MP4` / `图片` / `页面` 四项独立不折行配额；自定义弹窗标题精简为「自定义 MP4 缓存上限」；精简 `图片缓存` / `页面数据` / `网页与临时文件` 行副标题消除省略号截断。
  - **提交 2**：`bdcfa67` — `perf(cache): 在线 MP4 Range 缓存升级为 4 MiB 零碎片策略并下沉初始化 IO`
    - [Mp4RangeCacheModels.kt](../../../app/src/main/java/com/av123/video/data/playback/Mp4RangeCacheModels.kt)：`DEFAULT_MP4_RANGE_BLOCK_BYTES` 与 `DEFAULT_MP4_RANGE_MIN_FLUSH_BYTES` 均调整为 **4 MiB**（对齐内存页与 2 MiB F2FS Segment，`moov` 单块覆盖、`fsync` 次数 ÷4），与 `MAX_PRE_UNLOCK_BYTES`（4 MiB）齐平。
    - [Mp4RangeCacheDataSource.kt](../../../app/src/main/java/com/av123/video/data/playback/Mp4RangeCacheDataSource.kt)：移除 `flushWriteBuffer` 中 `start == 0L` 强制落盘小块的逻辑，仅在凑满 4 MiB 完整块或真实 EOF（`knownTotalLength > 0 && start + len >= knownTotalLength`）时才落盘；写缓冲改为按需惰性分配（纯缓存命中/仅内存模式零 4 MiB 分配）；`storeProvider` 改为惰性获取，确保目录扫描与索引对账发生在 ExoPlayer 加载线程。
    - [Mp4RangeCache.kt](../../../app/src/main/java/com/av123/video/data/playback/Mp4RangeCache.kt)、[DetailViewModel.kt](../../../app/src/main/java/com/av123/video/ui/screens/detail/DetailViewModel.kt)：延迟配额淘汰改投后台串行维护线程；`DetailViewModel` 构造期改用无磁盘 IO 的 `peekDiskCacheUnlocked()`，首次磁盘状态检查异步下沉至 `ioDispatcher`。
    - [Mp4RangeCacheTest.kt](../../../app/src/test/java/com/av123/video/data/playback/Mp4RangeCacheTest.kt)：新增 4 MiB 齐平常量断言、`start == 0L` 及 9.5 MiB 非 EOF 中途 `close` 零碎文件测试、真实 EOF 尾块正常落盘测试及 `storeProvider` 惰性初始化测试。
  - **提交 3**：`5ab5cfa` — `perf(download): 整片离线下载复用在线 MP4 缓存块并在完成后去重清理`
    - [Mp4RangeCacheModels.kt](../../../app/src/main/java/com/av123/video/data/playback/Mp4RangeCacheModels.kt)：新增 `mergeContiguousByteIntervals()`。
    - [Mp4RangeCacheStore.kt](../../../app/src/main/java/com/av123/video/data/playback/Mp4RangeCacheStore.kt)：新增 `synchronized(lock)` 保护的 `hasPotentialCache()`、`cachedContiguousIntervals()` 与 `copyRangeToFile()`（严格匹配 `cacheKey + totalLength`，校验磁盘块完整性后经 `.copytmp` 原子写入，避免与 LRU 淘汰或一键清理竞态抛出 `FileNotFoundException`）。
    - [Mp4RangeCache.kt](../../../app/src/main/java/com/av123/video/data/playback/Mp4RangeCache.kt)：`removeVideo()` 增加 `ignoreActivePlayback` 参数，供整片下载完成后立即清理重复在线块（即使详情页播放器仍挂载该视频）并移除写盘解锁态防止即时回写。
    - [Mp4DownloadModels.kt](../../../app/src/main/java/com/av123/video/data/playback/Mp4DownloadModels.kt)、[Mp4DownloadManager.kt](../../../app/src/main/java/com/av123/video/data/playback/Mp4DownloadManager.kt)：新增 `Mp4OnlineCacheBridge` 接口与 `planMp4SegmentsWithCache()`（复用 `subtractByteIntervals()` 计算空洞，命中区间直接安全拷贝进 `.part.{index}` 并标为 `completed = true`，剩余空洞按线程数均匀切分并发 Range 下载，最终复用 `.merge` 原子合并；服务端返回 `200 OK` 降级单线程时自动丢弃预填分片从 0 重下）；单线程与多线程在原子提交 `COMPLETED` 后均立即调用 `removeVideo(ignoreActivePlayback = true)` 释放重复在线缓存。
    - [Mp4RangeCacheTest.kt](../../../app/src/test/java/com/av123/video/data/playback/Mp4RangeCacheTest.kt)（+2 项）、[Mp4DownloadTest.kt](../../../app/src/test/java/com/av123/video/data/playback/Mp4DownloadTest.kt)（+5 项）：覆盖区间合并、`copyRangeToFile` 严格长度校验与跨块原子拷贝、缓存复用跳过命中字节且 SHA-256 一致、`totalLength` 不匹配拒绝复用、`200 OK` 降级丢弃预填并单线程完成去重、100% 命中零正文请求完成去重。
  - **门禁**：`:app:testDebugUnitTest`（**951/951**，144 suites，0 失败，0 跳过）、`:app:compileDebugAndroidTestKotlin`、`:app:lintDebug`、`:app:assembleDebug`、`:app:compileReleaseKotlin`（串行）全部通过；`git grep` 弹窗原生调用仅 `AppLockGate.kt:830`。
  - **真机复测发现并修复（2026-12-30，分支 `release/v2.4.5-glass`，证据在 `verify/verify-batch8-opt/`）**：
    - **首轮复测（`5ab5cfa`）**：
      - 通过：存储总览顶部 `FlowRow` 居中展示 4 项不折行配额（含 `在线 MP4`，无 `页 / 面` 断行）；自定义弹窗标题「自定义 MP4 缓存上限」单行无孤字；4 MiB 零碎片策略（前 47s 未达门槛/满块产生 0 个 `.blk`，达标后落盘 4 个精确 `4,194,304` B `.blk`，共 `16,777,216` B，无碎块与 `.tmp` 残留）；4 线程离线下载在 `5.3s` 直接复用 `[9037548, 25814763]` 预填 `.part.1`（`completed=true`，零重复拉取）；`72.7s` 完成后（`75,624,970` B 整片落盘，播放器仍挂载且中途又补写了 2 个 `.blk`）在线缓存条目目录被立即彻底清除（仅剩 32 B 空索引 JSON）；`cache/exo-media` 全程维持 **`295` 文件 / `426,997,120` B**（100% 未受影响）。
      - 检出 2 项问题：① `页面数据` 与 `网页与临时文件` 副标题因拼接 ` · <0.1%` 仍触发省略号截断，且空索引 JSON（32 B）显示 `0 个字节块 · <0.1% / 32 B`、`页面缓存上限` 说明末尾落单「数」字；② 离线本地播放触发 `ClassCastException: FileURLConnection cannot be cast to HttpURLConnection`（误经 `Mp4RangeCacheDataSource`）。
    - **修复提交 4**：`698484d` — `fix(player): 切换本地与在线数据源时重建播放器避免误用 HTTP 数据源`
      - [PlayerViewModel.kt](../../../app/src/main/java/com/av123/video/ui/components/player/PlayerViewModel.kt) 新增纯函数 `shouldReusePlayerInPlace()`，仅当本地 `file://`、HLS 缓存与 MP4 Range 缓存管线完全一致时才允许原地 `setMediaItem` 复用既有 `ExoPlayer`，跨类型切换时自动重建并保留当前位置与播停意图；[PlayerViewModelDetachTest.kt](../../../app/src/test/java/com/av123/video/ui/components/player/PlayerViewModelDetachTest.kt) 补充 3 项单测。
    - **修复提交 5**：`15a5ab6` — `fix(storage): 精简存储空间副标题避免截断并将空 MP4 索引按 0 B 展示`
      - [strings.xml](../../../app/src/main/res/values/strings.xml) 精简 `storage_page_sub`（`列 %1$d · 详 %2$d`）、`storage_other_sub`（`网页与临时`）、`storage_limit_page_desc`（`页面 JSON 最多保留条数`）；[CacheManager.kt](../../../app/src/main/java/com/av123/video/data/repository/CacheManager.kt) 在 `mp4RangeSpanCount == 0` 时归零 `mp4RangeBytes`。
    - **修复提交 6**：`341fe4f` — `fix(playback): 兼容单斜杠 file:/ 并规范化离线 MP4 播放 URI 为 file:///`
      - 复测冷启动直开离线播放时定位到根因：Java `File.toURI().toString()` 输出单斜杠 `file:/data/...`，而 `isLocalFilePlaybackUrl()` 原先仅匹配双斜杠 `file://` 导致所有离线 MP4（含冷启动）均误判为远端地址。同步修改 [MediaCacheKeyAndEviction.kt](../../../app/src/main/java/com/av123/video/data/playback/MediaCacheKeyAndEviction.kt) 兼容 `file:/` 与 `file:///`，并将 [Mp4DownloadManager.kt](../../../app/src/main/java/com/av123/video/data/playback/Mp4DownloadManager.kt) `getCompletedPlaybackSource()` 输出规范化为标准 `file:///`；[Mp4DownloadTest.kt](../../../app/src/test/java/com/av123/video/data/playback/Mp4DownloadTest.kt) 补充 2 项回归单测。
    - **最终门禁**：`:app:testDebugUnitTest`（**956/956**，144 suites，0 失败，0 跳过）、`:app:compileDebugAndroidTestKotlin`、`:app:lintDebug`、`:app:assembleDebug`、`:app:compileReleaseKotlin`（串行）全部通过；`git grep` 弹窗原生调用仅 `AppLockGate.kt:830`。
    - **最终真机验收全部通过（`b67bb66c` / `com.av123.video.glass.debug`）**：
      - 存储空间页浅/深色（`10-storage-fixed-light.png` / `11-storage-budget-fixed-light.png` / `12-storage-fixed-dark.png`）：空索引显示 `0 个字节块 · 0% / 0 B`，`列 32 · 详 68 · <0.1%` 与 `网页与临时 · <0.1%` 完整无截断，`页面 JSON 最多保留条数` 单行无孤字；
      - 冷启动离线 MP4 播放与 Seek（`14-cold-offline-playback-pass.png` / `14b-cold-seek-pass.png`）：`1080p` 实帧起播 `02:30 → 02:32 / 41:04`，拖动秒跳 `16:29 / 41:04`（`0.00 KB/s`）；
      - 在线切离线播放（`15-online-to-offline-pass.png`）：在线观看约 4s 后切换离线 `1080p` 流畅续播 `16:40 → 16:42 / 41:04`；
      - 稳定性与三池隔离：日志零 `ClassCastException` / `FileURLConnection` / `LoadTask` / ANR，`logcat -b crash` 为空；`cache/exo-media`（`295` 文件 / `426,997,120` B）与 `files/offline-mp4`（`15` 文件 / `2,616,544,369` B）与基线 100% 一致；在线测试样本在 `mp4-range-cache` 中再次写出 `11` 个精确 `4,194,304` B `.blk`（零碎片、零 `.tmp`）；测试临时下载已清理，系统已恢复浅色模式。
