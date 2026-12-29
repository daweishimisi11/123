# Guru 站点接入完整分批实施蓝图

> 规划日期：2026-12-27
> 基线分支：`main`（当前最新提交 `7172292`，含 v2.4.0 液态玻璃 UI 与性能优化；不再参考其他历史实验分支）
> 关联调研：[`docs/designs/guru/guru-analysis.md`](../../designs/guru/guru-analysis.md)、[`guru-recheck-2026-12-25.md`](../../designs/guru/guru-recheck-2026-12-25.md)、[`guru-media3-device-check-2026-12-25.md`](../../designs/guru/guru-media3-device-check-2026-12-25.md)、[`guru-review-and-adaptation-plan.md`](../../designs/guru/guru-review-and-adaptation-plan.md)
> 脱敏样本：[`docs/designs/guru/guru-fixtures/`](../../designs/guru/guru-fixtures/README.md)
> 协作文件：[`PROMPTS.md`](./PROMPTS.md)（极简复制提示词）、[`PROGRESS.md`](./PROGRESS.md)（跨对话交接状态板）

---

## 一、已拍板决策总表（全局硬约束）

以下全部决策已在规划阶段对齐，各 Batch 执行时直接遵守，**无需重复询问用户**：

| # | 主题 | 已确认决策 |
| --- | --- | --- |
| 1 | **工作分支与基线** | 以执行时最新的 `main`（含液态玻璃 UI）为准；暂不强制另开长生命周期分支（执行 Batch 1 时由用户决定直接在 `main` 或临时分支推进） |
| 2 | **空间架构与 DB 命名（方案 A）** | 前端首页 / 频道 / 搜索统一 **`[123 | LTX | Guru]`** 三格胶囊与横滑联动（不加额外空间切换按钮）；后端按 `siteId → workspaceId` 分库隔离：`default` 空间（`123` + `LTX`）**保留 `videohub.db` 零表结构改动**（`VideoHubDatabase` 当前 `version = 16`）；`guru` 空间使用独立库 **`space_guru.db`** |
| 3 | **边界层一次性重构（Batch 1 高优先级）** | 引入 `SiteCapabilities`（站点能力声明）与 `WorkspaceRegistry` / `WorkspaceContainer`，**一次性收口**全仓散落的 `!= LTXJAV_SITE_ID` / `== LTXJAV_SITE_ID` / `else` 二元判断（当前约 27 个文件），确保 `default` 空间零回归、新站点绝不误入 `123 ↔ LTX` 跨站逻辑 |
| 4 | **站点语言** | **固定跟随原站英文**，不走 `/zh/`；后续如需译文由应用层自行实现 |
| 5 | **封面比例与头像比例** | **实测 2026-12-27**：10/10 封面均为 **`744×420`（`1.7714`，标准 `16:9`）**；5/5 创作者头像为 **`333×393`（`0.8473`）** 且 `.png` / `.jpg` 并存。由 `SiteCapabilities.coverAspectRatio` 驱动：`123/LTX` 保持 `CoverUrlPolicy.STANDARD_COVER_ASPECT_RATIO`（`3f/2f`），`Guru` 使用 **`16f / 9f`**（网格卡、单列卡、骨架屏、详情封面与相关推荐全部跟随站点比例，避免裁切） |
| 6 | **清晰度映射（伪 4K 实锤）** | **实测 2026-12-26（5/5）**：首页与榜单带 `.k4` 角标且 `label="2160p"` 的视频实测宽高全为 **`1920×1080`（`avc1`，约 3.46–3.49 Mbps）**，`720p` 为 `1280×720`（约 1.91–1.93 Mbps）；`moov` 在文件头且体积达 `1.2–2.3 MiB`。**UI 层直接将 Guru 的 `2160p` 映射显示为 `1080p`**，不在起播前额外拉头验证；卡片右上角不展示误导性 `4K`，改为标注准确的 `1080p` 角标（如后续某片同时出现 `2160p` 与 `1080p` 再做针对性处理） |
| 7 | **站内噪音与失效路由屏蔽** | 全部剔除：① 热门搜索标签云 `.seo__tags`；② 顶部横条 `.after-header__nav`（前两项推广外链及重复快捷条）；③ 原生广告卡 `.item.ourdreamai-native`；④ 第三方广告域（`a.labadena.com`、`svc.velvetloom.net`、`static.adplsr.com`、`cdn.tapioni.com`、`en.elowriderst.com`、`s.smartfloralab.com`、`track.lovescape.link`）；⑤ SEO 假简介 `.page_desc` / `meta[name=description]`（详情简介留空）；⑥ Cookie 横幅 `.cookiesBanner`；⑦ 假 `4K` 角标 `.k4`；⑧ 语义失效的 `/latest-updates/` 时间筛选（5 个窗口 25/25 相同）；⑨ 坏排序路由 `/models/top-rated/`、`/sites/top-rated/`、`/sites/most-popular/`；⑩ 未启用的 `/login/`、`/upgrade/`；⑪ `/embed/{id}/` 不作为可靠播放兜底 |
| 8 | **独立 TPDB 与创作者性别重排** | 复用 `TpdbClient` HTTP 底层，**共用同一个 Bearer Token**，但查询策略分 `JAV`（现有）与 `WESTERN`（直接 `/performers?q={name}`，无需多轮日文/罗马音变体），且资料、头像与手动映射 **完全落在各自空间 DB 内互不串扰**。Guru 默认开启「新打开视频的未缓存创作者自动精确查 TPDB + 负缓存（14–30 天冷却）」（需已配置 Token；并发 **`3`**；读 `X-RateLimit-Remaining <= 2` 降为串行，遇 `429` 按 `Retry-After` 或 `5s→10s→20s` 退避；保留手动搜索重选候选与手动换头像）。**首版不做 29 页男演员爬虫黑名单**（仅作可选后续兜底）。 |
| 9 | **头像动画与重排交互（复用现有 + 最小新增）** | **直接复用** `ActressAvatar`（固定 `Person` 占位）+ `PlayerProgressSlider`（无可用 URL 自然显示白圆点）+ 全局 Coil `crossfade(100)`，**不加**外层 250ms `Crossfade`、**不加**微光/shimmer、**不改**日本站现有逻辑。Guru 侧仅新增：① 攒齐一批 TPDB 返回（或 ~1.2s 兜底窗口）**一次性提交重排**（非男性在前、男性在后）；② 查完前进度条 `actressAvatarUrls` **仅传已确认非男性**的 URL（无则留空显示默认白圆点，不闪男性头像）；③ 用户正交互创作者栏时先只补头像不调换顺序（防误触）；④ **创作者芯片行改为竖向 `Column`（1–8 位一人一行 + `animateContentSize()`）**（*Batch 3–4 间按真机反馈从横向 `LazyRow` 调整：短名称在横排易挤在一起或滑出屏外，>8 位合集片自动回退 `FlowRow`*）。 |
| 10 | **MP4 播放、缓存与离线下载边界** | **不做 MP4 按时间段下载**；首期仅支持在线播放（Media3 `ProgressiveMediaSource` + 原样跟随 302），**预留 UI 离线按钮与底层 `OfflineCapability` 接口**（Guru 暂时置灰/提示暂不支持）；独立 MP4 整片下载器（单文件 Range 续传）与在线 Range 缓存放到 Batch 6。`PlaybackCache` 对 Guru 跳过持久化 302 CDN 直链（TTL 1h 且绑 IP），每次点播现拉详情取最新 `kt_acctoken` / `v-acctoken`。遇普通 `403` 自动重拉一次详情刷新 token/cookie；响应体为 `'Wrong IP'` 时直接熔断并提示切换清晰度或网络。 |
| 11 | **多空间统计与备份** | Batch 1–4 切到 `Guru` 时「关注 / 历史 / 收藏 / 我的 / 统计 / 备份」自动读写 `space_guru.db`；Batch 5 新增**跨空间统计总览**与**一次导出双空间合并备份（`BackupBundle`）**（兼容导入旧版单库 JSON）以及**三站统一等宽小图标**。 |
| 12 | **工程规范与大文件拆分** | 严格遵守 `AGENTS.md`：提交信息与公开文档用简体中文并保持中性表述；所有弹窗/下拉/底部抽屉统一使用 `AppModalOverlays.kt` 封装（无裸调用残留）；若触及体量较大且职责混杂的文件，先判后拆、拆分与改行为分两笔提交，并同步更新 `docs/audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md`；每批结束后跑对应 Gradle 门禁。 |

