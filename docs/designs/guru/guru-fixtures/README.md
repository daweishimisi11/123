# `guru.porn` 脱敏样本说明

本目录保存 `https://www.guru.porn` 的**核心 DOM / JSON / XML 片段**，供 `SiteRegistry` / `JsoupSiteConfig`
选择器对接与回归测试使用。除 JSON / XML 与 404 样本外，所有 HTML 均为**片段**（非整页），已剔除 `<style>`、`<script>`、
广告位与统计代码，并做过脱敏处理。

对应调研报告：[`../guru-analysis.md`](../guru-analysis.md)（v2 全面复核版，2026-12-17）

## 文件清单

### 页面与列表

| 文件 | 线上路由 | 用途 |
| --- | --- | --- |
| `home.html` | `GET /` | 侧边导航、`#list_videos_videos_watched_right_now`（标题 “Full Porn”，15 卡，封面 `data-src`）、`#list_videos_most_recent_videos`（“Most Recent Full Porn”，25 卡 + 分页器）、SEO 文案与标签云 |
| `category-list.html` | `GET /categories/` | A–Z 字母分组分类索引（354 个 `a.item`）；**伪分页**：`/categories/2/`…`/15/` 与第 1 页逐条相同 |
| `category-detail.html` | `GET /categories/anal/` | 分类列表页：排序下拉 + 卡片网格 + 分页器 |
| `models-list.html` | `GET /models/` | 演员索引：含头像卡（`data-original`）与无头像卡（`.no-thumb`）两种形态；筛选/排序控件见 `models-index-filters.html` |
| `models-index-filters.html` | `GET /models/` | 演员索引筛选控件：`?country_id=`（248 国）、`?section=A..Z`、`?gender_id=0\|1`、排序 `/models/title/`、`/models/total-videos/`；⚠️ `/models/top-rated/` 是坏路由（返回全站视频榜） |
| `model-detail.html` | `GET /models/holly-parker/` | 演员页 `.card` 头部（头像 / 国旗 / 统计）+ 作品网格 |
| `model-category-detail.html` | `GET /models/<model>/<category>/` | 演员×分类路由（默认 Latest / `top-rated/` / `most-popular/`）；Reset Filters 指回 `/models/<model>/` |
| `sites-list.html` | `GET /sites/` | 站点（厂牌）索引，`.duration` 内是作品数；排序见 `sites-index-sort.html` |
| `sites-index-sort.html` | `GET /sites/` | 站点索引排序下拉：`/sites/title-az/`、`/title-za/`、`/total-videos/` 可用；⚠️ `/sites/top-rated/`、`/sites/most-popular/` 是坏路由（返回全站视频榜） |
| `channel-detail.html` | `GET /sites/daughter-swap/` | 站点/厂牌页 `.card` 头部 + 作品网格；`sites` 与 `networks` 是独立命名空间 |
| `network-detail.html` | `GET /networks/brazzers-com/` | 品牌/网络页；模板与 `/sites/{slug}/` **完全相同**，但属于另一套命名空间；头部统计只有 views |
| `search.html` | `GET /search/?q=<keyword>` | 搜索结果页第 1 页；**自带分页链接指向坏的 `/search/2/?q=...`** |
| `search-page2.html` | `GET /search/<keyword>/2/` | 搜索第 2 页起：可用的美化分页 `/search/<keyword>/3/`；`h1` 追加 “, Page 2” |
| `tags-list.html` | `GET /tags/` | 标签索引（1,985 个，无分页、无排序） |
| `tag-detail.html` | `GET /tags/<tag>/` | 标签视频列表（默认排序、25 卡/页、可分页；无排序下拉；`h1` 不含标签名） |
| `video-detail.html` | `GET /videos/<slug>/` | 详情页：`<video>` 多个 `<source>`（新片 3 档、老片 2 档）、信息行、相关推荐、`#load-related` 加载更多按钮；线上相关推荐容器会混入 `.item.ourdreamai-native` 广告卡（本样本已剔除） |
| `embed-player.html` | `GET /embed/<video_id>/` | 独立播放页（按**数字 ID** 取），所有 `q=` 标签复用同一 token（实际只有 480p），非选中档带 `data-redirect="1"` |

