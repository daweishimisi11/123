# LtxJav (`https://ltxjav.com`) 网站技术调研分析报告

> **调研说明**：本报告基于对 `https://ltxjav.com` 及其静态脚本、API 接口、视频详情页、内嵌播放页与媒体 CDN 的实际 HTTP 抓包与 HTML/JS 解析整理而成，未修改任何客户端业务代码。文中展示的 HTML 与 JSON 样例已对敏感标题文本做脱敏占位处理，DOM 结构、属性、CSS 类名、路由及字段结构均保持原样。

---

## 一、站点技术栈与访问特征概览

| 维度 | 实测结果 |
| :--- | :--- |
| **主站域名** | `https://ltxjav.com`（无域名跳转，访问直接返回 `200 OK`） |
| **多语言前缀** | 支持 `/`（英文默认）、`/ja`（日文）、`/ko`（韩文）；`/zh` 返回 `404` |
| **CDN / 防护** | 站点主域名与媒体流域名 `media8.ltxjav.com` 均经过 **Cloudflare**；封面大图域名 `media6.ltxjav.com` 走 **BunnyCDN** |
| **Cloudflare 质检** | **无 JS Challenge / Turnstile**，标准浏览器 `User-Agent` 即可直接拿到完整 SSR HTML 与 JSON |
| **渲染架构** | **SSR 首屏 + 轻量原生 JS (`app.js`) + AJAX JSON 分页/筛选接口**（非 SPA，使用 Tailwind 样式类与自定义前缀如 `lxf-*`、`hx-*`、`fx-*`） |
| **登录与付费开关** | 页面内联配置明确 `PREMIUM_ENABLED = false`、`ACCOUNTS_ENABLED = false`，游客可直接浏览与播放 |
| **速率限制** | `/videos/list`、`/idols/list`、`/embed/{slug}` 返回 `X-RateLimit-Limit: 60`；`/search/list` 返回 `X-RateLimit-Limit: 30` |

---

## 二、页面路由与信息架构

### 1. 导航分类与核心路由

通过解析桌面端侧边栏（`#railDesktop`）、移动端底部 Tab（`#tabBarMobile`）、顶部标签条（`#topChipsRow`）与页脚导航（`nav.lxf-cols`），核心页面路由如下：

| 模块 | 路由 / URL 规律 | 说明 |
| :--- | :--- | :--- |
| **首页** | `/`（或 `/ja`、`/ko`） | 包含分类 Chips、5 大内容板块 |
| **视频列表（全量/筛选）** | `/videos` | 支持分页、排序、多维筛选（详见下表） |
| **视频列表 JSON API** | `/videos/list` | 前端筛选/排序/翻页时调用，返回 JSON |
| **女优/演员排行榜与列表** | `/idols` | 支持页码与体貌/出道年份/出身地等筛选，默认按热度排名（`rank`） |
| **女优列表 JSON API** | `/idols/list` | 返回带 `rank` 字段的女优列表 JSON |
| **女优详情页** | `/idol/{user_name}` | 如 `/idol/asami-mizuhata`，展示女优资料与关联作品 |
| **女优作品 JSON API** | `/idol/media?u={user_name}&type=videos&sort={sort}&page={page}` | `sort` 可选 `recent` / `views` / `longest` |
| **视频详情页** | `/video/{slug}` | 如 `/video/nhdtc-222`、`slug` 通常为小写番号 |
| **内嵌播放器页** | `/embed/{slug}` | 详情页 `<iframe id="vidFrame">` 加载的同源播放页 |
| **搜索页（SSR）** | `/search?q={keyword}` | GET 请求，URL 编码（`encodeURIComponent`） |
| **搜索 JSON API** | `/search/list?q={keyword}` | 返回 `{ idols: [...], videos: [...] }` |
| **其他功能页** | `/request`、`/terms`、`/privacy`、`/2257`、`/dmca`、`/contact`、`/parental-controls` | 片源请求及合规信息页（注：`/short` 返回 404，为模板预留路由） |

### 2. 首页板块分布

首页（`#homeScreen`）自上而下共包含以下区块：

1. **顶部标签/分类横滑条 (`#topChipsRow`)**：
   - 包含 `cat`（大类）：`Drama` (`/videos?cat=drama`)、`Amateur` (`/videos?cat=amateur`)、`Chinese AV` (`/videos?cat=chinese-av`)
   - 包含 `tag`（热门标签）：`Big Tits`、`Creampie`、`Beautiful Girl`、`Blowjob`、`Married Woman`、`Cowgirl`、`Mature Woman`、`Threesome`、`Squirt`、`Titfuck`、`Office Lady`、`Facial`、`Kissing` 等 (`/videos?tag={code}`)