---

## 二、已核实的代码侧硬事实（供执行者直查）

1. **全仓二元站点判断清单（27 个文件，Batch 1 逐一收口）**
   - 跨站层（7）：`CrossSiteActressResolver.kt`、`CrossSiteVersionResolver.kt`、`CrossSiteCoverResolver.kt`、`ActressPageLoader.kt`、`PeerActressChipBackfill.kt`、`PeerDetailFetchCoordinator.kt`、`PeerVideoHintWriter.kt`
   - 播放与缓存层（5）：`CoverCacheManager.kt`、`CoverUrlPolicy.kt`、`MediaCache.kt`、`MediaCacheIndex.kt`、`OfflineDownloadManager.kt`
   - 仓储层（9）：`ActressOverrideRepository.kt`、`CategoryRepository.kt`、`DetailCrossSiteEnricher.kt`、`DetailRepository.kt`、`FeedRepository.kt`、`FollowedActressMergeService.kt`、`FollowedActressRepository.kt`、`ManualCoverRepository.kt`、`PlaybackCache.kt`
   - 源与规范化（2）：`SiteRegistry.kt`、`VideoCodeNormalizer.kt`
   - UI 层（4）：`ChannelScreen.kt`、`ChannelVideoComponents.kt`、`ChannelViewModel.kt`、`SearchScreen.kt`