### 404 与异常

| 文件 | 线上路由 | 用途 |
| --- | --- | --- |
| `404-soft.html` | `GET /404.php`（及 `/videos/`、`/networks/` 等未匹配顶层路由） | 软 404 页，**共 15 个 `.item`：第 1 个内含 `div.thumb-404` 占位，其余 14 张真实视频卡**；块 id `list_videos_recommended_videos` |
| `404-hard.html` | `GET /videos/<bad-slug>/`（及坏实体 slug、越界分页等） | 826 B 硬 404 + JS 跳转 `/404.php`，无视频卡 |
| `404-embed.html` | `GET /embed/<invalid-id>/` | 681 B embed 专属 404 |

### 接口与数据

| 文件 | 线上路由 | 用途 |
| --- | --- | --- |
| `api-related-videos.html` | `GET /get_related_videos.php?id=&count=&offset=` | 相关推荐 AJAX 返回的 **HTML 片段**（非 JSON）；每次 `count` 个 `.item` 中混有 1 个 `.ourdreamai-native` 广告卡 → 14 张视频卡；offset 为条数偏移（15/30 各 14 张视频卡，45 为 3 张，60 空） |
| `api-async-block.html` | `GET /?sort_by=…&block_id=…&function=get_block&mode=async&from={page}` | 整块列表 AJAX 片段（`from` 是**页码**，返回完整 `#list_videos_common_videos_list` 块） |
| `search-suggestion.json` | `GET /search_suggestion.php?query=&lang=` | 自动补全 **JSON**：`pornstars` / `categories` / `channels` / `networks` 四组，最多 20 条 |
| `video-jsonld.json` | `GET /videos/<slug>/` 内联 JSON-LD | `VideoObject`：`uploadDate` 绝对日期、`embedUrl`；`duration` 恒为坏值 `PTHMS` |
| `rss-feed.xml` | `GET /rss/`（及 `/rss/tags/<tag>/`、`/zh/rss/`） | RSS 2.0，12 条；`/rss/categories\|models\|sites/...` 实际返回 HTML 列表页而非 XML |
| `sitemap-index.xml` | `GET /sitemap.xml` | sitemapindex（374 个子图：videos 324×500、models 47×500、categories、sponsors 等） |

## 脱敏范围

**已移除**

- `<style>` / `<script>` / `<svg>` 图形路径（保留 `<use xlink:href="#icon-…">` 引用）
- 广告位：AdSpyglass / `data-asg-ins` / `_ccw-wrapper` / `.ourdreamai-native` 原生卡、
  `adplsr.com`、`tapioni.com`、`velvetloom.net`、`labadena.com`、`elowriderst.com`、`smartfloralab.com`
- 统计与校验：Yandex Metrika、GA `G-` 计量 ID、`<meta name="clckd">`、站点校验串

**已替换为占位符**

| 原始内容 | 占位符 |
| --- | --- |
| 视频标题（`title` / `alt` / `.title` / `<h1>`） | `[Studio] - Sample Scene Title` |
| 视频 slug | `video-a`、`video-b` … |
| 演员 slug / 名称 | `model-a` / `Model A` … |
| 频道 slug / 名称 | `channel-a` / `Channel A` … |
| 分类 slug / 名称 | `category-a` / `Category A` … |
| 标签 slug / 名称 | `tag-a` / `tag-01` … |
| 搜索关键词 | `keyword` |
| `v-acctoken` 值 | `ACCTOKEN_REDACTED` |
| `/get_file/0/<token>.mp4` | `/get_file/0/FILE_TOKEN_REDACTED.mp4` |
| 签名 CDN 直链 | `https://dXXXXXX.fpvcdn.com/key=SIGNED_KEY,end=UNIX_TS,ip=CLIENT_IP,…` |
| 客户端公网 IP | `IP_REDACTED` |

**刻意保留**（选择器与链路还原需要）

- 全部 class / id / `data-v-*` 作用域属性、`data-preview` / `data-src` / `data-original` / `data-redirect` 懒加载与播放属性
- 图片、预览片、播放源的 **URL 形状**（`img.guru.porn/{group}/{id}/medium@2x/1.jpg` 等）
- 视频数字 ID（`93823841` 一类），用于说明图片/预览/播放三者共用同一 ID
- 分页器结构与 `current` 属性（注意：该属性在第 2/3 页仍是 `1`，仅作结构还原用）