2. **New Videos (`#vidsRow`)**：12 条最新视频卡片（4 列网格 `desktop:grid-cols-4`），`All Videos` -> `/videos`
3. **Jasna LTX Restored (`#restoredRow`)**：12 条 LTX 修复版视频卡片，`All Videos` -> `/videos?category=ltx-restored`
4. **Uncensored (`#uncensoredRow`)**：12 条无码视频卡片，`All Videos` -> `/videos?category=uncensored`
5. **Top Studios (`#studiosRow`)**：横向滚动厂牌卡片（`.hx-studio`），链接至 `/videos?studio={slug}`（如 `moodyz`、`idea-pocket`、`s1-no1-style`、`prestige` 等，带作品数量统计）
6. **Top Idols (`#topIdolsRow`)**：横向滚动前 20 位女优排行卡片（`.idol-card`），带排名角标（`.rank`，1-3 名为金银铜牌 SVG，4+ 为圆形序号），链接至 `/idol/{user_name}`，`All Idols` -> `/idols`

### 3. `/videos` 列表筛选、排序与分页规律

- **分页参数**：Query 参数 `page`（第 1 页省略 `page`，第 2 页起为 `/videos?page=2`，可与其它参数叠加，如 `/videos?category=ltx-restored&page=2`；每页固定 `VIDEOS_PAGE_SIZE = 32` 条）。
- **排序参数 `sort`**（对应 `#vidsSortBar .sort-chip`）：
  - `newest`（默认，URL 中可省略）
  - `views`（最多观看）
  - `longest`（最长时长）
  - `oldest`（最早发布）
- **筛选参数**：
  - `category`：`ltx-restored`（Jasna LTX Restored）、`uncensored`（Uncensored）
  - `cat`：`drama`、`amateur`、`chinese-av`
  - `tag`：标签 slug（支持多选，见页面内联 `tags` 数组，如 `big-tits`、`office-lady`、`pantyhose` 等）
  - `studio`：片商 slug（如 `moodyz`、`natural-high`、`s1-no1-style`）
  - `series`：系列名（URL 编码，如 `kawaii%2ANTR+Drama`）
  - `country`：如 `japan`
  - `duration`：区间滑块参数（`data-max="60"`，`data-step="5"`）

### 4. 搜索接口分析

- **前端触发方式**：页面中**没有 `<form>` 标签**，由 `app.js` 监听 `#deskFindInput` / `#mobFindInput` 的 `keydown (Enter)` 和 `#deskFindGo` / `#mobFindGo` 的点击事件，直接跳转：
  ```js
  window.location.href = LOCALE_PREFIX + "/search?q=" + encodeURIComponent(f);
  ```
- **HTTP 方法与参数**：
  - HTML 搜索页：`GET https://ltxjav.com/search?q={encodeURIComponent(keyword)}`（UTF-8 URL 编码，服务端 SSR 渲染匹配结果，**实测搜索页当前无分页组件**，单次返回最多几十条结果，例如 `q=asami` 直接输出 36 个 `a.vid-card`）。
  - JSON 搜索接口：`GET https://ltxjav.com/search/list?q={encodeURIComponent(keyword)}`（返回 `{"idols": [...], "videos": [...]}`，注意 `X-RateLimit-Limit: 30`）。
  - **注意陷阱**：`/videos/list?q=...` 会直接忽略 `q` 参数并返回全量列表，**搜索不能走 `/videos/list`**，必须走 `/search` 或 `/search/list`。此外新上架数小时内的影片（如 `cawd-400`）可能尚未进入搜索索引。

### 5. 视频卡片字段与选择器

每张视频卡片均为一个 `<a class="vid-card ...">` 元素，包含以下字段：

| 字段 | HTML 来源 / 属性 | CSS 选择器（相对 `a.vid-card`） | 说明与特征 |
| :--- | :--- | :--- | :--- |
| **详情页链接 & Slug** | `a.vid-card` 的 `href` | `a.vid-card[href]` | 格式 `/video/{slug}` |
| **封面图 URL** | `img` 的 `src` 或 `data-src` | `img` | **懒加载差异**：`#vidsRow` 第 1 张为 `src` + `fetchpriority="high"`，其余首屏为 `src` + `loading="lazy"`；**`#restoredRow` 与 `#uncensoredRow` 卡片全部使用 `data-src`**（由 `app.js` 中的 `loadDeferredImages()` 通过 `IntersectionObserver` 将 `data-src` 赋给 `src`）。解析时必须优先读 `data-src` 再回退 `src`！ |
| **封面路径格式** | 相对路径 | — | 常见两种：`/thumbnail/{slug}/cover.webp` 或 `/thumbnail/{slug}/thumbnail.webp` |
| **时长** | `span` 文本 | `div.relative > span` | 如 `2:50:25`、`39:40` |
| **标题（含番号）** | `div.line-clamp-2` 文本 | `div.pt-2\.5 > div.line-clamp-2` | 通常前缀带 `[Jasna LTX Restored CODE]` 或 `[CODE]` |
| **演员名** | `div.text-on-surface-dim` | `div.text-on-surface-dim` | 可选字段，部分素人/国产无码片（如 `91kcm-145`）**无此节点** |
| **观看数 & 发布时间** | `div.text-on-surface-faint` 及 `<time>` | `div.text-on-surface-faint time[datetime]` | 文本为 `211 views · 8 hours ago`，`<time>` 的 `datetime` 为标准 ISO-8601 UTC 时间（如 `2026-11-29T08:02:23+00:00`） |
| **卡片上是否有标签** | 无 | — | 列表卡片不直接展示 tag / studio，标签仅在详情页或 JSON-LD/API 外围出现 |