2. **关键现有文件定位**
   - `VideoHubDatabase.kt`：`version = 16`，`DATABASE_NAME = "videohub.db"`（Batch 1 不改 schema）
   - `HttpClient.kt`：`HttpResponse.setCookies` 已现成可用，直接提取 `kt_acctoken`
   - `SiteRegistry.kt`：`routeHeadersForUrl()` 同时注入 `Referer` 与 `Origin`，已跨网络验证与 Guru 完全兼容
   - `PlaybackValidator.kt`：当前仅认 `#EXTM3U` 且超时 `6s/6s/8s`；真机裸域 `fpvcdn.com → ip*.ahcdn.com` 实测 `open` 耗时达 **`12.6s`**，必须按能力对象声明流协议并放宽 MP4 校验超时至 **`20–30s`**
   - `HostAllowlist.kt`：`mediaHosts` 须包含 `img.guru.porn`、`cast.guru.porn`、`*.fpvcdn.com`、裸域 `fpvcdn.com` 与 `*.ahcdn.com`
   - `MediaCache.kt`：`EPHEMERAL_AUTH_QUERY_PARAMS`（L2181）改为支持站点追加 `ephemeralQueryParams`（为 Batch 6 预留 `v-acctoken`）
   - `CoverUrlPolicy.kt`：`STANDARD_COVER_ASPECT_RATIO = 3f / 2f`（L18）；涉及 `VideoCards.kt`（L179/L331/L485）、`StateViews.kt`（L72/L83/L95/L104）、`DetailComponents.kt`（L189）
   - `DetailComponents.kt`：创作者芯片容器位于 L425（当前为 `FlowRow`），Batch 3 需调整为支持 `Modifier.animateItem()` 的横向 `LazyRow`
   - `SiteSwitcherPill.kt`：已支持任意数量站点；`SearchScreen.kt` 需补接横向翻页容器以实现三格无缝横滑
   - `TpdbClient.kt`：已将 `429/503` 映射为 `TpdbApiException.RateLimited`，Batch 3 补充读取 `X-RateLimit-Remaining` / `Retry-After`

---

## 三、分批实施路线与「是否需连真机」总览