> 片段为节选，卡片数量已裁剪（每个列表保留 1–4 张），因此 `<div>` 数量与线上整页不一致。JSON / XML 样本中的 `_comment` 与 `<!-- -->` 为说明性注释，线上响应不含。

## 几个易踩的结构陷阱

**1. `/networks/` 与 `/sites/` 不是别名**

两个目录的页面模板一模一样（`div.card` + 排序下拉 + `div.thumbs.list-videos` + `div.pagination`），
但实体不同：

- `networks` = 品牌/网络聚合层，例 `brazzers-com`、`tushy-com`
- `sites` = 单个站点，例 `daughter-swap`

交叉实测：`/networks/brazzers-com/` 是 `200`，而 `/sites/brazzers-com/` 是 `404`；反过来 `daughter-swap` 只在 `/sites/` 存在。
**把其中一个路径替换成另一个会 404。**

**2. 软 404 页里带真实卡片；坏 slug 走的是硬 404 + JS 跳转**

- 未匹配的顶层路由（`/videos/`、`/networks/`、`/channels/`、`/api/`、`/404.php` 等）**直接返回**软 404 页（`404-soft.html`）：
  - 块 id 是 `list_videos_recommended_videos`（正常列表是 `list_videos_common_videos_list`）
  - 第一个 `.item` 内含 `div.thumb-404`（含 "Go To Home Page" 按钮和**空的 `<h1></h1>`**），不是视频卡
  - 后面跟着 **14 张真实视频卡片**（共 15 个 `.item`），结构与正常列表完全一致
- 坏实体 slug（`/videos/<bad>/`、`/categories/<bad>/` 等）返回 826 B 硬 404（`404-hard.html`），正文里 JS 才跳到 `/404.php`；无 JS 解析时看不到卡片。

所以：只按 `div.item` 取卡会拿到一条假的；只看 DOM 不看状态码会把 404 当成有效详情页。
**先判 HTTP 404，再认 `div.thumb-404`，最后才解析卡片。**

**3. 搜索分页：第 1 页的链接是坏的，美化路径是好的**

- 第 1 页（`/search/?q=<kw>` 或 `/search/<kw>/`）的分页 href 是 `/search/2/?q=<kw>`，这些查询参数页永远重复第 1 页。
- 美化路径 `/search/<kw>/2/`、`/search/<kw>/3/` 是真正不同的结果页（`search-page2.html`），且第 2 页起的分页链接会切回 `/search/<kw>/3/`。
- 客户端必须自己拼 `/search/<kw>/<page>/`；排序路径 `/search/<kw>/top-rated/2/` 同样可用。

## v2 复核补充（2026-12-17）

`docs/designs/guru/guru-analysis.md` 已做第二轮全面复核（真实浏览器 + 原始 HTTP），并据结果更新了本目录：

- 修正了旧样本注释中的过时/错误说法（搜索分页、分类索引分页、`/networks/` 说明、软 404 触发范围、相关推荐 `count=15`、首页标题等）。
- 新增 v2 发现的页面/接口样本：`tags-list.html`、`tag-detail.html`、`search-page2.html`、`models-index-filters.html`、`sites-index-sort.html`、`model-category-detail.html`、`search-suggestion.json`、`video-jsonld.json`、`rss-feed.xml`、`sitemap-index.xml`、`404-hard.html`、`404-embed.html`。
- `video-detail.html` 补上了线上实际存在的 `#load-related` 加载更多锚点。
- 仍需注意：分页容器 `current="N"` 在第 2/3 页仍是 `1`（读 `a.current`）；列表页没有 `div.new_page`（那是首页专属）；卡片选择器不要用裸 `div.item`（详情页会误中 `.video-info .item`）；**详情页相关推荐（SSR 与 `get_related_videos.php` 片段）每个批次都混入 1 个 `.item.ourdreamai-native` 广告卡**（iframe、无 `a[href*="/videos/"]`、无封面），必须过滤；演员头像只有 `{modelId}-{hash}.png`，`{modelId}.jpg` 返回 404。