#### 脱敏后的视频卡片 HTML 片段

```html
<!-- 案例 A：带懒加载 data-src 与演员名的卡片（#restoredRow） -->
<a href="/video/nhdtc-222" class="vid-card snap-start shrink-0 w-full desktop:max-w-[260px] block">
  <div class="relative aspect-video rounded-md overflow-hidden bg-neutral">
    <img data-src="/thumbnail/nhdtc-222/cover.webp"
         alt="[Jasna LTX Restored NHDTC-222] [...脱敏视频标题...]"
         aria-hidden="true" decoding="async"
         class="absolute inset-0 w-full h-full object-contain">
    <span class="absolute bottom-2 right-2 bg-black/70 text-on-surface text-[11px] font-semibold px-[6px] py-[3px] rounded">2:50:25</span>
  </div>
  <div class="pt-2.5 px-0.5">
    <div class="text-[13px] font-semibold leading-[1.3] line-clamp-2">[Jasna LTX Restored NHDTC-222] [...脱敏视频标题...]</div>
    <div class="flex items-center gap-[3px] mt-1.5 text-[11px] text-on-surface-dim">
      Asami Mizuhata
      <svg class="text-primary-hover shrink-0" width="12" height="12" viewBox="0 0 24 24" fill="currentColor">...</svg>
    </div>
    <div class="text-[11px] text-on-surface-faint mt-0.5">
      211 views · <time datetime="2026-11-29T08:02:23+00:00">8 hours ago</time>
    </div>
  </div>
</a>

<!-- 案例 B：无演员信息的卡片（#uncensoredRow） -->
<a href="/video/91kcm-145" class="vid-card snap-start shrink-0 w-full desktop:max-w-[260px] block">
  <div class="relative aspect-video rounded-md overflow-hidden bg-neutral">
    <img data-src="/thumbnail/91kcm-145/thumbnail.webp"
         alt="[91KCM-145] [...脱敏视频标题...]"
         aria-hidden="true" decoding="async"
         class="absolute inset-0 w-full h-full object-contain">
    <span class="absolute bottom-2 right-2 bg-black/70 text-on-surface text-[11px] font-semibold px-[6px] py-[3px] rounded">39:40</span>
  </div>
  <div class="pt-2.5 px-0.5">
    <div class="text-[13px] font-semibold leading-[1.3] line-clamp-2">[91KCM-145] [...脱敏视频标题...]</div>
    <div class="text-[11px] text-on-surface-faint mt-1.5">
      133 views · <time datetime="2026-11-24T13:24:12+00:00">5 days ago</time>
    </div>
  </div>
</a>
```

---

## 三、详情页与真实视频流抓取链路

本次实际抓取并比对了 3 个典型详情页：
1. `/video/nhdtc-222`（LTX 修复版，含主演员 + 合作演员 + 导演 + 厂牌 + 标签）
2. `/video/cawd-400`（LTX 修复版，含发行日期 + Label + Series 系列链接）
3. `/video/91kcm-145`（无码/国产分类，无演员字段，含 `Category: Chinese AV`）

### 1. 视频源获取方式结论

- **获取链路类型**：**同源嵌套 `<iframe>` + `embed` 页内联 JS 配置（明文 HLS 地址）**。
- **无需执行复杂 JS 解密**：既不需要第三方域名抓包，也不需要破解混淆或签名；详情页 HTML 本身内联了 `<iframe id="vidFrame" src="/embed/{slug}">`（同时 `<head>` 的 JSON-LD `VideoObject.embedUrl` 也直接给出了 `https://ltxjav.com/embed/{slug}`），请求 `/embed/{slug}` 后，在返回的 HTML 内联 `<script>` 中即可通过正则直接提取 **JWPlayer 的 `file` 字段**，即最终的 `.m3u8` 播放地址。

### 2. 完整网络请求链路

```text
[Step 1] GET https://ltxjav.com/video/{slug}
   ├─ 解析页面元数据（HTML DOM / JSON-LD / 内联 const video = {...}）
   └─ 提取播放器 iframe 地址：iframe#vidFrame[src] -> "/embed/{slug}"

[Step 2] GET https://ltxjav.com/embed/{slug}
   ├─ 响应头含 X-RateLimit-Limit: 60, X-Frame-Options: SAMEORIGIN, Cache-Control: no-store, private
   └─ 内联 <script> 中包含 jwplayer('vidPlayer').setup({ file: "https:\/\/media8.ltxjav.com\/videos\/{slug}\/playlist.m3u8", ... })
      （注意 JSON/JS 字符串中的斜杠转义 "\/" 需反转义为 "/"）

[Step 3] GET https://media8.ltxjav.com/videos/{slug}/playlist.m3u8
   ├─ 返回 Content-Type: application/vnd.apple.mpegurl
   ├─ 实测为单码率 VOD Media Playlist（#EXT-X-PLAYLIST-TYPE:VOD，非多清晰度 Master Playlist）
   └─ 分片采用相对路径：segment_000.ts / seg_00000.ts 等

[Step 4] GET https://media8.ltxjav.com/videos/{slug}/{segment_name}.ts
   └─ 返回 Content-Type: video/mp2t，支持 Accept-Ranges: bytes
```