| Batch | 主题 | 核心交付 | 是否需要连真机 ADB | 可否无人值守 |
| --- | --- | --- | --- | --- |
| **Batch 1** | 边界重构与多空间分库骨架 | `SiteCapabilities`、`WorkspaceRegistry`/`WorkspaceContainer`、`space_guru.db`、收口 27 文件二元硬编码、`default` 零回归、站点封面比例 `coverAspectRatio` 接口、前端三格 `[123 \| LTX \| Guru]` 路由骨架（Guru 占位/禁用或空态可切） | **否**（纯架构与单测/编译；若顺手抽检三格顶栏可选） | **✅ 可无人值守** |
| **Batch 2** | Guru 只读数据源与全量解析单测 | 独立 `GuruVideoDataSource` + 解析器（首页双区块、列表/分类/创作者/厂牌/网络/标签、搜索绕陷阱、详情/JSON-LD、直解 `kt_acctoken`、全量噪音过滤、`2160p→1080p`、基于 26 份 fixture 的 JVM 单测） | **否**（全靠本地 fixture 单测 + 可选只读 HTTP 冒烟） | **✅ 可无人值守** |
| **Batch 3** | MP4 在线播放、校验、独立 TPDB 自动补全与 UI 接入 | `HostAllowlist`、`PlaybackValidator` 按流协议分流与超时放宽、`403` 重刷 + `'Wrong IP'` 熔断、`PlaybackCache` 跳过 302 直链、`16:9` 封面渲染、创作者 `LazyRow` + `animateItem()`、TPDB `WESTERN` 自动精确补全（并发 3 + 负缓存 + 429 退避 + 批量重排 + 默认白圆点防闪）、离线按钮置灰预留、搜索页补横滑 | **必须**（真机起播、拖动 Seek、切档 `1080p/720p/480p`、弱网/403、窄屏三格顶栏、`16:9` 视觉、TPDB 回填与重排动画、应用锁/画中画、`logcat -b crash`） | **❌ 需连真机验证**（代码部分可无人值守完成后再插手机验收） |
| **Batch 4** | 全量浏览与检索功能补齐 | 完整接通 `/tags/`、创作者索引（性别/国家/字母/排序筛选）、厂牌与网络双命名空间索引、`/search_suggestion.php` 自动补全联想、`/get_related_videos.php` 翻页去重、创作者详情页完整 TPDB 资料与手动重选候选/手动头像 | **建议连真机**（主要做筛选栏排版、长列表滑动与联想弹窗液态玻璃验收） | 编码可无人值守，结尾插手机验收 |
| **Batch 5** | 跨空间统计总览、双空间合并备份与三站等宽图标 | 统计页新增「全应用总览」Tab（聚合 `videohub.db` + `space_guru.db` 的 `watch_daily`）；`BackupBundle` 一次导出双空间备份并兼容导入旧版单库 JSON；设计/接入 `SiteSwitcherPill` 三站统一等宽图标 | **必须**（真机核对双空间数据隔离、导出导入恢复、统计聚合、浅/深色三站图标比例与顶栏宽容度） | 编码可无人值守，结尾插手机验收 |
| **Batch 6** | MP4 独立 Range 缓存与整片离线下载器（可选后置） | 独立的 `Mp4DownloadManager`（整片下载、暂停/断点续传、空间管理，**不做时间段下载**）与按字节块在线 Range 缓存（剔除 `v-acctoken` 缓存键），接入 Batch 3 预留的离线按钮 | **必须**（真机测大文件下载、断网续传、后台切回、磁盘占用与清理） | 编码可无人值守，结尾插手机验收 |
| **Batch 7** | MP4 多线程分片下载与可选并发配置（可选增强） | **开工前务必先提示用户实测** `fpvcdn.com`/`ahcdn.com` 1/2/4 线程吞吐与限速；确认提速后再实现下载前多线程开关、线程数选择（记住选择）与按区间并发续传 | **必须**（开工前测速 + 收尾续传/校验验收） | **否**（开工前需先提示用户测速确认） |
| **Batch 8** | 独立在线 MP4 字节块 Range 缓存池（一劳永逸） | 为 Guru 等渐进式 MP4 建独立磁盘块缓存池（与 `123`/`LTX` `exo-media` 彻底隔离、独立容量上限与 LRU 淘汰、复用已接通的 `ephemeralQueryParams`），解决无长度上限 `Range: bytes=0-` 内存暂存问题并接入存储空间页 | **必须**（真机测起播/拖动命中、容量淘汰、切回 `123`/`LTX` 缓存零挤压） | 编码可无人值守，结尾插手机验收 |

