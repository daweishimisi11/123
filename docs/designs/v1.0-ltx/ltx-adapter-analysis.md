# LtxJav (`https://ltxjav.com`) 客户端适配技术调研报告

> 调研日期：2026-11-30  
> 调研范围：仅做只读网络探测与 DOM/接口分析，未修改任何项目源码。  
> 参考基准：[site-config.json](file:///c:/code/123_android/app/src/main/assets/site-config.json)、[HostAllowlist.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/HostAllowlist.kt)、[HttpClient.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/net/HttpClient.kt)、[ActressNameNormalizer.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/ActressNameNormalizer.kt)、[JsoupPlayerParser.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/JsoupPlayerParser.kt)、[M3U8CaptureWebView.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/detail/M3U8CaptureWebView.kt)、[PlaybackResolver.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/ui/screens/detail/PlaybackResolver.kt)。

---

## 0. 脱敏 HTML 样本目录 (`docs/designs/v1.0-ltx/ltx-fixtures/`)

以下核心 DOM 片段均自线上响应提取并已完成脱敏（剔除 `csrfToken`、`jwplayer.key`、GA ID 与重复卡片）：

| 页面类型 | 线上示例路由 | 样本文件 |
| --- | --- | --- |
| 首页 | `https://ltxjav.com/` | [home.html](ltx-fixtures/home.html) |
| 分类/筛选列表页 | `https://ltxjav.com/videos` | [category-videos.html](ltx-fixtures/category-videos.html) |
| 女优列表页 | `https://ltxjav.com/idols` | [idols-list.html](ltx-fixtures/idols-list.html) |
| 女优搜索结果页 | `https://ltxjav.com/search?q=三上悠亜` | [idols-search.html](ltx-fixtures/idols-search.html) |
| 女优详情页 | `https://ltxjav.com/idol/yua-mikami` | [idol-detail.html](ltx-fixtures/idol-detail.html) |
| 视频/番号搜索页 | `https://ltxjav.com/search?q=snos-461` | [video-search.html](ltx-fixtures/video-search.html) |
| 视频详情页 | `https://ltxjav.com/video/snos-461` | [video-detail.html](ltx-fixtures/video-detail.html) |
| 播放器 iframe 页 | `https://ltxjav.com/embed/snos-461` | [embed-player.html](ltx-fixtures/embed-player.html) |

---

## 1. 域名与防盗链清单（`HostAllowlist.kt` & `HttpClient.kt` 配置依据）

### 1.1 域名资产与重定向实测

| 角色 | 实测域名 / URL 模式 | 重定向与状态 | 说明 |
| --- | --- | --- | --- |
| 主站域名 | `https://ltxjav.com/` | `HTTP 200 OK` | `Server: cloudflare`；主语言为英文，内置 `/ja`、`/ko` 多语言前缀（`/zh` 与 `/en` 返回 `404 Not Found`） |
| 裸协议与 `www` | `http://ltxjav.com/`<br>`https://www.ltxjav.com/` | `http://ltxjav.com/` 直出 `200`<br>`https://www.ltxjav.com/` `301` → `https://ltxjav.com/` | 统一固定 `baseUrl = "https://ltxjav.com/"`（`HostAllowlist` 仅放行 HTTPS） |
| 播放器 iframe 域名 | `https://ltxjav.com/embed/{slug}` | `HTTP 200 OK` | **与主站同源**，无第三方独立 embed 域名；携带 `X-Frame-Options: SAMEORIGIN` 与 `Content-Security-Policy: frame-ancestors 'self'` |
| 视频流 CDN 域名 | `https://media8.ltxjav.com/videos/{slug}/playlist.m3u8`<br>`https://media8.ltxjav.com/videos/{slug}/segment_000.ts` | `HTTP 200 OK` | 对 `snos-461`、`nhdtc-222`、`91kcm-145`、`cawd-400`、`tek-071`、`waaa-644` 共 6 部视频实测均为 `media8.ltxjav.com` |
| 女优头像图片域名 | `https://ltxjav.com/avatars/{user_name}.webp` | `HTTP 200 OK` (`image/webp`) | 托管在主站 `/avatars/` 路径下，直接返回 WebP |
| 兜底封面/海报域名 | `https://ltxjav.com/thumbnail/{slug}/{cover\|thumbnail}.webp`<br>`https://media6.ltxjav.com/poster/{slug}/{cover\|poster}.jpg` | `HTTP 200 OK` (`image/webp` / `image/jpeg`) | 卡片默认用主站 `/thumbnail/...webp`，详情页 `#vidPoster` 与播放器 `image` 用 `media6.ltxjav.com/poster/...jpg`（仅在无 `123av` 匹配时兜底） |
| 其它外部脚本/链接 | `https://www.googletagmanager.com/gtag/js?id=...`<br>`https://ltxjav.com/vendor/jwplayer/jwplayer.js` | GA 遥测 / 自托管 JWPlayer | JWPlayer JS 自托管在主站，无第三方 CDN；GA 遥测不需加入白名单 |

### 1.2 请求头、防盗链与 Cloudflare 校验实测

使用当前 `HttpClient.DEFAULT_USER_AGENT`（`Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36`）实测结果如下：

| 资源类型 | 无 `Referer` / 无 `Cookie` | 伪造 `Referer: https://evil.example/` | 必需 Header / 限流 / 反爬特征 |
| --- | --- | --- | --- |
| 网页 HTML (`/`, `/videos`, `/idols`, `/video/{slug}`, `/idol/{slug}`) | `200 OK` | — | **无 Cloudflare JS 质检 / Turnstile / 年龄确认弹窗 / `Set-Cookie`**；`cf-cache-status: DYNAMIC`，`Cache-Control: max-age=0, public, s-maxage=1800` |
| 播放器页 (`/embed/{slug}`) | `200 OK` | — | 无需 Cookie/Referer；返回 `Cache-Control: no-store, private`、`X-RateLimit-Limit: 60`、`X-Frame-Options: SAMEORIGIN` |
| JSON 接口 (`/videos/list`, `/idols/list`, `/idol/media`, `/search/list`) | `200 OK` | — | 无需 CSRF/Cookie/Referer；前三个接口 `X-RateLimit-Limit: 60`，`/search/list` 为 `X-RateLimit-Limit: 30` |
| 女优头像 & 兜底封面 (`/avatars/*.webp`, `/thumbnail/*.webp`, `media6.ltxjav.com/poster/*.jpg`) | `200 OK` | `200 OK` | **无 Referer 防盗链**；`media6.ltxjav.com` 返回 `Access-Control-Allow-Origin: *` |
| 视频流 (`media8.ltxjav.com/.../playlist.m3u8` 与 `.ts`) | `200 OK` | `200 OK` | **无 Referer / Origin / Cookie 校验，无签名 Token 与过期时间戳**；Media3 / ExoPlayer 可直接拉流；`.ts` 响应头包含 `Accept-Ranges: bytes`、`Vary: Origin` |

### 1.3 对 `HostAllowlist.kt` 与 `HttpClient.kt` 的配置建议

1. **`HostAllowlist` 配置**（对应 `site-config.json` / `JsoupSiteConfig`）：
   - `baseUrl`: `"https://ltxjav.com/"`（已覆盖主站及 `/embed/{slug}`、`/avatars/`、`/thumbnail/`）
   - `embedHosts`: `emptyList()`（因 `/embed/{slug}` 与 `baseUrl` 同域，如需兼容可填 `["ltxjav.com"]`）
   - `mediaHosts`: `["media*.ltxjav.com"]`（静态放行 `media8.ltxjav.com`、`media6.ltxjav.com` 及潜在扩容节点 `media1..media9.ltxjav.com`，`HostAllowlist.matches` 已原生支持 `*` 通配）
   - `allowDynamicMediaHosts`: `true`（与 `123av` 一致，防止未来新增其它公网媒体 CDN 域被拒）
2. **`HttpClient` 配置**：
   - 复用现有 `HttpClient.client` 即可（自带 Android Chrome UA、`Accept-Language: zh-CN,zh;q=0.9,en;q=0.8` 与 `429/5xx` 自动退避重试，正好覆盖 `/embed` 的 60 req/min 与 `/search/list` 的 30 req/min 限流）。
   - **无需为 `ltxjav.com` / `media*.ltxjav.com` 额外注入特定 `Referer`、`Origin` 或 Cookie**。
   - **禁止使用 `123av` 封面兜底时的混淆**：复用 `123av` 封面时，请确保 `123av` 域名与图片 CDN 域名仍在原有允许范围内，LtxJav 自身仅保留 `ltxjav.com` 与 `media*.ltxjav.com` 作为兜底。

---

## 2. 首页板块、分类路由与视频卡片结构

### 2.1 导航入口与首页板块（对应 [home.html](ltx-fixtures/home.html)）

1. **主导航**（桌面左侧 `#railDesktop` 与移动端抽屉 `#drawer` / 底部 `#tabBarMobile` 一致）：
   - `Home` -> `/`
   - `Idols` -> `/idols`
   - `Videos` -> `/videos`
   - `Request LTX` -> `/request`（用户许愿修复页，客户端无需适配）
   - 注：**顶部/侧边无嵌套下拉二级分类菜单**，分类浏览全部收敛到首页标签条 `#topChipsRow` 与 `/videos` 页筛选栏。
2. **首页顶部快捷芯片栏 (`#topChipsRow`)**：
   - 前 3 个为类型分类（参数名 `cat`）：`/videos?cat=drama`（Drama）、`/videos?cat=amateur`（Amateur）、`/videos?cat=chinese-av`（Chinese AV）。
   - 后续为热门标签（参数名 `tag`）：`/videos?tag=big-tits`、`/videos?tag=creampie`、`/videos?tag=beautiful-girl`、`/videos?tag=blowjob`、`/videos?tag=married-woman` 等。
3. **首页 5 个推荐板块**：
   - **板块 1：`New Videos`**（容器 `#vidsRow`，"All Videos" 链接 `/videos`）
     - 首屏渲染 `src="/thumbnail/{slug}/..."`
   - **板块 2：`Jasna LTX Restored`**（容器 `#restoredRow`，"All Videos" 链接 `/videos?category=ltx-restored`）
     - ⚠️ 首屏以外图片使用**懒加载属性 `data-src`**（无 `src`），解析卡片封面兜底时必须按 `attr("src").ifBlank { attr("data-src") }` 读取
   - **板块 3：`Uncensored`**（容器 `#uncensoredRow`，"All Videos" 链接 `/videos?category=uncensored`）
     - ⚠️ 同样使用 `data-src` 懒加载
   - **板块 4：`Top Studios`**（容器 `#studiosRow`，无 "All" 链接）
     - 卡片选择器 `a.hx-studio`，`href` 形如 `/videos?studio=moodyz`，名称 `.hx-studio-name`，数量 `.hx-studio-n`（如 `384 videos`）
   - **板块 5：`Top Idols`**（容器 `#topIdolsRow`，"All Idols" 链接 `/idols`）
     - 卡片选择器 `a.idol-card`，⚠️ 头像同样使用 `data-src="/avatars/{slug}.webp"` 懒加载

### 2.2 分类页路由、排序筛选与分页规律（对应 [category-videos.html](ltx-fixtures/category-videos.html)）

`/videos` 页面存在 **SSR 直出 + 前端 AJAX JSON 分页** 双通道，非常适合对接现有的 `HomeScreen` / `CategoryFilter`：

1. **双通道数据获取**：
   - **HTML SSR 路由**：`GET https://ltxjav.com/videos?...`（实测传入 `?page=2` 会直接在 `#vidsGrid` 服务端渲染第 2 页数据；但注意 `#vidsPagination` 在第 1 页部分情况下由前端 JS 填充，不建议只靠解析 HTML 分页器推断总页数）。
   - **JSON API 路由（强烈推荐列表/筛选使用）**：`GET https://ltxjav.com/videos/list?...`  
     返回结构包含 `items[]`（每页固定 `VIDEOS_PAGE_SIZE = 32`）、`total`（字符串数字如 `"3721"`）、`totalPages`（未返回或同页计算：`ceil(total / 32)`，注：`cat=drama` 实测返回 `"total":"305"` 含 `totalPages?: 10` 等字段）、`title`、`seo`。
2. **排序参数 (`sort`)**（对应 `#vidsSortBar .sort-chip`）：
   - `newest`：Newest（默认，不传时的缺省排序）
   - `views`：Most views
   - `longest`：Longest
   - `oldest`：Oldest
3. **筛选参数（全部从 `<select>` / JS 注册表直接挂载到 Query String）**：
   - `category`（对应 `#videoFilterCategory`，Type）：`ltx-restored`（Jasna LTX Restored）、`uncensored`（Uncensored）
   - `cat`（对应 `#vidFltCat` 与 `#vidChipsRow`，Category）：`drama`（Drama）、`amateur`（Amateur）、`chinese-av`（Chinese AV）
   - `studio`（对应 `#vidFltStudio`，Studio）：厂商 slug，共 50+ 项，如 `moodyz`、`idea-pocket`、`s1-no1-style`、`prestige`、`madonna`、`fc2-ppv`、`sod-create`、`natural-high` 等（完整数组直接内联在 `/videos` 页面 `<script>` 的 `const studios = [...]`）
   - `tag`（对应 `#vidFltTag`，Tag 多选）：逗号分隔最多 5 个小写 slug（`normalizeTagParam` 去重排序截断），如 `big-tits,creampie`
   - `country`（对应 `#vidFltCountry`）：当前仅有 `japan`
   - `ethnicity`（对应 `#videoFilterEthnicity`）：当前线上为空数组 `[]`
   - `duration`（对应 `#vidFltDuration` 范围滑块，分钟）：范围串 `min-max`，如实测 `/videos/list?duration=10-30&page=1` 返回时长 `25:41` 的条目；滑块上限 60 分钟、步长 5
   - `series`（隐藏系列过滤 param）：URL 支持 `?series=...`
   - `page`：页码从 `1` 开始，第 1 页 URL 省略 `page=1`

### 2.3 视频搜索接口与按番号搜索实测（对应 [video-search.html](ltx-fixtures/video-search.html)）

1. **搜索接口（支持 `keyword` 改为 `q`）**：
   - **SSR 页面**：`GET https://ltxjav.com/search?q={encodedKeyword}`
   - **JSON 接口**：`GET https://ltxjav.com/search/list?q={encodedKeyword}` -> 返回 `{"idols": [...], "videos": [...]}`
   - ⚠️ **分页限制**：`/search?q=mikami&page=2` 实测返回与第 1 页完全相同的视频列表（头 4 条均为 `tek-071, ssis-834, ssis-392, ssni-963`），即搜索接口**不支持服务端分页**，单次返回上限约 48 条视频（限流 `30 req/min`）。
2. **按番号搜索实测**：
   - 请求 `https://ltxjav.com/search?q=snos-461`：精确命中 `1 result`（`#findResultCount` 文本 `"1 result"`），结果卡片唯一为 `a.vid-card[href="/video/snos-461"]`。
   - **混合结果注意**：`#findResultsGrid` 在命中女优时会在视频卡之前插入 `#searchIdolRow.search-idol`，解析视频搜索列表时应严格限定选择器 `a.vid-card`，避免误抓 `#searchIdolRow` 里的 `/idol/...` 链接。

### 2.4 视频卡片与详情页字段映射

| 字段 | HTML 卡片 (`a.vid-card`) 提取位置 | JSON (`/videos/list`, `/idol/media`, `/search/list`) 字段 | 视频详情页 (`/video/{slug}`) 提取位置 | 格式 / 备注 |
| --- | --- | --- | --- | --- |
| **视频 ID / Slug** | `a.vid-card` 的 `href` 去除 `/video/` 前缀 | `slug`（如 `"snos-461"`） | Canonical / URL path 末段 | 全小写连字符番号；实测与 `123av` `/cn/v/{slug}` 一一对应 |
| **番号 (Code)** | 标题方括号前缀：`^\[(?:Jasna LTX Restored\s+)?([^\]]+)\]`，或直接用 `slug.uppercase()` | 标题前缀解析或 `slug.uppercase()` | `.prop-row .prop-group` 中标签为 `Code:` 的值 | 例：`SNOS-461`、`NHDTC-222`、`91KCM-145` |
| **标题** | `div.line-clamp-2` 文本（推荐不带 `pt-2.5` 转义） | `title` | `div.deck-main h1` | 均携带 `[Jasna LTX Restored CODE]` 或 `[CODE]` 前缀 |
| **原始兜底封面** | `img` 的 `attr("src").ifBlank { attr("data-src") }` | `thumbnail`（相对路径）<br>`player`（`media6` 海报绝对路径） | `#vidPoster` 的 `src`（`media6.ltxjav.com/poster/.../cover.jpg`） | **仅在未匹配到 `123av` 封面时作兜底**；优先使用 `123av` 同 `slug` 详情页解析出的封面 |
| **时长** | `div.aspect-video > span`（`1:57:22`） | `dur`（`"1:57:22"`） | 详情页未单列时长，仅卡片与接口返回 | 格式 `H:MM:SS` 或 `MM:SS` |
| **播放量** | 卡片底部 `div.text-on-surface-faint` 文本 `·` 前半部分 | `views` / `views_label` | `div.deck-main > div.text-on-surface-faint` 文本 | 注意 `.text-on-surface-faint` 在详情页共匹配 10 处，需带 `div.` 前缀精确限定 |
| **发布日期** | 卡片 `<time datetime="...">`（若在 `time` 标签内）或相对时间 | `published_iso`（ISO 8601）、`ago` | `div.deck-main > div.text-on-surface-faint time[datetime]`（上传时间）与 `.prop-row` 中 **`Released:`**（片源发行日如 `2026-11-06`） | 详情页**同时提供站内上架时间 (`published_iso`) 与原始发行日 (`Released:`)** |
| **女优** | `div.text-on-surface-dim`（无女优影片如 `91kcm-145` 会省略此节点） | `idol_name`、`user_name`、`avatar` | `.idol-row a[href*="/idol/"]`（无女优影片仅为空 `<div class="mt-4 pb-4 border-b ...">`） | 含 `user_name` 可直跳女优详情 |
| **标签 / 类型 / 片商** | 卡片无标签 | 列表项无 tags | `.prop-row` 芯片：`Type:`(`/videos?category=...`)、`Studio:`(`/videos?studio=...`)；底部 `Tag:` 区块 `a.pill-tag[href*="tag="]` | 如 `Big Tits`、`Doggystyle`、`Toy Play` |

---

## 3. 女优 URL 规律与跨站匹配验证（长音与别名重点排查）

### 3.1 当前项目 `123av` 女优规则对照（来自源码审查）

- [site-config.json](file:///c:/code/123_android/app/src/main/assets/site-config.json)：列表网格 `.agrid > .actress`，个人页 `.ahero`，筛选搜索 `.asearch input[type=text]`（参数 `q`）。
- [ActressNameNormalizer.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/ActressNameNormalizer.kt) & [JsoupVideoDataSource.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/JsoupVideoDataSource.kt#L208-L219)：
  - 详情 URL 匹配正则：`^(?:/[a-zA-Z]{2,5})?/actresses/([^/]+)$`。
  - 访问 `/cn/actresses/<slug>` 时，会异步并发请求 `/ja/actresses/<slug>` 获取日文名，再用 `normalizeJapaneseKana()` 将半角片假名（如 `大槻ﾋﾋﾞｷ`）合成为全角（`大槻ヒビキ`），最终通过 `formatActressBilingualName()` 拼接为 `英文名 (日文名)`。

### 3.2 8 位代表女优跨站实测对照表

以下均为真实访问 `ltxjav.com` 与 `123av.com` 获取的实测结果（含 5 位带长音样本及 1 位改名样本）：

| 女优（日文） | 长音/特征 | `ltxjav` 详情 URL & 展示名 | `ltxjav` `/ja/idol/...` & `#aliasOf` | `123av` 详情 URL & `/cn` 展示名 | `123av` `/ja/actresses/...` 展示名 | Slug 一致性诊断 |
| --- | --- | --- | --- | --- | --- | --- |
| **三上悠亜** | 无长音基准 | `/idol/yua-mikami`<br>`Yua Mikami` | `h1`: `三上悠亜`<br>`#aliasOf`: `Also known as: 三上悠亜` | `/cn/actresses/yua-mikami`<br>`Yua Mikami` | `三上悠亜` | ✅ 完全一致（名-姓） |
| **瀬戸環奈** | 无长音基准 | `/idol/kanna-seto`<br>`Kanna Seto` | `h1`: `瀬戸環奈` | `/cn/actresses/kanna-seto`<br>`Kanna Seto` | `瀬戸環奈` | ✅ 完全一致（名-姓） |
| **伊藤舞雪** | 长音 `とう (ou)` | `/idol/mayuki-ito`<br>`Mayuki Ito` | `h1`: `伊藤舞雪`<br>`#aliasOf`: `Also known as: 伊藤舞雪` | `/cn/actresses/maiyuki-ito`<br>`Maiyuki Ito` | `伊藤舞雪` | ❌ `123av` 拼写失误 `maiyuki`；`ltxjav` 长音省略 `u` (`ito`) |
| **大槻ひびき** | 长音 `おお (oo)` | `/idol/hibiki-otsuki`<br>`Hibiki Otsuki` | `h1`: `大槻ひびき`<br>`#aliasOf`: `Also known as: 大槻ひびき` | `/cn/actresses/hibiki-ohtsuki`<br>`Hibiki Ohtsuki` | `大槻ﾋﾋﾞｷ`（半角） | ❌ `ltxjav` 用 `otsuki`，`123av` 用 `ohtsuki` |
| **斎藤あみり** | 长音 `とう (ou)` | `/idol/amiri-saitou`<br>`Amiri Saitou` | `h1`: `斎藤あみり`<br>`#aliasOf`: `Also known as: 斎藤あみり` | `/cn/actresses/amiri-saito`<br>`Amiri Saito` | `斎藤ｱﾐﾘ`（半角） | ❌ `ltxjav` 保留 `ou` (`saitou`)，`123av` 省略 `u` (`saito`) |
| **神宮寺ナオ** | 长音 `ぐう (uu)` | `/idol/nao-jinguji`<br>`Nao Jinguji` | `h1`: `神宮寺ナオ`<br>`#aliasOf`: `Also known as: 神宮寺ナオ` | `/cn/actresses/jinguji-nao`<br>`Jinguji Nao` | `神宮寺ﾅｵ`（半角） | ❌ `ltxjav` 名-姓 (`nao-jinguji`)，`123av` 姓-名 (`jinguji-nao`)，均省略 `u` |
| **本郷愛** | 长音 `ごう (ou)` + 曾用名 | `/idol/ai-hongo-yume-nikaido`<br>`Ai Hongo` | `h1`: `本郷愛`<br>`#aliasOf`: `Also known as: 本郷愛` | `/cn/actresses/ai-hongo`<br>`Ai Hongo` | `本郷愛` | ❌ `ltxjav` 将旧艺名二階堂夢拼进 slug (`ai-hongo-yume-nikaido`) |
| **河北彩花** | 跨站音译差异 | `/idol/saika-kawakita`<br>`Saika Kawakita` | `h1`: `河北彩花` | `/cn/actresses/hebei-ayaka`<br>`Hebei Ayaka` | — | ❌ `123av` 误用汉语拼音+训读 (`hebei-ayaka`) |

### 3.3 LtxJav 女优路由与跨站匹配结论

1. **LtxJav 女优 Slug 规律**：
   - 路径格式为 **`/idol/{slug}`**（单数 `/idol/`，非 `/idols/`；带语言前缀则为 `/ja/idol/{slug}`）。
   - **姓名顺序**：全站统一使用 **名在前、姓在后（`given-family`）**、全小写 `-` 分隔。
   - **长音拼写不唯一**：多数长音省略后缀（`ito`、`otsuki`、`jinguji`、`hongo`），但存在保留 `ou` 的特例（`amiri-saitou`），且改名女优会合并旧名到 slug（`ai-hongo-yume-nikaido`）。
2. **女优列表页 (`/idols`)、搜索与详情页分页规律**：
   - **列表页**：`GET https://ltxjav.com/idols` 或 JSON `GET https://ltxjav.com/idols/list?sort=trending&page=1`（共 `1044` 位女优 / `33` 页 / `32` 人每页）。支持排序 `trending`、`newest`、`oldest` 与 20 项 `FILTER_KEYS`（`hairColor`、`cupSize`、`height`、`bust`、`waist`、`hip`、`shape`、`debut`、`birthplace`、`blood` 等）。
   - **女优搜索**：`/idols` **没有独立的文本搜索框**（实测 `/idols/list?q=yua` 会忽略 `q` 直接返回排名第 1 起的数据）。女优搜索统一复用 `/search?q={kw}`（返回 `#searchIdolRow`）与 `/search/list?q={kw}`（返回 `idols[]`）。**关键限制**：实测搜索 `"mikami"`、`"ito"`、`"jinguji"` 时 `idols[]` **均为空数组**，只有传入**完整英文名（如 `"Yua Mikami"`）或日文原名（如 `"三上悠亜"`、`"伊藤舞雪"`、`"神宮寺ナオ"`）**时 `idols[]` 才命中。
   - **详情页分页与头像/展示名**（见 [idol-detail.html](ltx-fixtures/idol-detail.html)）：
     - 头像固定为 `https://ltxjav.com/avatars/{user_name}.webp`。
     - 主页直接提供英文展示名（`h1.idol-name`）与 `#aliasOf` 日文原名（`Also known as: 三上悠亜`），且 `/ja/idol/{slug}` 直接将 `h1` 变为标准全角日文原名、`#aliasOf` 变为 `別名: Yua Mikami`——**单次请求 `/idol/{slug}` 即可同时拿到双语姓名，无需像 `123av` 那样额外并发抓一次 `/ja/`**。
     - 视频流支持 SSR 分页 `/idol/{slug}?page=2` 及 JSON 接口 `/idol/media?u={user_name}&type=videos&sort={recent|views|longest}&page=1`（如 `yua-mikami` 返回 `totalPages: 2`）。
3. **跨站匹配设计建议**：
   - **影片维度（复用 `123av` 封面）**：继续使用 **`slug` / 番号直接映射**（如 `snos-461` -> `https://123av.com/cn/v/snos-461`），经验证几乎 100% 对齐，注意中文自拍/国产如 `91kcm-145` 在 `123av` 返回 `404` 时回退使用 LtxJav 自身 `/thumbnail/{slug}/...webp` 或 `media6` 海报。
   - **女优维度（收藏/跳转/检索匹配）**：**绝对不能直接把 LtxJav 的 `/idol/{slug}` 拼成 `123av` 的 `/cn/actresses/{slug}`**（8 例样本中有 6 例因长音、名姓序或别名拼写不一致导致 `404` 或错配）。推荐以 **`#aliasOf` 提取出的日文原名** 经 `ActressNameNormalizer.normalizeJapaneseKana()` 归一化后，作为两站之间的女优精确匹配键。

---

## 4. 视频流抓流链路与推荐解析方案（单版本视频）

### 4.1 端到端抓流链路验证

实测 `snos-461`、`nhdtc-222`、`91kcm-145`、`cawd-400`、`tek-071`、`waaa-644` 共 6 部视频，链路高度统一且全部为**单版本、单码率 HLS VOD**：

1. **Step 1：请求视频详情页** `GET https://ltxjav.com/video/{slug}`（见 [video-detail.html](ltx-fixtures/video-detail.html)）
   - 内嵌播放器容器节点为：
     ```html
     <iframe id="vidFrame" src="/embed/snos-461" ...></iframe>
     ```
2. **Step 2：请求同源 Embed 页** `GET https://ltxjav.com/embed/{slug}`（见 [embed-player.html](ltx-fixtures/embed-player.html)）
   - **2026-12 起页面已更新**：不再内联 `file: "...playlist.m3u8"`，改为下发一次性取流描述并由页面 JS 请求令牌接口：
     ```js
     const play = {"s":"snos-461","n":"tqh591.bd91b46dc835a098.S-YRUEDtK5K5WXjLu5WhOz"}
     async function fetchSource(){
       const res = await fetch('/p/t/' + encodeURIComponent(play.s), {
         method: 'POST', credentials: 'same-origin',
         headers: { 'Content-Type': 'application/json' },
         body: JSON.stringify({ n: play.n, h: human }),
       });
       return (await res.json()).u;
     }
     ```
   - 客户端需 `POST https://ltxjav.com/p/t/{slug}`（body `{"n": nonce}`），响应 `{"u":"/p/{token}"}`，同时通过 `Set-Cookie: lxp=...; Path=/p; Max-Age=86400` 下发取流 Cookie；`play.k` 存在时页面才会走 Cloudflare Turnstile 人机校验，目前实测未下发 `k`。
3. **Step 3：解析 `playlist.m3u8` 并加载 `.ts`**
   - 携带 `lxp` Cookie 请求 `https://ltxjav.com/p/{token}`，返回 `Content-Type: application/vnd.apple.mpegurl` 的 `EXT-X-PLAYLIST-TYPE:VOD` 媒体播放列表（`#EXTM3U` 开头），分片地址为 `https://media7.ltxjav.com/{s|i}/{token}/segment_xxx.ts`；不带 Cookie 返回 403。旧直链 `https://media8.ltxjav.com/videos/snos-461/playlist.m3u8` 已返回 401。
   - 播放列表本身无 `.m3u8` 后缀，播放器需显式按 `MimeTypes.APPLICATION_M3U8` 解析；同时该地址依赖 24h Cookie，缓存需设置短于 Cookie 的有效期（当前按 12h）。

### 4.2 抓流方案选型对比：`JsoupPlayerParser` 直解 vs `M3U8CaptureWebView` 嗅探

| 维度 | 方案 A：`JsoupPlayerParser` 风格 HTML+正则直解（**首推**） | 方案 B：`M3U8CaptureWebView` (`PlaybackResolver`) 嗅探（**备选兜底**） |
| --- | --- | --- |
| **原理** | `GET /embed/$slug` 解析 `play = {s,n}` 后单次 `POST /p/t/{slug}` 换取 `/p/{token}`（携带 `lxp` Cookie） | 无头 WebView 加载 `/embed/{slug}`，`M3U8_HOOK_JS` 拦截 `.m3u8` 或响应体以 `#EXTM3U` 开头的播放列表（并从 CookieManager 补齐 Cookie） |
| **耗时与资源开销** | **极快（1 次轻量 HTTP GET + 1 次 JSON POST，零 WebView 实例与 JS 引擎内存开销，也不必等详情页 500ms 延迟）** | 较慢（需启动 Chromium WebView、拉取 `jwplayer.js`、等待页面加载并暂停自动播放） |
| **兼容性与风险** | 绕过 `X-Frame-Options: SAMEORIGIN` 与 JWPlayer 脚本依赖；需注意 `/embed/{slug}` 有 `60 req/min` 限流（普通单次点播不会触发，切忌列表页预解析），`n` 为一次性令牌不可重试 | WebView 兜底可执行页面 JS 自动完成令牌换取与 Cookie 下发，适合作为直解异常时的降级路径 |
| **推荐架构决策** | **直解优先 + WebView 兜底**：先由 DataSource 请求 `/embed/{slug}` 并 POST 取流令牌，拿到 `/p/{token}` 播放列表；仅当直解失败时再回退 `PlaybackResolver` | 作为降级兜底层保留 |

### 4.3 推荐直解特征与正则建议

- **触发来源**：`video.embedUrl` 直接构造为 `https://ltxjav.com/embed/{slug}`（或从详情页 `doc.selectFirst("iframe#vidFrame")?.absUrl("src")` 读取）。
- **令牌描述匹配**：解析内联脚本中的 `play = {"s":slug,"n":nonce}`，随后 `POST /p/t/{slug}` 提交 `{"n":nonce}` 并读取响应 `{"u":"/p/{token}"}`。
- **Cookie 处理**：保存令牌接口响应头 `Set-Cookie: lxp=...`，并作为 `Cookie` 请求头附加到 `PlaybackSource`；播放列表无 `.m3u8` 后缀，需显式按 HLS 处理。

> **2026-12 实现更新**：直解已改为「解析 `play = {s,n}` 并 `POST /p/t/{slug}`」，把响应下发的 `lxp` Cookie 注入 `PlaybackSource.headers`；`PlaybackCache` 对 `/p/` 令牌地址按 12h 过期；`PlayerViewModel` 对无 `.m3u8` 后缀的 LTX `/p/` 地址显式设置 `MimeTypes.APPLICATION_M3U8`；WebView 兜底同步支持识别 `#EXTM3U` 响应并补齐 Cookie。