> **重要观察**：在已测试的 3 部不同类型影片（`nhdtc-222`、`cawd-400`、`91kcm-145`）中，最终流地址均严格符合 `https://media8.ltxjav.com/videos/{slug}/playlist.m3u8` 规律；但**不建议客户端硬编码拼接**，仍应通过请求 `/embed/{slug}` 提取 `file` 字段，以兼容后续可能出现的 `media9` / 分片节点迁移或直出 `.mp4` 情况。

> **2026-12 更新**：上述 `file:` 内联与 `media8.../playlist.m3u8` 直链已失效（旧直链返回 401）。新版 `/embed/{slug}` 改为 `const play = {"s":slug,"n":nonce}`，需 `POST /p/t/{slug}`（body `{"n":nonce}`）换取 `{"u":"/p/{token}"}` 并保存响应 `Set-Cookie: lxp=...`；随后携带该 Cookie 请求 `/p/{token}` 才返回 `#EXTM3U` 播放列表（无 Cookie 403），分片指向 `media7.ltxjav.com`。新版示例见 [embed-player.html](ltx-fixtures/embed-player.html)。

### 3. HTTP 请求头、防盗链与时效限制实测

我们对 `/embed/{slug}`、`playlist.m3u8`、`.ts` 分片以及两种封面图做了无 `Referer` 与异域 `Referer: https://example.com/` 的对照测试：

| 目标资源 | 无 Referer | 异域 Referer (`example.com`) | 是否需要 Cookie / Origin | 链接时效 / Token | 实测响应关键头 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **`https://ltxjav.com/embed/{slug}`** | `200 OK` | 未阻止（但 `X-Frame-Options: SAMEORIGIN` 仅限制浏览器跨域嵌框） | 无需 Cookie；正常 UA 即可 | 无时效参数 | `X-RateLimit-Limit: 60` |
| **`https://media8.ltxjav.com/videos/{slug}/playlist.m3u8`** | `200 OK` | `200 OK` | **均不需要** | **无签名 / 无过期时间参数** | `Content-Type: application/vnd.apple.mpegurl`, `Cache-Control: max-age=14400`, `Vary: Origin`, Cloudflare `HIT` |
| **`https://media8.ltxjav.com/videos/{slug}/segment_000.ts`** | `200 OK` | — | **均不需要** | **无签名 / 无过期时间参数** | `Content-Type: video/mp2t`, `Accept-Ranges: bytes` |
| **封面大图 (`https://media6.ltxjav.com/poster/{slug}/cover.jpg` 等)** | `200 OK` | `200 OK` | **均不需要** | 无 | `Server: BunnyCDN-*`, `Access-Control-Allow-Origin: *`, `Cache-Control: max-age=2592000` |
| **列表缩略图 (`https://ltxjav.com/thumbnail/{slug}/cover.webp`)** | `200 OK` | `200 OK` | **均不需要** | 无 | `Server: cloudflare`, `Cache-Control: public, max-age=2592000` |

**客户端请求头建议**：
- 尽管目前媒体 CDN（`media8`、`media6`）和主站均**未强制校验 `Referer` / `Origin` / `Cookie`**，也无 Cloudflare 质检拦截，但建议客户端在请求主站 HTML/API 与播放 HLS 时仍统一携带：
  - `User-Agent`: 标准移动端或桌面端 Chrome UA
  - `Referer`: `https://ltxjav.com/`（访问 `/embed/{slug}` 时可用 `https://ltxjav.com/video/{slug}`）
- **注意限流**：主站 API（`/videos/list` 60 次/分钟、`/search/list` 30 次/分钟）与 `/embed/{slug}`（60 次/分钟）均有速率限制头 `X-RateLimit-Limit`，客户端需控制并发预加载数量，避免列表页批量预请求 `/embed/{slug}` 触发 429。

### 4. 详情页关键数据结构与选择器

#### (1) 详情页 HTML 关键选择器

- **标题**：`div.deck-main h1`
- **浏览数与发布时间**：`div.deck-main h1` 所在行下方的 `div.text-on-surface-faint`，含 `<time datetime="...">`
- **主女优**：`div.idol-row a[href^="/idol/"]`（头像 `img[src]`，名称 `div.text-sm.font-bold`）
- **合作女优**：`div.crew-row a.crew-chip`
- **属性键值对（Code / Released / Label / Series / Director / Restored with / Type / Studio）**：
  - `div.prop-row .prop-group`：首个 `span` 为键名（如 `Code:`、`Released:`、`Label:`、`Series:`、`Director:`、`Type:`、`Studio:`），后续 `span` 或 `a` 为对应值/链接。