---

## 四、各 Batch 详细范围与验收标准

### Batch 1 — 边界重构与多空间分库骨架（**无需真机**）
- **目标**：一次性还清多站点扩展债，做到 `default` 空间行为 100% 不变。
- **核心任务**：
  1. 新增 `SiteCapabilities` 数据类并挂载到 `JsoupSiteConfig` / `SiteRegistry`：`workspaceId`、`streamProtocol`（`HLS` / `PROGRESSIVE_MP4`）、`coverAspectRatio`（默认 `3f/2f`，Guru 为 `16f/9f`）、`supportsCrossSite`、`supportsOfflineDownload`、`tpdbProfile`（`JAV` / `WESTERN`）、`validationTimeoutMs`、`ephemeralQueryParams`、`cachePlaybackSource`、`displayQualityMap`。
  2. 新增 `WorkspaceRegistry` 与最小 `WorkspaceContainer`：
     - `default` → `videohub.db`（表结构零改动，复用现有跨站与仓储）；
     - `guru` → `space_guru.db`（独立 Room 实例、独立头像目录 `avatars/space_guru/`，不挂载 `CrossSite*`）。
  3. 收口上述 27 个文件中的二元站点判断为显式能力检查（如 `capabilities.supportsCrossSite` / `siteId in DEFAULT_CLUSTER_SITE_IDS`），消除所有把未知站点误判为 `123` 的 `else` / `!= LTXJAV_SITE_ID`。
  4. `VideoCards.kt` / `StateViews.kt` / `DetailComponents.kt` 支持读取视频所属站点 `coverAspectRatio`（默认回退 `STANDARD_COVER_ASPECT_RATIO`）。
  5. `SiteConfig` / `SiteRegistry` 预留 Guru 站点配置项（含 `mediaHosts`：`img.guru.porn`、`cast.guru.porn`、`*.fpvcdn.com`、`fpvcdn.com`、`*.ahcdn.com`），确保三站切换开关可按配置控制（Batch 1 末尾暂可保持 Guru 数据源为空桩或受开关控制，待 Batch 2/3 正式启用）。
  6. 补充 JVM 单测：`SiteCapabilities`、`WorkspaceRegistry` 路由、二元判断白名单守卫（断言 `guru` 不会进入 `123 ↔ LTX` 跨站逻辑）。
- **门禁**：`:app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin :app:lintDebug` 全通过；`git grep` 弹窗裸调用无新增。