- **大类 (`Category:`) 与 标签 (`Tag:`)**：
  - `a.pill-tag[href*="?cat="]`（分类）
  - `a.pill-tag[href*="?tag="]`（标签）
- **相关推荐 (`More videos`)**：`aside.deck-side .deck-list a.vid-card`

#### (2) 实测抓到的 JSON-LD 与内联 `video` 对象样例（已脱敏）

详情页 `<head>` 中提供标准 Schema.org `VideoObject`：
```json
{
  "@context": "https://schema.org",
  "@type": "VideoObject",
  "name": "[Jasna LTX Restored NHDTC-222] [...脱敏视频标题...]",
  "url": "https://ltxjav.com/video/nhdtc-222",
  "thumbnailUrl": "https://ltxjav.com/thumbnail/nhdtc-222/cover.webp",
  "uploadDate": "2026-11-29T08:02:23+00:00",
  "duration": "PT2H50M25S",
  "embedUrl": "https://ltxjav.com/embed/nhdtc-222",
  "allowEmbed": false,
  "isFamilyFriendly": false,
  "creator": [
    {"@type": "Person", "name": "Asami Mizuhata", "url": "https://ltxjav.com/idol/asami-mizuhata"},
    {"@type": "Person", "name": "Hibiki Amamiya", "url": "https://ltxjav.com/idol/hibiki-amamiya"},
    {"@type": "Person", "name": "Hina Yui", "url": "https://ltxjav.com/idol/hina-yui"}
  ]
}
```

详情页内联 `<script>` 中的 `const video = {...}` 与 `/videos/list`、`/search/list`、`/idol/media` 返回的单项结构**完全一致**：
```json
{
  "slug": "nhdtc-222",
  "title": "[Jasna LTX Restored NHDTC-222] [...脱敏视频标题...]",
  "user_name": "asami-mizuhata",
  "is_following": false,
  "idol_name": "Asami Mizuhata",
  "avatar": "/avatars/asami-mizuhata.webp",
  "likes": null,
  "likes_label": null,
  "followers": null,
  "followers_label": null,
  "dur": "2:50:25",
  "views": "211",
  "views_label": "211 views",
  "ago": "8 hours ago",
  "published_iso": "2026-11-29T08:02:23+00:00",
  "player": "https://media6.ltxjav.com/poster/nhdtc-222/cover.jpg",
  "thumbnail": "/thumbnail/nhdtc-222/cover.webp",
  "desc": "",
  "is_bookmarked": false
}
```

`/videos/list` 完整分页响应外层结构：
```json
{
  "items": [ /* 上述 video 对象数组，每页最多 32 条 */ ],
  "totalPages": 114,
  "total": "3617",
  "title": "JAV Videos: New Releases by Idol, Studio & Genre",
  "seo": {
    "title": "JAV Videos: New Releases by Idol, Studio & Genre — LtxJav",
    "description": "Stream the newest JAV videos on LtxJav. Filter by idol, studio, genre and length."
  }
}
```

`/embed/{slug}` 核心 HTML 与提取目标片段：
```html
<div id="embedFrame">
  <img id="vidPoster" src="https://media6.ltxjav.com/poster/91kcm-145/poster.jpg" ...>
  <div id="vidPlayer" style="position:relative;width:100%;height:100%"></div>
</div>
<script src="https://ltxjav.com/vendor/jwplayer/jwplayer.js?v=1794155143"></script>
<script>
  jwplayer.key = "...";
  jwplayer('vidPlayer').setup({
    file: "https:\/\/media8.ltxjav.com\/videos\/91kcm-145\/playlist.m3u8",
    ...("https:\/\/media8.ltxjav.com\/videos\/91kcm-145\/playlist.m3u8".includes('.m3u8') ? { type: 'hls' } : {}),
    image: "https:\/\/media6.ltxjav.com\/poster\/91kcm-145\/poster.jpg",
    ...
  });
</script>
```
- 注意：`/embed/{slug}` 中 `player`/`image` 字段有时为 `cover.jpg`（如 `nhdtc-222`），有时为 `poster.jpg`（如 `91kcm-145`），客户端应直接取响应中的 `player` / `image` 字段，不要写死文件名。

---

## 四、页面排版差异与特殊元素排查

### 1. 广告位、弹窗拦截与风控脚本情况

| 检查项 | 实测情况 |
| :--- | :--- |
| **第三方广告 / 横幅 / 悬浮广告** | **目前全站未发现任何第三方广告脚本、横幅广告位或播放器贴片广告**。站内仅接入了延迟加载的 Google Analytics (`gtag/js?id=G-WRHKF2SDLM`)。 |
| **年龄确认弹窗 (Age Gate)** | **无阻塞弹窗**。仅在 `<meta name="rating" content="RTA-5042-1996-1400-1577-RTA">`、HTTP 响应头 `Rating` 与页脚展示 RTA 合规徽章，无需点击确认即可访问。 |
| **透明遮罩 / 点击劫持** | **无**点击劫持或透明遮罩跳转脚本。 |
| **右键与快捷键拦截** | 详情页与 `/embed/*` 均注入了内联拦截脚本：`contextmenu` 在非 `a[href]` / `input` / `textarea` 目标上 `preventDefault()`；`keydown` 在捕获阶段拦截 `F12`、`Ctrl/Cmd+Shift+I/J/C/K/E/U` 与 `Ctrl/Cmd+U/S`。仅影响浏览器交互，不影响客户端直接 HTTP 请求。 |
| **DevTools 防调试检测** | **2026-12 新增**。`/embed/*` 通过 `player.js` 暴露的 `window.lxd` 检测调试器，命中后移除播放器并显示 `Please close the developer tools to watch this video.`，详见下方「1.1」。 |
| **功能性遮罩/弹窗节点** | 仅存在正常 UI 交互节点：`#drawerOverlay` / `#drawer`（移动端抽屉菜单）、`#findOverlay`（移动端全屏搜索栏）、`#vidFltModalOverlay` / `#vidFltModal`（移动端筛选底部弹层）。 |

#### 1.1 2026-12 新增的 DevTools 检测与绕过方式（实测）

**加载链路**：详情页 iframe 加载 `/embed/{slug}` → `/vendor/jwplayer/jwplayer.js` → `/player.js?v=...`（混淆脚本，向 `window` 暴露 `lxq` 取流函数与 `lxd` 检测函数）→ 内联引导脚本。

**检测流程**：

1. 内联引导脚本先执行 `const closed = window.lxd ? lxd(onInspect, caught ? 3000 : 0).then(...) : Promise.resolve();`，`fetchSource()` 中 `await closed` 后才请求 `/p/t/{slug}?b=1` 获取播放源。
2. `lxd` 创建一个 Blob Worker（内嵌脚本）：先 `postMessage(1)`，紧接着执行 `debugger;`，随后对 500 个键的对象数组做 `console.table` / `console.log` 计时并 `postMessage([x, y])`。
3. **DevTools 打开时** Worker 在 `debugger` 处被暂停，无法回报结果；主线程约 2~3 秒后判定命中，调用 `onInspect(true)`：
   - 移除 `jwplayer('vidPlayer')` 实例，向 `#embedFrame` 追加 `#inspectNote` 显示 `Please close the developer tools to watch this video.`（`ja` / `ko` 有对应译文）；
   - 上报 `POST /p/t/{slug}?i=1`（正常取流为 `?b=1`），写入 `sessionStorage.mzInspect=1`，不再请求视频源。
   - **播放过程中（`granted=true`）才命中时**：除上报外还会记录续播点；若距上次续播超过 15 秒，则执行 `window.parent.location.reload()` 刷新整个详情页（表现为“一打开 DevTools 播放器/页面就重载”）；关闭 DevTools 后 Worker 恢复执行并触发 `onInspect(false)`，再通过 `location.replace(resumeUrl())` 带 `?t=秒数` 重载 iframe 续播。
4. 另一条主线程 `console.table` 耗时分支（单次耗时 > 12ms 且 ≥ 8 倍 `console.log` 耗时，连续命中 6 次触发）仅在 `!window.chrome && !navigator.webdriver` 时执行；**真实 Chrome 中因 `window.chrome` 存在被跳过，实际生效的是 Worker `debugger` 路径**。
5. 命中过一次后 `sessionStorage.mzInspect=1` 会让下一次加载传入 `delay=3000`，即使未再检测到调试器也会延迟 3 秒再放行。
6. 抓包时出现的 `static.cloudflareinsights.com/beacon.min.js/vce7018...` 是 Cloudflare Insights 统计脚本，与检测无关。

**影响范围**：

- 仅当浏览器/WebView 附加了调试器（DevTools 打开，或 WebView 通过 `chrome://inspect` 附加调试）时触发；未附加调试器时 Worker 的 `debugger` 不暂停，播放正常。
- 客户端原生链路（直接 HTTP 请求 `/embed/{slug}` 解析，不执行页面 JS）不受影响；若通过 WebView 加载 `/embed/*` 并在 `chrome://inspect` 中附加调试器，也可能命中该检测（未单独实测，排查 WebView 问题时需留意）。

**绕过方式（2026-12-25 实测有效）**：