### Batch 2 — Guru 只读数据源与全量解析单测（**无需真机**）
- **目标**：不碰 UI 与播放器，纯 JVM 下把 Guru 所有解析逻辑与已知陷阱一次做全测透。
- **核心任务**：
  1. 仿照 `LtxJavVideoDataSource` 新增 `GuruVideoDataSource` + 解析器（列表/索引/搜索/详情/直解/联想/相关推荐分页），固定原站英文。
  2. 严格落实全部硬约束与陷阱兜底：
     - 分页当前页只读 `a.current`（忽略容器 `current`）；
     - 搜索分页自拼 `/search/{kw}/{page}/`（绝不跟第 1 页坏 `a.next`）；
     - 封面按 `src(非 data:) → data-src → data-original` 回退；创作者头像直接读 DOM（`.png`/`.jpg` 并存，禁止模板拼接）；
     - 卡片限定在视频列表容器内，过滤 `.ourdreamai-native` 广告卡及第三方广告域；
     - 严格区分 404（先判 HTTP 状态码，再判 `thumb-404` / `404_page`）；
     - 保留 `/networks/` 与 `/sites/` 双命名空间原始路径；禁用坏排序路由与失效时间筛选；
     - 详情简介留空（不读 SEO 假文案）；忽略 JSON-LD 坏 `duration`（`PTHMS`），优先读 `uploadDate`；观看数兼容 `K/M/B`；
     - `<source>` 清晰度标签 `2160p → 1080p` 映射，卡片丢弃 `.k4` 角标；默认选 `720p`；不用 `/embed/` 作兜底；
     - `resolveDirectPlayback()` 从 `HttpResponse.setCookies` 提取 `kt_acctoken` 并透传同源 `Referer`；绝不拆解/重写 302 `Location`。
  3. 完整实现（可供 Batch 4 直接挂 UI 的）解析接口：`/tags/`、`/models/`（含 `gender_id`/`country_id`/`section`/有效排序）、`/sites/`、`/networks/`、`/search_suggestion.php`、`/get_related_videos.php`（去重 + 过滤广告）。
  4. 基于 `docs/designs/guru/guru-fixtures/` 全部 26 份样本编写覆盖所有陷阱的 JVM 单测。
- **门禁**：`:app:testDebugUnitTest :app:compileReleaseKotlin :app:lintDebug` 全通过。

### Batch 3 — MP4 在线播放、校验、独立 TPDB 自动补全与 UI 接入（**需真机 ADB**）
- **目标**：正式在 App 中启用 `[123 | LTX | Guru]` 完整可用闭环。
- **核心任务**：
  1. `PlaybackValidator` 按 `SiteCapabilities.streamProtocol` 分流：HLS 仍查 `#EXTM3U`；MP4 通过 Range + `Content-Type: video/mp4` / `Content-Range` / `ftyp` 校验，超时读取 `validationTimeoutMs`（Guru 配 `25_000L`）。
  2. `HostAllowlist` / 播放器确认原样跟随 302（`setAllowCrossProtocolRedirects(true)`）；Guru 遇普通 `403` 自动重拉一次详情刷新 `kt_acctoken`/`v-acctoken`；响应体含 `'Wrong IP'` 直接熔断提示切换清晰度/网络。
  3. `PlaybackCache` 按 `cachePlaybackSource = false` 跳过持久化 Guru 的 302 CDN 直链；离线下载按钮按 `supportsOfflineDownload = false` 预留置灰并提示暂不支持。
  4. `SearchScreen` 补接横向翻页容器，实现首页 / 频道 / 搜索三页统一三格切换与 `activeWorkspaceId` 自动切换（切换时「关注 / 历史 / 收藏 / 我的 / 统计 / 备份」自动读写对应空间库）。
  5. 确认 Guru 全站卡片/骨架屏/详情封面/相关推荐按 **`16:9`** 渲染（不裁切），`123/LTX` 仍为 `3:2`。
  6. 接入独立 `WESTERN` 模式 TPDB 自动补全（共用 Token；开关默认开启；并发 `3`；读取 `X-RateLimit-Remaining <= 2` 降为串行；`429` 按 `Retry-After` 或 `5s→10s→20s` 退避；本地永久缓存 + `14–30` 天负缓存；仅精确名匹配写入 `space_guru.db`）。
  7. 复用 `ActressAvatar` + `PlayerProgressSlider` + 全局 `crossfade(100)`（不改日本站、不加 250ms 动画/shimmer）；Guru 侧实现：攒批（~1.2s 兜底）一次提交非男性优先重排、未判定前 `actressAvatarUrls` 仅传已确认非男性（无则白圆点）、交互期防误触延后重排；并将 `DetailComponents.kt:425` 创作者芯片容器改造为横向 `LazyRow` + 稳定 `key` + **`Modifier.animateItem()`**。
  8. 独立验证子 agent 执行真机 ADB 全链路验收（起播、Seek、切档 `1080p/720p/480p`、16:9 封面、三格顶栏窄屏、TPDB 回填与重排动画、应用锁/画中画、切回 `123/LTX` 零回归、`logcat -b crash`）。

### Batch 4 — 全量浏览与检索功能补齐（**编码可无人值守，结尾连真机**）
- **核心任务**：挂接 Batch 2 已测好的全部拓展接口——`/tags/` 标签浏览、创作者索引（性别/国家/字母/排序筛选，禁用坏排序）、厂牌与网络双命名空间索引、搜索联想 `/search_suggestion.php`、相关推荐 `/get_related_videos.php` 无限加载去重、创作者详情页 TPDB 资料展示 + 手动重选候选 + 手动裁剪头像。
- **验收**：JVM 单测 + 真机 ADB 检查筛选栏液态玻璃布局、联想弹窗层级（须用 `AppModalOverlays.kt`）、分页去重与创作者头像更新。

### Batch 5 — 跨空间统计总览、双空间合并备份与三站等宽图标（**需真机 ADB**）
- **核心任务**：
  1. 观看统计页新增「全部空间总览」视图（并行聚合 `videohub.db` 与 `space_guru.db` 的 `watch_daily`），同时保留单空间明细；
  2. `BackupRepository` 外层包 `BackupBundle { bundleVersion, exportedAt, spaces, appSettings, secrets }`，支持一次导出双空间合并备份，并向后兼容导入旧版单库 JSON（独立导入到 `default`）；
  3. 为 `SiteSwitcherPill` 绘制三枚视觉宽度一致的简洁矢量图标（替代文字长短不一的短标），并在浅/深色液态玻璃三档下核验。
- **验收**：备份导出/导入往返单测 + 真机核验双空间数据隔离、恢复完整性、统计数字与顶栏图标观感。

### Batch 6 — MP4 独立 Range 缓存与整片离线下载器（可选后置，**需真机 ADB**）
- **核心任务**：
  1. 在 `MediaCache.kt` 接入站点级 `ephemeralQueryParams`（加入 `v-acctoken`），评估独立的 MP4 在线字节块 Range 缓存（注意磁盘预算控制）；
  2. 独立实现 `Mp4DownloadManager`（单文件整片下载、暂停/断点续传、进度与空间清理，**不做按时间段下载**），打开 `Guru` 的 `supportsOfflineDownload = true` 接通 Batch 3 预留的按钮与个人页离线计数。
- **验收**：大文件下载/暂停/杀进程续传/播离线/清理空间真机实测。

### Batch 7 — MP4 多线程分片下载（可选增强，**需真机 ADB**）
- **背景**：Batch 6 真机实测中，单个 137.9 MB 的 480p MP4（`fpvcdn.com`/`ahcdn.com`）单线程整片下载耗时较长（受跨境 RTT / 单连接带宽时延积或 CDN 单连接限速影响）。
- **前置硬门槛（必做）**：
  - **开工前务必先提示用户配合测试**：在编写任何多线程下载代码前，必须先提醒用户在当前网络/真机环境下，用同一视频直链对比 `1 / 2 / 4` 线程并发 Range 的实际吞吐与稳定性，确认 CDN（`fpvcdn.com`、`*.ahcdn.com`）是否对多连接并发限速、返回 `429`/`403` 或触发 `'Wrong IP'`。**经用户确认实测提速且可控后，再继续编码**；若按 IP 总限速无明显收益，则保留单线程默认并记录结论。
- **核心任务**：
  1. **下载参数持久化**：在 `SettingsStore` 新增多线程下载开关（默认按实测结果定）与线程数选项（如 `1 / 2 / 4 / 8`），点击下载时弹窗允许用户选择是否开启多线程及线程数并**自动记住上次选择**（同步评估纳入全局设置备份）。
  2. **分片并发引擎**：在 `Mp4DownloadManager` 中按 `Content-Length` 与 `Accept-Ranges: bytes` 将文件切分为固定或动态区间，写入预分配文件（`RandomAccessFile` / `FileChannel`）或独立分片 `.part.{index}` 后按序合并；索引 `mp4-downloads-index.json` 持久化每个分片的 `[start, end, downloaded]`，支持：
     - 暂停与强杀进程后按分片精确断点续传；
     - 服务端不支持 Range 或返回 `200` 时自动降级回单线程；
     - 任一分片遇普通 `403` 统一协调刷新一次 `kt_acctoken`/`v-acctoken` 与 302 地址（避免多线程同时风暴重拉详情），遇 `'Wrong IP'` 直接熔断全任务；
     - 取消或删除时彻底清理所有分片临时文件。