1. **油猴脚本（推荐）**：仓库内 [`scripts/ltxjav-devtools-bypass.user.js`](../../../scripts/ltxjav-devtools-bypass.user.js)（v1.1.0），`@match https://ltxjav.com/*`、`@run-at document-start`、`@grant none`，同时作用于详情页父文档与 `/embed/*` iframe：
   - **解除 F12 / 右键拦截**：在 `window` 捕获阶段（早于站点的 `document` 捕获监听器）对 `F12`、`Ctrl/Cmd+Shift+I/J/C/K/E/U`、`Ctrl/Cmd+U/S` 调用 `stopImmediatePropagation()`（不调用 `preventDefault()`），站点拦截器收不到事件，浏览器默认行为不受影响；`contextmenu` 同样截停，恢复原生右键菜单（可右键 → 检查 打开 DevTools）。
   - **主方案（占住 `window.lxd`）**：用访问器属性占住 `window.lxd`，setter 吞掉 `player.js` 的赋值，getter 返回 `() => Promise.resolve()`。内联脚本执行 `window.lxd ? lxd(...) : Promise.resolve()` 时直接得到已完成的 Promise，`onInspect` 不会被调用，`lxq` 取流逻辑不受影响。
   - **兜底方案（拦截检测 Worker）**：若 `lxd` 未被主方案拦截（例如脚本注入晚于页面脚本或站点更换全局名），包装 `Blob` / `URL.createObjectURL` / `Worker`，识别同时包含 `debugger` 与 `console.table` 的 Worker 脚本并替换为普通对象的假 Worker，每次 `postMessage` 立即回 `[0, 0]`，主线程拿不到“被 DevTools 暂停”的结果，不会触发 `onInspect`。
   - 注意：油猴脚本只对**安装/更新后新加载的页面**生效。若页面在脚本生效前已开始播放，打开 DevTools 仍会触发真实检测并整页刷新一次，刷新后即恢复正常；安装或更新脚本后请先刷新一次视频页。
2. **DevTools Local Overrides（不装扩展）**：DevTools → Sources → Overrides 选择本地文件夹并允许访问 → 在文件树中对 `player.js?v=...` 执行「Save for overrides / 保存以供替换」→ 在文件末尾追加以下片段并保存，刷新页面即可（Overrides 仅在 DevTools 打开时生效，恰好匹配使用场景；若站点更新导致 `?v=` 查询串变化需重新保存）：

   ```js
   ;try{Object.defineProperty(window,'lxd',{value:function(){return Promise.resolve();},writable:true,configurable:true});}catch(e){try{window.lxd=function(){return Promise.resolve();};}catch(e2){}}
   ```

**验证记录**：在真实 Chrome 中通过 CDP 验证：

| 场景 | 结果 |
| :--- | :--- |
| 无绕过 + 模拟「Worker 在 `debugger` 处暂停」 | 复现提示文案、`sessionStorage.mzInspect=1`、请求 `/p/t/ssni-833?i=1`、无 `.ts` 分片 |
| 油猴脚本 + 模拟「Worker 在 `debugger` 处暂停」 | 无提示、`lxd` 为占位函数、正常请求 `/p/t/ssni-833?b=1` 并加载 `.ts` 分片 |
| 仅保留 Worker 兜底层（真实 `lxd` 运行） | 检测 Worker 被替换为假 Worker（每次 `postMessage` 回 `[0, 0]`），无提示、正常请求 `/p/t/ssni-833?b=1` 并加载 `.ts` 分片 |
| Local Overrides 改写 `player.js` | 同油猴脚本，正常取流播放 |
| 快捷键 / 右键 | 无脚本时 `F12`、`Ctrl+Shift+I`、`contextmenu` 均被站点 `preventDefault()`；加脚本后均不再被拦截 |

> 维护提示：绕过脚本依赖全局名 `window.lxd`、`/embed/*` 的内联引导结构，以及检测 Worker 的 `debugger` + `console.table` 特征；若站点改版（如更换全局名或检测逻辑），需重新抓取 `/embed/{slug}` 与 `player.js` 核对。

### 2. 客户端适配需要注意的非标准布局与细节差异

1. **封面图懒加载与 `onerror` 隐藏机制**：
   - 首页 `#restoredRow`、`#uncensoredRow` 以及 `#topIdolsRow` 的图片使用 `data-src` 而非 `src`。若直接解析 `img[src]` 会漏掉整个板块的封面图。
   - 封面路径存在 `/thumbnail/{slug}/cover.webp` 与 `/thumbnail/{slug}/thumbnail.webp` 两种命名，且 `media6.ltxjav.com` 高清海报存在 `cover.jpg` 与 `poster.jpg` 两种命名。
2. **详情页播放器的双层遮挡（若使用 WebView 嵌入网页）**：
   - 详情页 `.watch .deck-main` 中，`#vidFrame` 初始设置了 `style="...;opacity:0"`，表面盖了一层 `#vidPoster`；直到 iframe 内部 JWPlayer 触发 `ready` 并通过 `window.parent.postMessage({ mzPlayer: 'ready' }, location.origin)` 通知父页面（或超时 4 秒 / 15 秒兜底）才会显示播放器。
   - **因此推荐 Android 客户端直接走原生解析链路（请求 `/embed/{slug}` 提取 `playlist.m3u8` 交给 ExoPlayer/Media3 播放），不要用 WebView 套壳加载详情页**；且 `/embed/{slug}` 带 `X-Frame-Options: SAMEORIGIN` 与 CSP `frame-ancestors 'self'`，也禁止跨站 iframe 嵌入。
3. **JSON API 优先策略**：
   - 由于站点已直接暴露干净的 JSON 接口（`/videos/list`、`/search/list`、`/idols/list`、`/idol/media`），客户端适配器在列表翻页、筛选、搜索、女优作品加载场景**可直接消费 JSON API**，仅首页板块需要解析 `/` 的 SSR HTML（或直接以 `/videos/list` 替代），解析成本极低、稳定性远高于纯 HTML 刮削。
4. **标题编号规律与无演员卡片**：
   - 影片标题通常以 `[Jasna LTX Restored CODE]` 或 `[CODE]` 开头，可正则提取番号，但部分详情页（如国产无码 `91kcm-145`）**没有 `div.idol-row` 演员节点**，JSON 中 `user_name` / `idol_name` 为空字符串 `""`、`avatar` 为 `null`，客户端解析时需做空值兼容。
5. **相对时间与绝对时间**：
   - JSON 中的 `ago` 为英文/本地化相对时间，建议客户端优先使用 `published_iso`（ISO-8601 格式）进行统一解析与格式化。

---

## 五、客户端适配约束与约定（补充记录）

### 1. 封面图来源约束：复用原 App 中 `123av` 封面逻辑，暂不采用 LtxJav 自有封面

后续开发 `ltxjav.com` 数据源适配器时，**明确约定暂不采用 LtxJav 站点自身返回的封面图 URL**（即不使用列表的 `/thumbnail/{slug}/cover.webp`、`/thumbnail/{slug}/thumbnail.webp` 以及详情/内嵌页的 `https://media6.ltxjav.com/poster/{slug}/cover.jpg`、`poster.jpg`），而是**复用原 App 中 `123av` 的封面获取逻辑与来源**填充 `Video.coverUrl`：

1. **原 App `123av` 封面获取逻辑参考**（当前仅调研记录，未做代码修改）：
   - **列表卡片封面**：见 `app/src/main/java/com/av123/video/data/source/JsoupVideoDataSource.kt`（`parseCard` / `parseFeatured`）与 `JsoupSiteConfig.kt`，从 `123av` 页面卡片选择器 `.card__img`（`cardImg`）或轮播 `.featured__img`（`featuredImg`）读取 `absUrl("src")`。
   - **详情页封面**：见 `JsoupVideoDataSource.parseDetailDocument`，按 `.player` 容器 `background-image`（`parsePlayerBackground`）→ `JsoupPlayerParser` 解析出的首集 `poster` 查询参数 → `meta[property=og:image]` 顺序提取。
   - **UI 渲染与缓存**：最终统一写入 `Video.coverUrl`，由 `VideoCover`（`VideoCards.kt`）通过 Coil 加载；若 `coverUrl` 为空则展示波纹占位（`shimmerPlaceholder()`）。
2. **与 LtxJav 数据的对接方式（已通过 `snos-461` 实测验证）**：
   - 两站视频标识存在 **1:1 `slug` 对应关系**：例如 `https://ltxjav.com/video/snos-461` 与 `https://123av.com/cn/v/snos-461` 为同一部影片，且 LtxJav 其它有码/LTX 修复版视频的 `slug`（如 `nhdtc-222`、`cawd-400`）与标题前缀 `[Jasna LTX Restored CODE]` 提取出的番号也一致。
   - **不能静态硬拼封面图床 URL**：实测 `123av` 的封面地址格式为 `https://icdn.123av.me/img2/s500/b3/snos-461/cover.jpg?6b0c1825`，路径中包含两段式目录哈希（如 `b3`）与查询参数，且 `<meta property="og:image">` 为站点 Logo（`logo-square.png`），因此必须走 `123av` 页面解析。
   - **推荐复用路径**：直接按 `{slug}` 拼接 `123av` 详情路径（`${baseUrl}${localePath}/v/${slug}`）请求文档并调用 `parsePlayerBackground(doc)`（必要时回退 `123av` 搜索接口或 `-uncensored-leaked` 等版本后缀），即可拿到 `123av` 封面写入 `Video.coverUrl`（不采信 LtxJav JSON 中的 `thumbnail` / `player` 字段）。
3. **实现时需提前处理的边界情况**：
   - **未命中 `123av` 的条目**：LtxJav 的 `Uncensored` / `Chinese AV` 板块（如 `91kcm-145`、`ed-24` 等）或部分冷门番号在 `123av` 上可能无对应条目；在严格遵守“暂不采用 LtxJav 自有封面”的约束下，未命中时应将 `coverUrl` 置空交由 `VideoCover` 显示占位（或待后续明确是否允许将 LtxJav 封面仅作为无结果时的兜底）。
   - **并发与缓存控制**：`/videos/list` 每页返回 32 条视频，列表渲染时切勿对 32 条视频同步无缓存并发请求 `123av`；建议按 `code` 做内存/本地封面映射缓存（例如借助现有缓存或按可见卡片懒解析），避免触发站点限流或拖慢首屏加载。