- **验收**：对比单线程 vs 多线程实测速度、暂停/强杀续传校验最终文件字节与 SHA-256 与单线程一致、弱网断流自动重试、深浅色弹窗布局与记忆上次选择。

### Batch 8 — 独立在线 MP4 字节块 Range 缓存池（**需真机 ADB**）
- **背景**：Batch 6 已评估结论——`123`/`LTX` 的 `exo-media` 自动缓存池面向小块 HLS 分片与 `#EXTM3U` 索引，若直接接入 `Guru` 渐进式 MP4 会同时触发三类问题：① `Range: bytes=0-`（`C.LENGTH_UNSET`）无长度上限，顶爆 `DynamicAutoOrStagingDataSource` 内存暂存；② 单片数百 MB–1.5 GB 迅速挤掉 `123`/`LTX` 缓存；③ `exo-media-index.json` 无法表达单文件稀疏字节区间。
- **核心任务**：
  1. **独立磁盘池与配额**：新建独立的在线 MP4 Range 缓存目录（如 `cacheDir/mp4-range-cache/`），配置独立大小上限（如默认 1 GB 或用户可调）与 LRU 块级/影片级淘汰策略，与 `exo-media`（HLS）及 `offline-mp4`（手动整片离线）三池彻底隔离。
  2. **稀疏字节块索引与缓存键**：复用 Batch 6 已接通的 `SiteRegistry.ephemeralQueryParamsFor`（剥离 `v-acctoken` 等时效参数）生成稳定文件键；按固定块大小（如 1–2 MiB）管理已缓存字节区间并记录最近访问时间，避免因 `Range: bytes=0-` 无上限流式请求造成内存暴涨或整段丢弃。
  3. **自定义 Media3 DataSource / 写入门槛**：实现流式按块写盘（绕开整段内存暂存），兼容试看/观看时长门槛、只内存不写闪存设置开关、`403` 重刷与 `'Wrong IP'` 熔断；`MediaCache` 对 `PROGRESSIVE_MP4` 自动路由到该独立池（不再简单固定 `useMediaCache = false`）。
  4. **存储空间页整合**：在「存储空间」中单独展示或分项列示 MP4 在线缓存占用、上限设置与一键清理（不影响手动整片 `offline-mp4` 与 `123`/`LTX` 的 `exo-media`）。
- **验收**：JVM 单测覆盖块边界切分/合并/跨块命中/LRU 淘汰/时效参数剥离；真机验证起播、拖动 Seek 二次命中零流量、超出上限自动淘汰、切回 `123`/`LTX` 自动缓存零挤压及 `logcat -b crash` 无崩溃。

---

## 五、协作与验收原则

1. **跨 Batch 用多个独立对话串行**：每批开新对话，只粘贴 [`PROMPTS.md`](./PROMPTS.md) 里对应的短提示词；收尾必须更新 [`PROGRESS.md`](./PROGRESS.md)。
2. **单 Batch 内「修改」与「真机 ADB 验证」分离**：需要真机的批次，主对话完成编码/单测/编译/提交后，再拉起**全新上下文的验证子 agent**（只拿验收清单与包名）执行装包、截图、`uiautomator` 与 `logcat` 检查，发现问题打回主对话修完再复测。
3. **禁止并发争抢共享资源**：同一时间不要让多个 agent 并发跑 Gradle 或操作同一台 USB 真机。
4. **提交与文档规范**：每批提交信息简体中文中性表达；涉及大文件拆分须单独一笔机械拆分 commit；弹窗无裸调用。
