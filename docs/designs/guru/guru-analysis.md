# Guru (`https://www.guru.porn`) 客户端适配技术调研报告（v2 全面复核版）

> 初版调研：2026-12-11；**v2 全面复核：2026-12-17**
> 复核方式：`agent-browser`（真实 Chromium 159）逐项点击遍历 + Python `requests` / `curl` 原始 HTTP 复测；出口为美国（`CF-RAY: …-LAX / SJC / BOS / PDX`）。
> 调研范围：仅做只读网络探测与 DOM / 接口分析，**未修改任何项目源码**。
> 参考基准：[SiteRegistry.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/SiteRegistry.kt)、[HostAllowlist.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/HostAllowlist.kt)、[VideoDataSource.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/VideoDataSource.kt)、[JsoupSiteConfig.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/JsoupSiteConfig.kt)、[JsoupPlayerParser.kt](file:///c:/code/123_android/app/src/main/java/com/av123/video/data/source/JsoupPlayerParser.kt)、[site-config.json](file:///c:/code/123_android/app/src/main/assets/site-config.json)。
> 脱敏样本：[`docs/designs/guru/guru-fixtures/`](file:///c:/code/123_android/docs/designs/guru/guru-fixtures/README.md)

---

## 0. 结论速览（v2）

| 结论 | 说明 |
| --- | --- |
| **CMS 类型** | Kernel Video Sharing（KVS）定制主题，服务端直出（SSR），Vue 仅做局部挂载（`data-v-*`） |
| **反爬强度** | **低**。Cloudflare 只做前置代理，无 JS 挑战 / Turnstile / 5 秒盾；无年龄确认弹窗；无 UA 过滤；无 Cookie 也可抓全部 HTML |
| **抓流难度** | **低**。详情页 `<video>` 内多个 `<source>`（2–3 档）直出**渐进式 MP4**，无 HLS、无 JS 混淆、无第三方播放 iframe |
| **唯一的硬门槛** | `/get_file/...` 需要三件套：①页面内联的 `v-acctoken` ②会话 cookie `kt_acctoken`（**缺失时 10/10 全部 403**）③**Referer 为空或 `*.guru.porn`**（外站 Referer → 403） |
| **时效签名** | `v-acctoken` 由边缘节点下发，跨节点 / 跨天会变；302 后的 CDN 直链**签名 + 绑客户端 IP + 约 1 小时 TTL** |
| **推荐方案** | `resolveDirectPlayback()` 轻量直解，**不需要** `M3U8CaptureWebView` / 媒体嗅探；必须把详情页响应的 `kt_acctoken` 透传给播放器并让其自行跟随 302 |
| **真实 JSON 接口** | 初版称「无 JSON API」不准确：`/search_suggestion.php?query=&lang=` 返回真实 JSON（自动补全，20 条/次，含演员/分类/频道/网络四组）；另有 `?mode=async&format=json&action=rate` 投票 JSON。普通页面 `format=json` 仍被忽略 |
| **规模（2026-12-17）** | 视频约 **161,828**（`/latest-updates/` 6,474 页 × 25，末页 3 条）；分类 354；标签 **1,985**；演员约 23,110（771 页）；站点 1,011（34 页）；网络无索引；sitemap 共 374 个子图 |
| **首页板块标题** | 区块 `#list_videos_videos_watched_right_now` 实际标题是 **“Full Porn”**（15 卡）；`#list_videos_most_recent_videos` 标题是 **“Most Recent Full Porn”**（25 卡 + 分页） |
| **最容易踩的坑** | ① 搜索分页**不是全失效**：`/search/{kw}/{n}/` 可用，但第 1 页分页链接指向坏路由 `/search/2/?q=kw` ② 分页容器 `current` 属性在第 2/3 页仍是 `1`，必须读 `a.current` ③ `/models/top-rated/`、`/sites/top-rated/`、`/sites/most-popular/` 是**坏路由**，会返回全站视频榜 ④ 404 分三种模板 ⑤ 封面懒加载属性有 `data-src` / `data-original` / `src` 三种 ⑥ 列表页没有 `div.new_page`，是 `#list_videos_common_videos_list` |

### 0.1 相对初版的关键纠正（先看这里）

| # | 初版结论 | v2 复测结论 | 证据 |
| --- | --- | --- | --- |
| 1 | 搜索分页**完全失效**，`/search/lily/2/` 与第 1 页相同 | **错误**。`/search/{kw}/{n}/` 分页有效：第 1–27 页两两无重叠，末页 6 条，第 28 页 404；排序+分页 `/search/{kw}/latest-updates/{n}/` 也有效。失效的只是查询参数形式 `/search/{n}/?q=kw`、`?page=2`；且**第 1 页自带的分页链接恰好指向坏形式**，第 2 页起链接才变成 `/search/{kw}/3/` | §2.5 |
| 2 | `/models/` 分页器指向 `/rss/models/{n}/` | **已过时**。当前 `/models/` 分页链接为 `/models/{n}/`；`/rss/models/{n}/` 仍可访问且与 `/models/{n}/` 返回完全相同的 HTML（别名，不是 RSS） | §2.6 / §2.10 |
| 3 | 分页容器 `current="N"` 可直接读 | **不可靠**。`/latest-updates/2/`、`/3/` 的 `div.pagination[current]` 仍为 `1`；`a.current` 文本才正确（2、3） | §2.3 |
| 4 | `.views` 是原始整数（`254`） | **不完整**。低播放量为整数（`41`、`351`），高播放量为缩写（`75K`、`7.9K`、`2.0K`、`1.7K`）；详情页同样缩写。两种都要解析 | §2.7 |
| 5 | 整站没有绝对发布时间 | **错误**。详情页 JSON-LD `VideoObject.uploadDate` 给出绝对日期（如 `2024-05-31`、`2026-12-15`）；可见文案才是相对时间。但 JSON-LD `duration` 是坏的（恒为 `PTHMS`） | §2.8 |
| 6 | async `from=26` 直接挂起超时，只能 `from=1` | **错误**。`from` 是**页码**（`from=2` 与第 2 页完全一致，`from=26` 与第 26 页完全一致），`from=26` 0.5 s 正常返回；片段是完整 `#list_videos_common_videos_list` 块（约 90–125 KB），不是 6.6 KB | §2.4 |
| 7 | `/get_file` 不带 cookie 约 1/3 概率 403 | **已变化**：不带 `kt_acctoken` **10/10 全部 403**；带 cookie 5/5 全部 302。且「无 `v-acctoken` 连接挂起」实测为**立即 403** | §1.4 |
| 8 | 页面响应极慢（40–60 s）、约 1/3 断连 | **当前不可复现**。14 个不同页面：最短 0.43 s、中位 0.56 s、最长 1.66 s、失败 0；gzip 后约 46.7 KB。仍建议保留 20–30 s 超时与重试兜底 | §1.2 / §6.3 |
| 9 | `/js/main.js` 无 Referer 会挂起超时 | **当前不可复现**。JS / CSS 带不带 `Referer` 均 200（约 1.0–1.3 s） | §1.2 |
| 10 | 整站无 JSON API | **不准确**。`/search_suggestion.php` 返回 `application/json`；`?mode=async&format=json&action=rate` 也返回 JSON | §2.5 / §2.8 |
| 11 | 分类索引 15 页 / 354 分类 / 25 个每页 | **错误**。`/categories/` 每页都直接列出全部 354 个分类（A–Z 分组）；`/categories/2/` … `/15/` 与第 1 页**逐条完全相同**（伪分页），仅 `h1` 多了 “Page N” | §2.6 |
| 12 | 演员/站点索引排序链接都可用 | **错误**。`/models/top-rated/` 返回全站 Top Rated **视频**榜（canonical `/top-rated/`，25 卡，6474 页）；`/sites/top-rated/` 同样返回全站 Top Rated 视频榜；`/sites/most-popular/` 返回全站 Popular 视频榜。可用的只有 `/models/title/`、`/models/total-videos/`、`/sites/title-az/`、`/sites/title-za/`、`/sites/total-videos/` | §2.4 |
| 13 | `sectionSelector = div.new_page`、`cardSelector = div.item` | **不够用**。`div.new_page` 只存在于首页；列表页统一是 `#list_videos_common_videos_list`（搜索为 `#custom_list_videos_videos_list_search_result`）。`div.item` 在详情页会误中 `.video-info .item`（分类行容器），卡片必须限定在 `.thumbs.list-videos > .item` 等容器内 | §4.2 |
| 14 | Cookie 横幅默认 `hidden`、无需处理 | **半对**。服务端 HTML 确实带 `hidden`，但 `main.js` 会在真实浏览器中移除 `hidden`（除非已有 `cookiesBanner` cookie 或语言为 `de` / `fr`）；点击 OK 写入 `cookiesBanner=true`。纯 HTML 解析不受影响，WebView 会看到横幅 | §1.3 |
| 15 | 4K 角标 `.k4` 仅作参考 | 大样本验证 **`.k4` 与 2160p 档位强相关**：42/42 有 `.k4` 的视频详情页含 `2160p`；16/16 无 `.k4` 的只有 `720p/480p`（latest 第 2 页 25 卡 + `categories/anal` 25 卡 + `search/lily` 8 卡，0 例外） | §3.3 |
| 16 | `/get_related_videos.php` 每次 11 条 | **已变化**：每个片段 15 个 `.item`，其中混有 1 个 `.ourdreamai-native` 广告卡 → 14 张视频卡；`offset=45` 片段为 4 个 `.item`（1 广告 + 3 视频卡），`offset=60` 空响应。SSR 14 张视频卡，三次加载后累计 45 张（去重 41 条）；前端 `offset >= 48` 后停止加载 | §2.8 |
| 17 | `/latest-updates/` 时间筛选页正常分页 | **分页异常**：`this-week` / `this-month` 第 1 页分页器写 1–4 页，但第 2 页分页器只有 1–2，第 3/4 页直接硬 404；`3-days` / `3-months` / `6-months` 只有 2 页且第 2 页与第 1 页重叠 11 条（第 2 页首条 = 第 1 页第 15 条），且 `3-months` / `6-months` 实际只返回最近 2–3 天的视频 | §2.4 |

---

## 1. 域名、HTTP 行为与反爬

### 1.1 域名资产与重定向实测

| 角色 | 实测地址 / URL 模式 | 状态 | 说明 |
| --- | --- | --- | --- |
| 主站 | `https://www.guru.porn/` | `200` | `server: cloudflare`、`cf-cache-status: DYNAMIC`、`x-frame-options: SAMEORIGIN` |
| 裸域 | `https://guru.porn/` | `301` → `https://www.guru.porn/` | 统一固定 `baseUrl = "https://www.guru.porn/"` |
| 明文 HTTP（www） | `http://www.guru.porn/` | `200` | **不做 HTTPS 强制跳转**；App 只放行 HTTPS 即可 |
| 明文 HTTP（裸域） | `http://guru.porn/` | `301` → `https://www.guru.porn/` | — |
| 移动站 | `https://m.guru.porn/`、`http://m.guru.porn/` | 无响应 / 代理 502 | **没有独立移动站**，移动 UA 与桌面拿到同一份 SSR HTML |
| 去尾斜杠 | `/zh`、`/latest-updates` | `301` → `/zh/`、`/latest-updates/` | 所有路由必须带尾斜杠 |
| index | `/index.php` | `200`（final `/`） | 等价首页 |
| 图片 / 封面 CDN | `https://img.guru.porn/{group}/{videoId}/{size}/1.jpg` | `206`（Range 可用） | `group` = `videoId` 向下取整到千位（`93788111` → `93788000`）；`size` 见 §3.6 |
| 悬停预览片 CDN | `https://cast.guru.porn/preview/{videoId}.mp4` | `206` | 卡片 `data-preview` 属性；无防盗链 |
| 演员头像 | `https://www.guru.porn/contents/models/{modelId}/{modelId}-{hash}.png` | `200` | **与主站同源**；实测 `{modelId}.jpg` 旧命名返回 404（软 404 页），不要用 |
| 播放页（embed） | `https://www.guru.porn/embed/{videoId}/` | `200`（约 3.7–4.1 KB） | **只认数字 ID**；`/embed/{slug}/` → 软 404 |
| 视频流源站 | `https://www.guru.porn/get_file/0/{token}.mp4/?v-acctoken={token}` | `302` → CDN | `Accept-Ranges` / 302 跟随均正常 |
| 视频流 CDN | `https://d{6位数字}.fpvcdn.com/key=…,end=…,ip=…,country=…,speed=…,buffer=…,reftag=…` | `206` | 每部视频 / 每档位 CDN 子域可能不同；`Server: Angie`；`Access-Control-Allow-Origin: *` |
| 广告 / 原生推荐 | `a.labadena.com`、`svc.velvetloom.net`、`static.adplsr.com`、`cdn.tapioni.com`、`en.elowriderst.com`、`s.smartfloralab.com`、`track.lovescape.link` | — | 全部为 iframe / JS / 外链，**解析时整体剔除**；播放器本身无第三方 iframe |
| 统计 | `mc.yandex.ru` / `mc.yandex.com`、`www.googletagmanager.com`（`G-MK1YWZL0SF`）、`static.cloudflareinsights.com` | — | 无需进白名单 |
| 站外友链 | `theporndude.com`、`www.rtalabel.org`、`xjav.tube` | — | 仅页脚 |

### 1.2 响应头、压缩与静态资源

- 协议 **HTTP/1.1**；`Content-Type: text/html; charset=utf-8`；`Accept-Encoding: gzip` 生效：列表页未压缩约 300 KB → gzip 约 **46.7 KB**（压缩比约 6.4×）。
- `cache-control: no-store, no-cache, must-revalidate`、`pragma: no-cache`、`expires: 1981`；HTML 不缓存，`cf-cache-status: DYNAMIC`。
- `x-frame-options: SAMEORIGIN`。
- 静态 JS / CSS 带不带 `Referer` 均 `200`（v2 复测推翻初版「无 Referer 挂起」）。
- 延迟复测（14 个不同页面，见 §6.3）：min 0.43 s / median 0.56 s / max 1.66 s，0 失败。

### 1.3 Cookie 体系与 Cookie 横幅

首页 / 列表页首次请求下发 4 个 cookie（`PHPSESSID`、`campaign_data`、`kt_referer`、`kt_acctoken`）；详情页另加 `vh`、`kt_qparams`（共 6 个）；embed 页只下发 `PHPSESSID` + `kt_acctoken`：

| Cookie | 属性 | 说明 |
| --- | --- | --- |
| `PHPSESSID` | `path=/; domain=.guru.porn; HttpOnly; SameSite=Lax` | 普通会话 |
| `campaign_data` | 至 2038 年 | 固定值 `MHxub3wwfDB8bm8%3D`，无实际作用 |
| `kt_referer` | `Max-Age=0` | 删除型占位 |
| `kt_acctoken` | `Max-Age=86400; path=/; domain=.guru.porn; Secure; SameSite=None` | **取流必需**；值 = `Base64(客户端公网 IP)`，IPv4 / IPv6 均有（实测解出 `134.195.101.197`、`2602:feda:f399:…` 等） |
| `vh` | 仅详情页；`Max-Age=604800; Secure; HttpOnly; SameSite=Lax` | 值形如 `[93788111]`（观看历史） |
| `kt_qparams` | 仅详情页；`Max-Age=86400; Secure; SameSite=None` | 值 `dir={slug}` |
| `kt_rt_theme`（JS 写） | 365 天 | `light` / `dark` 主题 |
| `kt_rt_videoQuality_{videoId}`（JS 写） | 1 小时 | 记住上次清晰度档位 |
| `kt_rt_videoTime_{videoId}`（JS 写） | — | 播放进度 |
| `cookiesBanner`（JS 写） | 点击 OK 后写入 `true` | 控制 Cookie 横幅是否隐藏 |

**Cookie 横幅真实行为**：服务端 HTML 输出 `<div class="cookiesBanner hidden">`，但 `main.js` 在 `$.cookie('cookiesBanner') == null && locale != 'de' && locale != 'fr'` 时执行 `$('.cookiesBanner').removeClass('hidden')`。因此真实浏览器（含 WebView）首次访问会看到底部横幅（文案 “We use cookies to optimize site functionality…” + OK），点击 OK 后隐藏并写 cookie；`de` / `fr` 语言不显示。纯 HTTP 解析不渲染它，也不阻断内容。

### 1.4 `/get_file` 防盗链矩阵（v2 实测）

测试对象：详情页 `ellie-nova-refuses-to-take-no-stepsis-seduction`（videoId `93788111`）的 720p 源，同一会话内连续请求：

| 条件 | 结果 |
| --- | --- |
| `kt_acctoken` cookie + `Referer: https://www.guru.porn/` | **302**（5/5） |
| `kt_acctoken` cookie，**不带 Referer** | **302** |
| 只带 `Referer: https://www.guru.porn/`，不带 cookie | **403**（10/10） |
| 既无 cookie 也无 Referer | **403** |
| 有效 cookie + 外站 `Referer: https://evil.example/` | **403** |
| 伪造 cookie（`Base64(207.32.216.109)`）、同前缀 IPv6、随机 IPv6、`Base64(8.8.8.8)`、乱码 | **403** |
| 只带 `PHPSESSID`，不带 `kt_acctoken` | **403**（2026-12-25 复测已变化：真实 `PHPSESSID` 实测 `4/4` 返回 `302`；伪造 `PHPSESSID` 或外站 Referer 仍 `403`。客户端仍须显式透传 `kt_acctoken`） |
| 去掉 query 里的 `v-acctoken`（带 cookie + Referer） | **403**（立即返回，不是挂起） |
| `HEAD /get_file/...` + cookie + Referer | **302**（与 GET 一致）；不带 cookie 的 HEAD → 403 |
| 同一页面的 2160p / 480p 源 URL + 同一 cookie | 各自 302，`reftag` 尾部为 `_2160.mp4` / `_480.mp4` |

**环境说明（重要）**：本轮测试环境出口 IPv6 会轮换，跨连接使用新获取的 cookie 偶发 403（同一 `requests.Session` 复用连接时稳定 302）；302 `Location` 里的 `ip=` 与 cookie 解出的 IP 在本环境**并不总是相同**，但服务端仍放行。结论：客户端不要把 IP 相等作为断言，只需把**取详情页那次响应里的 `kt_acctoken`** 原样透传给播放器的 `/get_file` 请求，并让播放器在**同一连接/会话**里跟随 302；若遇 403 重新拉一次详情页刷新 cookie 即可。真实手机网络 IP 稳定，成功率应更高。

### 1.5 对 `HostAllowlist.kt` 与 `HttpClient.kt` 的配置建议

```jsonc
{
  "baseUrl": "https://www.guru.porn/",
  "localePath": "/zh",
  "embedHosts": [],                 // /embed/{id}/ 与主站同源
  "mediaHosts": [
    "img.guru.porn",
    "cast.guru.porn",
    "*.fpvcdn.com",                 // 常规 Angie 节点；HostAllowlist 的 * 通配已支持
    "fpvcdn.com",                   // 新片裸域首跳（通配符不匹配裸域）
    "*.ahcdn.com"                   // IPv4 下裸域二跳（2026-12-25 真机 Media3 已验证 206）
  ],
  "allowDynamicMediaHosts": true,
  "sendSiteReferer": true           // /get_file 需要同源 Referer（空 Referer 也可，但外站必 403）
}
```

要点：

1. **`sendSiteReferer = true`**：`routeHeadersForUrl()` 注入的 `Referer: https://www.guru.porn/` 正好满足要求；对 `fpvcdn.com` 注入同源 Referer 也实测可用。
2. **必须新增 cookie 透传**：`HttpClient` 的 OkHttp 默认 `NO_COOKIES`，会把 `kt_acctoken` 丢掉 → `/get_file` 100% 403。两种补法：① 给 `OkHttpClient` 配 per-host 内存 `CookieJar`；② 从详情页响应 `Set-Cookie` 中解析 `kt_acctoken` 塞进 `PlaybackSource.headers["Cookie"]`。
3. **`HttpResponse.headers` 丢多值**：页面一次下发 4–6 个 `Set-Cookie`（`PHPSESSID`、`campaign_data`、`kt_referer`、`kt_acctoken`，详情页另有 `vh`、`kt_qparams`），`r.header("Set-Cookie")` 只拿第一个；需收集 `r.headers.values("Set-Cookie")` 或直接上 `CookieJar`。
4. **`*.fpvcdn.com`、`fpvcdn.com` 与 `*.ahcdn.com`**：常规 CDN 子域为 `d` + 6 位数字；2026-12-25 真机 Media3 实测首页最新第 1–3 条的 `720p`/`480p` 均会 302 到裸域 `fpvcdn.com` 再二跳至 `ip*.ahcdn.com`（IPv4 下 `206 video/mp4` + `ftyp` 正常，Seek 正常）。若 WebView/校验/缓存/下载路径直接接触最终重定向地址，需一并放行裸域 `fpvcdn.com` 与 `*.ahcdn.com`。
5. **超时**：建议 20–30 s + 1–2 次重试；开启 gzip（46.7 KB vs 300 KB）。
6. 图片 / 预览片完全无防盗链，也不需要 cookie。

---

## 2. 信息架构与路由全景

### 2.1 导航与首页

**侧边栏主导航**（`nav.sidebar__nav`，桌面左侧 / 移动端抽屉）：

| 文案 | 路由 |
| --- | --- |
| Top Rated | `/top-rated/` |
| Popular | `/most-popular/` |
| Latest | `/latest-updates/` |
| Categories | `/categories/` |
| Pornstars | `/models/` |
| Porn Sites | `/sites/` |
| ThePornDude | 站外 `https://theporndude.com` |

**顶栏** `header.header`：logo + 搜索框 + 语言下拉（桌面）；另有移动端搜索按钮 / 汉堡按钮。**没有二级分类横向导航**。
**头部频道标签条** `.after-header__nav` 在桌面 1280×720 下 `display:none`（移动端可见），但底部 `.seo__tags` 中同样有可点击的 `/networks/{slug}/` 链接（桌面可见）。

**首页板块**（`GET /`，共 40 张视频卡）：

1. `#list_videos_videos_watched_right_now` — 标题 **“Full Porn”**，15 张卡，无分页；**15 张封面全部走 `data-src` 懒加载**。
2. `#list_videos_most_recent_videos` — 标题 **“Most Recent Full Porn”**，25 张卡 + 分页器（指向 `/latest-updates/{n}/`，总计 6474 页）；25 张封面全部 `src` 直出。
3. `.page_desc` — SEO 文案（不要当影片简介）。
4. `.seo__tags` — “Trending Porn Searches” 标签云，`a[href="/search/{kw}/"]`，50 个左右。
5. 首页无排序下拉；标题里的 “Reset Filters” 是隐藏占位（`.js-reset_filters.hidden`）。

**分页器通用结构**：

```html
<div class="pagination" id="{blockId}_pagination" current="1">
  <ul class="pagination-inner">
    <li class="page"><a class="current" href="">1</a></li>
    <li class="page"><a href="/latest-updates/2/">2</a></li>
    <li class="jump"><a href="/latest-updates/6/">...</a></li>
    <li class="last"><a href="/latest-updates/6474/">6474</a></li>
  </ul>
  <a class="next" href="/latest-updates/2/">…</a>
</div>
```

- 当前页：读 **`li.page > a.current`**（或 `a.current` 文本），**不要读容器 `current` 属性**（第 2/3 页仍为 `1`）。
- 总页数：`li.last > a` 文本；下一页：`a.next[href]`。
- 末页条数：`/latest-updates/6474/` 3 条、`/models/771/` 10 条、`/sites/34/` 21 条、`/search/lily/27/` 6 条。

### 2.2 公共路由总表（2026-12-17 实测）

| 类别 | 路由 | 状态 | 说明 |
| --- | --- | --- | --- |
| 首页 | `/`、`/index.php` | 200 | 40 卡，见 §2.1 |
| 视频列表 | `/latest-updates/`、`/latest-updates/{n}/` | 200 | 默认最新；时间筛选 `/latest-updates/3-days/`、`/this-week/`、`/this-month/`、`/3-months/`、`/6-months/`（⚠️ 分页异常，见 §2.4） |
| 视频列表 | `/top-rated/`、`/top-rated/{n}/` | 200 | 周期 `/top-rated/today/`、`/week/`、`/month/` |
| 视频列表 | `/most-popular/`、`/most-popular/{n}/` | 200 | 周期 `/most-popular/today/`、`/week/`、`/month/` |
| 分类详情 | `/categories/{slug}/`、`/categories/{slug}/{n}/` | 200 | 默认 Most Viewed；排序见 §2.4 |
| 分类索引 | `/categories/`、`/categories/{n}/` | 200 | 每页都是全部 354 个分类（伪分页） |
| 标签索引 | `/tags/` | 200 | 1,985 个标签，无分页 |
| 标签详情 | `/tags/{slug}/`、`/tags/{slug}/{n}/` | 200 | 默认最新；排序路径不支持（`/tags/x/top-rated/` → 404） |
| 演员索引 | `/models/`、`/models/{n}/` | 200 | 30/页，771 页；筛选见 §2.4 |
| 演员详情 | `/models/{slug}/`、`/models/{slug}/{n}/` | 200 | 默认 Latest；排序 `.../most-popular/`、`.../top-rated/` |
| 演员×分类 | `/models/{model}/{category}/`、`.../top-rated/`、`.../most-popular/` | 200 | 例 `/models/ellie-nova/teen/`（6 卡） |
| 站点索引 | `/sites/`、`/sites/{n}/` | 200 | 30/页，34 页，共 1,011 站 |
| 站点详情 | `/sites/{slug}/`、`/sites/{slug}/{n}/` | 200 | 默认 Latest；`.../most-popular/`、`.../top-rated/` |
| 网络详情 | `/networks/{slug}/`、`/networks/{slug}/{n}/` | 200 | 默认 Latest；`.../most-popular/`、`.../top-rated/`；**无索引页** |
| 搜索 | `/search/`、`/search/?q={kw}`、`/search/{kw}/`、`/search/{kw}/{n}/` | 200 | 见 §2.5 |
| 搜索（无关键词） | `/search/` | 200 | “Advanced Search”，显示全部视频 24/页、6744 页；但 `/search/2/` 会把 `2` 当关键词，空结果 |
| 视频详情 | `/videos/{slug}/` | 200 | 见 §2.8 |
| Embed | `/embed/{videoId}/` | 200 | 见 §3.2；`/zh/embed/{id}/` 同样可用 |
| 自动补全 | `/search_suggestion.php?query={q}&lang={lang}` | 200 JSON | 见 §2.5 |
| 相关推荐 | `/get_related_videos.php?id={videoId}&count=15&offset={n}` | 200 HTML 片段 | 见 §2.8 |
| RSS | `/rss/`、`/rss/tags/{slug}/`、`/zh/rss/` | 200 XML | 各 12 条；`/rss/private/`、`/rss/premium/` 空 RSS；`/rss/2/` 软 404；`/rss/categories/`、`/rss/models/`、`/rss/sites/` 前缀返回 **HTML 列表页**不是 XML |
| Sitemap | `/sitemap.xml` | 200 XML | 索引 374 个子图，见 §2.10 |
| robots | `/robots.txt` | 200 | 列出大量隐藏端点，见 §2.10 |
| 静态页 | `/terms/`、`/privacy/`、`/dmca/`、`/2257/`、`/support/` | 200 | 页脚法律 / 支持页 |
| 隐藏可用 | `/private/`、`/premium/` | 200 | 空列表：“There is no data in this list.” |
| 隐藏可用 | `/upload/` | 200 | 公开上传表单（`#file-upload`、标题、`category_ids[]`、multipart `data-form="ajax-upload"`） |
| 隐藏可用 | `/feedback/` | 200 | 反馈表单片段（含 `captcha` 图片 + `message` / `email` / `code`） |
| 隐藏可用 | `/captcha/{id}/` | 200 | `image/gif` |
| 隐藏可用 | `/categories-selector/` | 200 | 2,613 个分类复选框片段（`input[type=checkbox][id^=category_]`） |
| 隐藏可用 | `/models-selector/` | 200 | 43,310 个演员复选框片段（6.66 MB） |
| 会员占位 | `/email/`、`/payments/` | 200 | 空模板（Email Confirmation / Payment Processing） |
| 会员占位 | `/logout/` | 200 → 首页 | — |
| 不存在 | `/videos/`、`/networks/`、`/channels/`、`/albums/`、`/playlists/`、`/members/`、`/my/`、`/random/`、`/random-video/`、`/api/`、`/api/videos/` | 404 软 404 | 见 §2.11 |
| 不存在 | `/login/`、`/signup/`、`/login-required/`、`/reset-password/`、`/resend-confirmation/` | 404 空体 | 0 字节 |
| 不存在 | `/upgrade/`、`/edit-profile/`、`/change-password/`、`/change-email/`、`/delete-profile/`、`/create-playlist/` | 403 空体 | 0 字节 |
| 不存在 | `/channels/{slug}/`（含搜索建议给出的 `analmom2` 等）、`/link/{id}/`、`/videos/list/`、`/redirect_cs.php`、`/player/float.php`、`/player/html.php` | 404 | 硬 404 或空体 |

> `pageContext.langUrls`（每个页面内联 JS）暴露了完整 KVS 路由模板（含 `albums` / `playlists` / `members` / `memberzone_*` / `out_sponsor` / `captcha` 等未启用路由），可用于后续版本的路由变更探测。

### 2.3 列表页统一 DOM 容器

| 页面 | 主容器 | 卡片容器 | 说明 |
| --- | --- | --- | --- |
| 首页 | `div.new_page` ×2 | `#list_videos_videos_watched_right_now_items`、`#list_videos_most_recent_videos_items`（`.thumbs.list-videos`） | 仅首页有 `.new_page` |
| latest / top-rated / most-popular / categories / models / sites / networks / tags | `#list_videos_common_videos_list` | `#list_videos_common_videos_list_items.thumbs.list-videos > .item` | 标题在 `.headline h1` |
| 搜索 | `#custom_list_videos_videos_list_search_result` | `#custom_list_videos_videos_list_search_result_items.thumbs.list-videos > .item` | body class `search_page` |
| 演员索引 | `#custom_list_models_models_list_items.thumbs.list-models > .item` | — | 每页 30 |
| 站点索引 | `#custom_list_content_sources_sponsors_list_items.thumbs.list-categories > .item` | — | 每页 30 |
| 分类索引 | `.list-categories__row`（24 个字母行：`#`、A–Z 缺 Q/X/Z） | `.list-categories__row--list > a.item` | 354 个 |
| 标签索引 | `.box > .list-tags > .margin-fix > ul.item > li > a` | — | 1,985 个 |
| 详情相关推荐 | `#list_videos_related_videos` | `#list_videos_related_videos_items > .item` | 15 个 `.item`（1 个 `.ourdreamai-native` 广告卡 + 14 张视频卡） |

### 2.4 排序与筛选矩阵

**路径式排序（SSR，直接换 URL）**

| 页面 | 默认 | 可用排序路径 | 备注 |
| --- | --- | --- | --- |
| 最新 | `/latest-updates/` | 仅时间筛选（3-days / this-week / this-month / 3-months / 6-months） | ⚠️ 时间筛选分页异常，见下方说明 |
| 高分 | `/top-rated/` | `today/`、`week/`、`month/` | 周期页 canonical 都指向 `/top-rated/` |
| 热门 | `/most-popular/` | `today/`、`week/`、`month/` | 同上 |
| 分类 | `/categories/{slug}/`（Most Viewed） | `latest-updates/`（Latest）、`top-rated/`、`most-relevant/`（`ctr`） | 排序+分页：`/categories/{slug}/top-rated/{n}/` |
| 演员 | `/models/{slug}/`（Latest） | `most-popular/`、`top-rated/` | 排序+分页同理 |
| 站点 | `/sites/{slug}/`（Latest） | `most-popular/`、`top-rated/` | 同上 |
| 网络 | `/networks/{slug}/`（Latest） | `most-popular/`、`top-rated/` | 同上 |
| 演员×分类 | `/models/{model}/{category}/`（Latest） | `top-rated/`、`most-popular/` | 例 `/models/ellie-nova/teen/top-rated/` |
| 搜索 | `/search/{kw}/`（Most Relevant） | `latest-updates/`、`top-rated/`、`most-popular/` | 排序+分页：`/search/{kw}/top-rated/{n}/` |
| 标签 | `/tags/{slug}/`（Latest） | **无**（`top-rated/`、`latest-updates/` 均 404） | 只能默认顺序 |

- 各排序结果集确实不同（`categories/anal` 默认 vs latest 重叠 1/25、vs top-rated 10/25、vs most-relevant 0/25；`search/lily` relevance vs latest 0/24、vs top-rated 2/24、vs most-popular 0/24）。
- 分类/演员/站点/网络/搜索页 canonical 都去掉排序与页码，指向基础路径。

**⚠️ `/latest-updates/` 时间筛选（v2 复测 + 2026-12-25 更新）**

- v2（2026-12-17）曾测到 `3-days`/`3-months`/`6-months` 仅 2 页且重叠 11 条、`this-week`/`this-month` 的 `/3/`、`/4/` 硬 404。
- **2026-12-25 两地复测更新**：5 个筛选第 1/2/3 页均已恢复 `200`、页码 `1–5`、`ov12=ov23=ov13=0`（`3-days/3` 仅 4 条，其余 25 条）；**但筛选语义仍失效**——5 个筛选第 1 页两两 `25/25` 完全相同，`3-months`/`6-months` 抽样 JSON-LD `uploadDate` 均为最近 1–4 天。
- 结论：客户端不要依赖 latest 时间筛选；如需时间筛选，改用全量 `/latest-updates/{n}/` + 详情页 JSON-LD `uploadDate` 本地过滤。抽查 `/top-rated/today/2/`、`/most-popular/week/2/`：第 2 页 25 条、与第 1 页 0 重叠（周期榜单分页正常）。

**索引页筛选**

- **演员索引 `/models/`**：
  - 排序：默认（`/models/`，标称 Most Viewed）、`/models/title/`（Alphabetically）、`/models/total-videos/`（Total Videos）。⚠️ `/models/top-rated/` **是坏路由**：返回全站 Top Rated 视频榜（25 卡 / 6474 页 / canonical `/top-rated/`），不要使用。
  - 国家：`?country_id={id}`（248 个，例 `2270` = United States，74 页）。
  - 字母：`?section=A` … `?section=Z`（例 `section=A` 91 页）。
  - 性别：`?gender_id=0`（Female，736 页）、`?gender_id=1`（Male，29 页）。
  - 可组合：`?section=A&gender_id=0`（88 页）。
  - 前端国家下拉带 `js-search-country` 输入框，按前缀实时过滤（纯客户端）。
  - 名字顺序 “First Name / Last Name” 是按钮（`.js-name[data-name=first|last]`），仅客户端重排，不改变 URL。
- **站点索引 `/sites/`**：
  - 默认 `/sites/`（Date of Update）、`/sites/title-az/`、`/sites/title-za/`、`/sites/total-videos/`（Many Videos，34 页）。
  - ⚠️ `/sites/top-rated/` 返回全站 Top Rated 视频榜（canonical `/top-rated/`）；`/sites/most-popular/` 返回全站 Popular 视频榜（canonical `/most-popular/`）。均**不可用**。
- **分类索引 `/categories/`**：无排序下拉；顶部有 `#categories-search`（`.js-search-categories`）实时搜索：输入 ≥3 字符或回车触发 `GET /categories/?mode=async&function=get_block&block_id=custom_list_categories_categories&q={q}`，返回分类卡片片段（含缩略图、数量、名称、链接）插入 `.search-thumb` 并隐藏 `[data-categories]`；无结果返回 `<div class="empty-content">There is no data in this list.</div>`。
- **标签索引 `/tags/`**：无筛选，纯列表。

**AJAX `get_block` 片段（v2 复测）**

```
GET /categories/anal/?sort_by=rating&block_id=list_videos_common_videos_list&function=get_block&mode=async&from=1
→ 200 text/html，约 122 KB，返回完整 <div id="list_videos_common_videos_list"> 块（25 卡 + 分页器）
```

- `sort_by` 取值：`post_date`（最新）、`video_viewed`（最多观看）、`rating`（高分）、`ctr`（最相关）、`relevance`（搜索相关）。
- **`from` 是页码**：`from=1` 与第 1 页逐条一致；`from=2` 与第 2 页完全一致；`from=26` 与第 26 页完全一致（0.5 s 返回，不再挂起）。
- 片段大小约 90–125 KB（含完整卡片内联 SVG），**不是**初版所说的 6.6 KB；整页约 300 KB 未压缩，收益有限。
- 搜索块 id 是 `custom_list_videos_videos_list_search_result`；其异步结果顺序与 SSR 默认 relevance 不同（不推荐用它替代 SSR 分页）。
- 首页块不支持 async（`block_id=list_videos_most_recent_videos&from=2` 返回 0 字节）。

### 2.5 搜索与自动补全

| 项目 | 实测结果 |
| --- | --- |
| 表单 | `<form id="search_form" action="https://www.guru.porn/search/" method="get" data-url="https://www.guru.porn/search/%QUERY%/">` + `input#search[name=q].js-autocomplete` |
| 提交 | `GET /search/?q={urlencoded}` → 200，canonical `/search/{kw}/` |
| 美化路由 | `GET /search/{kw}/`（空格用 `-`，保留大小写，如 `/search/perv-mom/`、`/search/Petite-Coco/`）✅ 与 `?q=` 结果集完全相同（24/24 重叠） |
| 每页条数 | **24**（固定） |
| 结果总数 | 页面不提供总数元素；分页器 `li.last` 给出总页数（`lily` 27 页，`lily` 实际 27×24−18=630 条） |
| 分页（正确用法） | `GET /search/{kw}/{n}/` ✅：第 1–5 页两两 0 重叠，第 27 页 6 条，第 28 页 404 |
| 分页（坏形式） | `/search/{n}/?q={kw}`、`/search/?q={kw}&page={n}` ❌ 永远重复第 1 页的 24 条 |
| ⚠️ 站点自身分页陷阱 | 第 1 页（无论 `?q=` 还是 `/search/{kw}/`）的分页链接都指向坏的 `/search/2/?q={kw}`；**从第 2 页起**链接才变成可用的 `/search/{kw}/3/`。客户端必须自行拼 `/search/{kw}/{page}/` |
| 排序 | 路径式：`/search/{kw}/latest-updates/`、`/top-rated/`、`/most-popular/`；排序+分页 `/search/{kw}/latest-updates/{n}/` 等均可用 |
| 空关键词 | `/search/` → 标题 “Advanced Search”，24 卡、6744 页（全部视频）；`/search/2/` 会把 `2` 当关键词 → 空结果 |
| 无结果 | 200 + `.empty-content` “There is no data in this list.” |

**自动补全 JSON API（初版遗漏）**

```
GET /search_suggestion.php?query={q}&lang={lang}
→ 200 application/json; charset=utf-8
```

```json
{"query":"ana","suggestions":[
  {"value":"Ana","data":{"content":"pornstars","dir":"ana","quantity":1}},
  {"value":"Ana Foxxx","data":{"content":"pornstars","dir":"ana-foxxx","quantity":275}},
  {"value":"Anal","data":{"content":"categories","dir":"anal","quantity":25582}},
  {"value":"Anal Mom","data":{"content":"channels","dir":"analmom2","quantity":207}},
  {"value":"TrueAnal","data":{"content":"networks","dir":"trueanal","quantity":326}}
]}
```

- 每次最多 **20 条**，按 `pornstars` / `categories` / `channels` / `networks` 四组各最多 5 条；`quantity` 为视频数。
- `query` 至少 1 个字符即可（`main.js` 的 `initAutocomplete()` 把 `minChars` 设为 1；页面初始内联脚本里的 `$.Autocomplete.defaults.minChars = 3` 被覆盖；浏览器实测输入 `a`/`an`/`ana` 均发请求）。
- `lang=zh` 会把分类名翻译为中文（`Anal` → `肛交`），其余组保持原名；`lang` 缺省按英文。
- 空 query 返回 `{"query":"","suggestions":[]}`。
- 点击建议直接跳对应实体页：`pornstars` → `/models/{dir}/`、`categories` → `/categories/{dir}/`、`networks` → `/networks/{dir}/`；`channels` 组虽返回数据，但 `/channels/{dir}/` 实际 404（见 §2.2）。
- 浏览器实测下拉分组标题：`Pornstars, Categories, Channels, Networks`；点击 “Ana Foxxx” 类建议会跳 `/models/ana/`。

### 2.6 实体索引与详情头部

| 维度 | 索引页 / 数量 | 详情页 | 头部 `.card` 字段 |
| --- | --- | --- | --- |
| 分类 | `/categories/`，354 个，A–Z 24 个字母行，**伪分页**（每页都 354 个） | `/categories/{slug}/` | 无 `.card`；`h1` 形如 “Most Popular Anal Full Porn” |
| 标签 | `/tags/`，1,985 个，无分页 | `/tags/{slug}/` | 无 `.card`；`h1` 恒为 “Most Recent Full Porn”（不显示标签名），`<title>` 才是 “Videos Tagged with X” |
| 演员 | `/models/`，771 页 × 30，末页 10，共 23,110；sitemap 另有 23,500 个 URL | `/models/{slug}/` | 头像 `card__avatar img.card__img`（`/contents/models/{id}/{id}-{hash}.png`）+ `h2` 名称 + 国旗链接 `/models/?country_id={id}` + 统计 `<span>35</span> Videos`、`<span>43K</span> views`（已是 K/M 缩写，勿二次格式化） |
| 站点 | `/sites/`，34 页 × 30，末页 21，共 **1,011** | `/sites/{slug}/` | 无头像；`h2` 名称 + `232 Videos`、`105K views` |
| 网络 | 无索引 | `/networks/{slug}/` | 无头像；`h2` 形如 “Brazzers Network”；统计**只有 views**（`2.7M views`），没有 Videos 数 |

**索引卡片字段**

- 演员卡片（`#custom_list_models_models_list_items > .item`）：`a[href*="/models/"]` 带 `title`；`.thumb-img-model` 内 `img.lazy-load`（`data-original` 懒加载，占位 `src=data:`）或 `.no-thumb`（文本 “no image”）；`.duration` 文本 = 作品数（纯数字，如 `2`、`156`，无 “Videos” 后缀）；`.item-info` 内是名字。
- 站点卡片（`#custom_list_content_sources_sponsors_list_items > .item`）：`a[href*="/sites/"]` 带 `title`；`img.lazy-load[data-original]` 是某部作品的封面（`img.guru.porn/.../medium@2x/1.jpg`）；`.duration` 文本 = 作品数（`156`、`1574`）；`.item-info` 内是站名。
- 分类索引项：`a.item[href="/categories/{slug}/"]`，`title` 为分类名，文本为分类名。
- 标签索引项：`li > a[href="/tags/{slug}/"]`，文本为标签名。

**`/networks/` 与 `/sites/` 双命名空间（v2 复测确认）**

| slug | `/networks/{slug}/` | `/sites/{slug}/` |
| --- | --- | --- |
| `brazzers-com` | 200（285 页） | 404（硬 404） |
| `daughter-swap` | 404（硬 404） | 200（10 页） |
| `adult-time` | 200（326 页） | 200（25 卡、无分页；内容不同） |
| `trueanal` | 200（14 页；来自搜索建议） | — |
| `anatomikmedia` | 200（4 卡；来自搜索建议） | — |

模板相同（`div.card` + 排序下拉 + 卡片网格 + 分页器），但路由不能互转。视频详情页 `Channel:` 给的是 `/sites/{slug}/`；首页标签条与搜索建议的 `networks` 给的是 `/networks/{slug}/`；两者都要原样跟随。频道实体应带 `kind`（network / site）。

### 2.7 视频卡片字段映射

标准卡片（`.thumbs.list-videos > .item`，首页 / 列表 / 相关推荐通用）：

```html
<div class="item">
  <a href="https://www.guru.porn/videos/{slug}/" target="_blank" title="{完整标题}">
    <div class="thumb-img" data-preview="https://cast.guru.porn/preview/{videoId}.mp4">
      <img loading="lazy" class="thumb lazyload"
           src="data:image/gif;base64,…"                    <!-- 懒加载占位（仅部分区块） -->
           data-src="https://img.guru.porn/{group}/{videoId}/medium@2x/1.jpg"
           alt="{完整标题}">
      <div class="k4"><span class="icon"><svg><use xlink:href="#icon-k-icon"></use></svg></span></div>
      <span class="duration">Full Video 1:03:00</span>
    </div>
  </a>
  <div class="item-info">
    <a href="…/videos/{slug}/" title="{完整标题}"><strong class="title">{完整标题}</strong></a>
    <div class="models"><a class="models__item" href="…/models/{slug}/">Model A</a>…</div>
    <div class="wrap">
      <div class="rating positive">0%</div>
      <div class="views">254</div>
    </div>
  </div>
</div>
```

| 字段 | 提取位置 | 格式 / 注意 |
| --- | --- | --- |
| **ID** | 封面 URL `img.guru.porn/{group}/{videoId}/…` 第二段，或 `data-preview` 的 `preview/{videoId}.mp4` | 纯数字；`/embed/{id}/` 与 `/get_file` 主键 |
| **Slug** | `a[href*="/videos/"]` 去掉 `/videos/` 与尾斜杠 | 全小写连字符；卡片链接带 `target="_blank"` |
| **标题** | `strong.title` 文本或 `<a title>` 属性 | 用 `<a title>` 兜底（个别 `strong.title` 带首尾空格） |
| **封面** | `src`（若非 `data:`）→ `data-src` → `data-original` | ⚠️ 三种形态并存：① 首页第 1 区块 15 卡全 `data-src`；② 首页第 2 区块与所有列表页（latest / 分类 / 演员 / 站点 / 网络 / 标签 / 搜索）`src` 直出；③ 详情页相关推荐的 14 张视频卡全部 `data-src`（同容器内另有 1 个 `.ourdreamai-native` 广告卡无图）；④ 演员/站点索引卡用 `data-original`（类名 `lazy-load`）。**按 `src` 是否以 `data:` 开头判断，不要信类名** |
| **悬停预览** | `.thumb-img[data-preview]` | 视频卡都有（相关推荐里可能注入的 `.item.ourdreamai-native` 广告卡没有）；`cast.guru.porn/preview/{id}.mp4`，可 Range，无防盗链 |
| **时长** | `.duration` 文本 | 形如 `Full Video 1:03:00`、`Full Video 32:46`、`13:01`、`3:28`；**中文站前缀是「完整视频」**。正则建议 `(\d+(?::\d+){1,2})` 直接抓最后的时间段，不依赖前缀 |
| **4K 角标** | 存在 `div.k4` | 42/42 有 `.k4` → 详情页含 `2160p`；16/16 无 `.k4` → 仅 `720p/480p`（0 例外）。可作 4K 标记 |
| **观看数** | `.views` 文本（含内嵌 `<svg>`） | **整数与缩写混用**：`41`、`351`、`865` 与 `75K`、`7.9K`、`2.0K`、`1.7K`、`20K`。需解析 K/M/B 后缀 |
| **评分** | `.rating` 文本（当前恒 `rating positive`） | 百分比 `0%` / `90%` / `100%`；未观察到 `.rating.negative`；大量为 `0%` |
| **演员** | `.models > a.models__item` | 可为 0 个（整块 `.models` 缺失；搜索页 24 卡中 3 个缺失；中文首页 40 卡中 1 个缺失，英文首页 40/40 都有） |
| **频道 / 发布时间** | 卡片上没有 | 需进详情页；绝对日期见 JSON-LD `uploadDate` |

### 2.8 视频详情页结构

**标题与头部**：`.headline.head-desc h1 > span` 与 `.headline.head-mob h1 > span` 两份相同标题（移动/桌面）；`<title>` 形如 `{Studio} - {Title} Full Porn`（中文站追加 `| 完整色情视频`）。

**播放器**：`div.player-wrap > div.player-wrap__wrap[data-time] > video#video-{ts}.video-js[poster]`，内含 2–3 个 `<source label="2160p|720p|480p" type="video/mp4" src="/get_file/0/{token}.mp4/?v-acctoken={acc}">`；默认档 `selected="true"` 恒为 `720p`。无 `flashvars` / `kt_player` / `video_url` / 混淆 JS / 播放 iframe。页面内联脚本初始化 `videojs(...)` 并注册 `player.thumbnails({...})` 雪碧图（见 §3.6）。

**信息区** `.video-info`：

| 行 | 示例（英文 / 中文） | 提取 |
| --- | --- | --- |
| 发布时间 | `Posted date: 2 years ago` / `加入日期: 2年前` | `.video-info__row` 文本；相对时间 |
| 统计 | 眼睛图标 `75K`；`.rate-like[data-video-id][data-vote=5]` 显示 `30`；`.rate-dislike[data-vote=0]` 显示 `3`；`Report`（`.js-open-report`） | `.video-info__stats .video-info__stat`；点赞/点踩为可点击 AJAX |
| 频道 | `Channel: New Sensations` / `渠道: …` | `a.item_info[href*="/sites/"]` |
| 演员 | `Pornstars: Lucky Fate Ellie Nova` / `的色情明星: …` | `a.item_info[href*="/models/"]` |
| 分类 | `Categories: Teen Brunette … +` / `类别: … +` | `.video-info__row.cat-list.hidden_tags > .item > a.cat-item[href*="/categories/"]`；末尾 `a.js-show-tags` 为 `+` 展开按钮（桌面 1280 宽下 7 个分类已全显示，`+` 不可见） |

- **无影片简介**：`.watch__desc` / `.page_desc` 不存在；`meta[name=description]` 是 SEO 文案（例 “See Lucky Fate and Ellie Nova shine in this 4K Porn Film…”），不要当简介。JSON-LD `description` 为空串。
- `og:image` = `https://img.guru.porn/{group}/{id}/medium@2x/1.jpg`；`og:title` = 标题。

**JSON-LD（`script[type="application/ld+json"]`，`VideoObject`）**

```json
{
  "@context": "https://schema.org",
  "@type": "VideoObject",
  "name": "…",
  "description": "",
  "thumbnailUrl": "https://img.guru.porn/93788000/93788111/preview.jpg",
  "uploadDate": "2024-05-31",
  "duration": "PTHMS",
  "embedUrl": "https://www.guru.porn/embed/93788111",
  "interactionStatistic": [
    {"@type": "InteractionCounter", "interactionType": "http://schema.org/WatchAction", "userInteractionCount": "74820"},
    {"@type": "InteractionCounter", "interactionType": "http://schema.org/LikeAction", "userInteractionCount": "33"}
  ]
}
```

- `uploadDate` 是**绝对日期**（`YYYY-MM-DD`，16/16 样本均有值；与页面 “2 years ago” 对应）；可用来补全精确发布时间。
- `duration` 16/16 恒为坏的 `PTHMS`，不可用；时长取卡片/播放器 `.duration` 或 `videojs` 注入的 `32:46`。
- `interactionStatistic` 含原始观看数（`74820` vs 显示 `75K`）与点赞数，但点赞数与 DOM 显示可能不一致（样本 33 vs 30），以 DOM 为准。

**相关推荐**：`div.related-videos` > `#list_videos_related_videos_items`，初始 15 个 `.item`，但**其中 1 个是注入的 `.item.ourdreamai-native` 广告卡**（内含 `svc.velvetloom.net` iframe，无 `a[href*="/videos/"]`、无封面、无 `data-preview`），实际 14 张视频卡，视频卡封面全部 `data-src`。解析时必须过滤 `.ourdreamai-native`（或以 `a[href*="/videos/"]` 为锚点）。底部 `<a id="load-related" class="btn btn-accent btn--down show_more" href="#load-related" data-video-id="93788111" data-count="15" data-offset="15">Show more related videos</a>`：

- 点击触发 `GET /get_related_videos.php?id={videoId}&count=15&offset=15` → 返回 15 个 `.item` 的 HTML 片段（无 `<html>` 包裹；同样混有 1 个 `.ourdreamai-native` 广告卡 + 14 张视频卡），追加到列表，`data-offset` 变为 30。
- 再点：`offset=30` → 15 个 `.item`（14 张视频卡）；`offset=45` → 4 个 `.item`（1 广告 + 3 张视频卡）；`offset=60` → 0 字节空响应。SSR 14 张 + 14 + 14 + 3 = 累计 **45 张视频卡（去重后 41 条，跨批次有 4 条重复）**；JS 在 `offset >= 48` 后隐藏按钮。每个片段都各带 1 个广告卡，过滤后按 slug 去重。
- `count` 可改（如 5/12/20），返回的 `.item` 数随之变化（仍含 1 个广告卡）；`offset` 为条数偏移，不是页码。
- 详情页 `div.item` 总数会多 1（`.video-info .cat-list .item`），再加上相关推荐里的广告卡，解析相关推荐必须限定 `#list_videos_related_videos_items` 并过滤 `.ourdreamai-native`。

**举报 / 反馈弹窗**：点击 `Report`（`.js-open-report`）给 `.feedback_modal` 加 `show`；表单含 Subject 下拉（`DMCA / Copyright Infringement`、`Technical problems`、`Inappropriate content`、`Support request`）、`Email for reply`、`Message`、`File Upload`、`Send`，底部 “Contact us by mail support@guru.porn”。`/feedback/` 单独访问返回同表单 HTML 片段（带 `captcha` 图片，`POST /feedback/`）。

**投票（可选，只读适配不需要；由 JS 反推，未实际提交）**：点赞/点踩点击后请求 `GET {当前视频 URL}?mode=async&format=json&action=rate&video_id={id}&vote=5|0`，返回 JSON `{"status":"success"}` 或错误（同 IP 重复投票会提示 “IP already voted”，页面右下 `#noty_layout__topRight`）。页面还有 `mode=async&action=…` 的统计/轮播埋点（`js_stats`、`rotator_videos`），无需处理。

### 2.9 多语言

- `<link rel="alternate" hreflang>` 声明 20 种语言 + `x-default`：`en`、`pt`、`es`、`it`、`fr`、`de`、`ru`、`bi`(id)、`ms`、`cs`、`nl`、`ro`、`sv`、`vi`、`hi`、`th`、`br`(pt-BR)、`ko`、`uk`、`ja`、`zh`。
- `/zh` 前缀全路由可用（v2 实测 200）：`/zh/`、`/zh/latest-updates/2/`、`/zh/categories/`、`/zh/categories/anal/`、`/zh/models/ellie-nova/`、`/zh/tags/anal/`、`/zh/tags/anal/2/`、`/zh/search/lily/`、`/zh/search/lily/2/`、`/zh/videos/{slug}/`、`/zh/embed/{id}/`、`/zh/rss/`。
- DOM 结构完全一致（`<source>` 数量、class、信息行都不变），仅文案/分类名翻译：`Posted date:` → `加入日期:`、`Channel:` → `渠道:`、`Pornstars:` → `的色情明星:`、`Categories:` → `类别:`、`Report` → `投诉`、时长前缀 `Full Video` → `完整视频`、`Reset Filters` 保持英文。
- 分类/演员/站点/标签 **slug 不翻译**（`/zh/categories/anal/`、`/zh/models/ellie-nova/`）。
- `html lang="zh"`；`lang-drop` 链接会保留当前路径（如 `/zh/models/ana/`）；语言下拉点击后 `.lang-wrap.active`，再点目标语言跳转。
- 搜索建议 `lang=zh` 返回中文分类名；`de`/`fr` 不显示 Cookie 横幅。
- **结论**：`localePath = "/zh"` 可用且推荐；解析全部基于 class，避免按英文文案匹配（如 `contains("Channel")`）。

### 2.10 RSS、Sitemap、隐藏端点与 robots

**RSS**（`Content-Type: text/xml; charset=utf-8`，RSS 2.0，每条含 `title` / `link` / `description`（含封面图 `<img>`）/ `pubDate` / `guid`）：

| 路由 | 结果 |
| --- | --- |
| `/rss/`、`/zh/rss/` | 200 XML，**12 条**最新视频 |
| `/rss/tags/{slug}/`（如 `/rss/tags/anal/`、`/rss/tags/01042023/`） | 200 XML，12 条 |
| `/rss/private/`、`/rss/premium/` | 200 XML，0 条（空 channel） |
| `/rss/categories/{slug}/`、`/rss/models/{slug}/`、`/rss/sites/{slug}/` | 200 **HTML 列表页**（与不带 `/rss` 的页面相同，canonical 指向原页面）——不是 RSS |
| `/rss/2/`、`?page=2` | 前者 404 软 404；后者忽略分页，仍 12 条 |
| `/rss/channels/{slug}/` | 404（459 B 硬 404 HTML） |

**Sitemap**（`/sitemap.xml`，`sitemapindex`，共 **374** 个子图）：

| 子图 | 数量 | 每页 URL 数 | 说明 |
| --- | --- | --- | --- |
| `?type=other` | 1 | 7 | 首页 / latest / top-rated / most-popular / categories / models / sites |
| `?type=videos&from_links_videos={n}` | 324 | 500 | 约 162,000 条视频 URL（`lastmod`/`changefreq`/`priority`） |
| `?type=models&from_links_models={n}` | 47 | 500 | 约 23,500 条演员 URL |
| `?type=categories` | 1 | 354 | 全部分类 |
| `?type=sponsors` | 1 | 1,011 | 全部站点 |

> Sitemap 可用于「全量枚举 / 搜索兜底 / 缓存预热」；但视频量 16 万级，客户端不应全量抓取。

**`robots.txt`**（`User-agent: *`）Disallow 列表暴露的隐藏端点：

```
/player/float.php, /player/html.php, /redirect_cs.php, /*?action=*$, /*mode=async*$,
/*function=get_block*$, /404.php, /logout/, /email/, /payments/, /login/, /login-required/,
/signup/, /upgrade/, /reset-password/, /resend-confirmation/, /feedback/, /categories-selector/,
/models-selector/, /captcha/*, /link/*, /related_videos_html/*, /embed/*
```

其中实测可用/有内容的：`/captcha/{id}/`（GIF）、`/categories-selector/`、`/models-selector/`、`/feedback/`、`/email/`、`/payments/`；`/player/float.php`、`/player/html.php`、`/redirect_cs.php`、`/link/123/`、`/related_videos_html/{id}/` 均为 404。`/categories-selector/` 与 `/models-selector/` 是上传/编辑表单用的复选框片段（分类 2,613 个、演员 43,310 个，含部分脏数据标签），只读客户端不需要。

### 2.11 404 与异常响应分级（务必按级别处理）

| 级别 | 状态码 | 响应体 | 触发路由（实测） | 特征 |
| --- | --- | --- | --- | --- |
| **A. 硬 404 + JS 跳转** | 404 | 826 B（带 CF beacon；裸 curl 459 B） | 坏视频 slug `/videos/{bad}/`、坏分类/演员/站点/网络/标签 `/xxx/{bad}/`、越界分页（`/latest-updates/999999/`、`/categories/anal/99999/`、`/models/ellie-nova/999/`、`/sites/daughter-swap/999/`、`/tags/anal/99999/`、`/search/lily/999/`）、`/videos/list/`、`/link/123/`、`/redirect_cs.php` | `<title>404 Not Found</title>` + `<h1>Not Found</h1>` + `<script>window.location=…+'404.php'</script>`；**无视频卡**。WebView 会被 JS 带到 `/404.php` |
| **B. 软 404 页** | 404 | 246,570 B | 未匹配的顶层路由：`/videos/`、`/networks/`、`/channels/`、`/albums/`、`/playlists/`、`/members/`、`/my/`、`/random/`、`/random-video/`、`/api/`、`/api/videos/`、`/404.php`、`/embed/{slug}/`、`/rss/2/` | 标题 “Oops! Page Not Found, Dive Into Thousands of Porn Videos”，`body.404_page`，块 id `list_videos_recommended_videos`，共 15 个 `.item`：第 1 个内含 `div.thumb-404` 占位，其余 **14 张真实视频卡** |
| **C. Embed 404** | 404 | 681 B | `/embed/{不存在的数字 id}/` | `<title>404 / Page not found</title>`，纯文本提示 |
| **D. 空体 404** | 404 | 0 B | `/login/`、`/signup/`、`/login-required/`、`/reset-password/`、`/resend-confirmation/`、`/player/float.php`、`/player/html.php` | 无响应体 |
| **E. 空体 403** | 403 | 0 B | `/upgrade/`、`/edit-profile/`、`/change-password/`、`/change-email/`、`/delete-profile/`、`/create-playlist/` | 无响应体 |

**识别对策**：

- 所有详情/列表解析前先判 `response.code == 404` 直接失败；
- WebView 拿不到状态码时：命中 `div.thumb-404` / `#list_videos_recommended_videos` / `body.404_page` / `<title>404 Not Found</title>` 即判失败；
- 卡片解析以 `.thumbs.list-videos > .item` 或 `a[href*="/videos/"]` 为锚点，避免把 `.thumb-404` 或 `.video-info .item` 当成视频卡。

---

## 3. 视频流抓流链路（最关键）

### 3.1 端到端链路

以 `ellie-nova-refuses-to-take-no-stepsis-seduction`（videoId `93788111`）为例：

**Step 1 — 详情页直接给出播放源与 cookie，无二次请求**

```html
<div class="player-wrap">
  <div class="player-wrap__wrap" data-time="0">
    <video id='video-1797437235' class='video-js' playsinline controls preload='none'
           poster='https://img.guru.porn/93788000/93788111/medium@2x/1.jpg' data-setup='{}'>
      <source label="2160p" src="https://www.guru.porn/get_file/0/{TOKEN_2160}.mp4/?v-acctoken={ACC_2160}" type="video/mp4">
      <source label="720p" selected="true" src="https://www.guru.porn/get_file/0/{TOKEN_720}.mp4/?v-acctoken={ACC_720}" type="video/mp4">
      <source label="480p" src="https://www.guru.porn/get_file/0/{TOKEN_480}.mp4/?v-acctoken={ACC_480}" type="video/mp4">
    </video>
  </div>
</div>
```

- 三档各自独立 `get_file` token + 独立 `v-acctoken`；`label` 即清晰度；`selected="true"` 恒为 720p。
- 响应头同时下发 `kt_acctoken`（见 §1.3），**必须保存**。

**Step 2 — 源站 302 到签名 CDN**

```
GET /get_file/0/{TOKEN_720}.mp4/?v-acctoken={ACC_720}
  Cookie: kt_acctoken={STEP1 的 cookie}
  Referer: https://www.guru.porn/          ← 同源或留空均可；外站 → 403
→ 302 Location: https://d494211.fpvcdn.com/key={KEY},end=1797441192,ip=2602:feda:…,country=US,speed=3.0,buffer=3.0,reftag=/disk4/1564000/1564756/1564756_720.mp4
```

- `end` = 签发时刻 + **3600 s**（实测剩余 3599 s）。
- `Location` 路径里直接是参数段（**没有 `?`**，不是标准查询串）：`d*.fpvcdn.com`（`Server: Angie`）为全逗号分隔 7 键 `key,end,ip,country,speed,buffer,reftag`；**2026-12-25 补充**：近 1–2 天部分新片的 `480p` 与 `/embed/` 全档会 302 到裸域 `fpvcdn.com`（`Server: cloudflare`），前 3 键 `key,end,ip` 用逗号分隔、后续 `speed/buffer/initial_buffer` **用 `/` 分隔**且无 `country`/`reftag`。在 IPv6 隧道轮换网络下裸域返回 `403 'Wrong IP'`；IPv4 固定出口下再 302 跳至二跳 `ip<9位>.ahcdn.com`（`Server: nginx`，`206 video/mp4`）。客户端严禁拆解重写 `Location`，应原样交给播放器跟随跳转。
- `reftag` 尾部 `_2160.mp4` / `_720.mp4` / `_480.mp4` 即档位；其中存储 ID（`1564756`）与 `videoId`（`93788111`）不是同一套编号。
- `country=` 随出口地区变化（本轮 `US`）。

**Step 3 — CDN 直链 Range 拉流**

```
GET https://d494211.fpvcdn.com/key=…
  Range: bytes=0-1023
→ 206 Partial Content
  Content-Type: video/mp4
  Content-Range: bytes 0-1023/471098351
  Server: Angie
  Access-Control-Allow-Origin: *
  ETag / Last-Modified 齐全
  首字节: 00 00 00 20 66 74 79 70 69 73 6f 6d  ("....ftypisom"，moov 前置)
```

- 720p / 32:46 样本大小 471,098,351 B（约 449 MiB）。旧样本 `93823841`（63 分钟）实测三档：2160p **1574.4 MiB**、720p **870.5 MiB**、480p **391.1 MiB**。
- `HEAD` 也返回 200 + `Content-Length` + `Accept-Ranges: bytes`。
- 篡改 `ip` / `end` / `key` 任一参数 → 403（`<title>403 Forbidden</title>`）。
- 同一 CDN URL 6 秒间隔连续 5 次 Range 请求均 206（未观察到抖动）。

### 3.2 `/embed/{videoId}/` 轻量通道

- 响应约 **3.7–4.1 KB**（含 CF beacon 脚本；HTML 主体约 1.3 KB），同样 3 个 `<source>`（老片 2 个），但**所有档位复用同一个文件 token**：

```html
<source src="…/get_file/0/{TOKEN_480}.mp4/?v-acctoken={ACC}&embed=true&q=4K"   label="4K"   data-redirect="1">
<source src="…/get_file/0/{TOKEN_480}.mp4/?v-acctoken={ACC}&embed=true&q=720p" label="720p" data-redirect="1">
<source src="…/get_file/0/{TOKEN_480}.mp4/?v-acctoken={ACC}&embed=true"        label="480p" selected="true">
```

- 实测 `q=4K` / `q=720p` / 不带 `q` 三种 URL 302 后（落 `d*` 时）`reftag` 全部是 `_480.mp4`（新片 `1564756_480.mp4`；老片 `93518810` 的 720p/480p 两档同样都落到 `_480.mp4`）→ **embed 只有 480p，`q=` 是装饰参数**；`data-redirect="1"` 只是前端切档时 `window.open` 回详情页的标记。**2026-12-25 补充**：命中裸域 `fpvcdn.com` 的 embed 首跳无 `reftag`（IPv4 二跳 `*.ahcdn.com` 才带 `_480`），且受影响新片 embed 全档易落裸域，**不宜作为可靠播放兜底**。
- embed 页面同样下发 `PHPSESSID` + `kt_acctoken`，可走通 `/get_file`。
- `<link rel="canonical" href="https://www.guru.porn/videos/{slug}/">`，`og:image` 用 `preview.jpg`。
- **结论**：要拿多清晰度必须解析详情页；embed 仅适合已知 videoId、只要 480p 的快速起播/预览。

### 3.3 流格式与清晰度

| 项目 | 结论 |
| --- | --- |
| 流格式 | **渐进式 MP4**（`video/mp4`，moov 前置，可直接 seek）。16 部样本 + 全站页面检索 **0 个 `.m3u8`、0 个 `.ts`、无 HLS** |
| 清晰度档位 | **不固定**：新片 `2160p / 720p / 480p`（3 档），老片只有 `720p / 480p`（2 档）；**16 部样本中 0 部出现 `1080p`**；embed 标 `4K` 但实际 480p |
| 默认档 | 恒为 **`720p`**（`selected="true"`），无论是否存在 2160p |
| 档位分布（16 部） | `2160p,720p,480p` ×9（latest 第 1 页 5 部、第 100 页 3 部、第 3000 页 1 部）；`720p,480p` ×7（第 3000 页 2 部、第 6000 页 3 部、第 6474 页 2 部） |
| `.k4` 角标 | 与 2160p 强相关：42/42 有 `.k4` 的视频含 2160p；16/16 无 `.k4` 的只有 720/480（latest 第 2 页 25 卡 + `categories/anal` 25 卡 + `search/lily` 8 卡，0 例外） |
| 站内切换 | `<source label>` + video.js quality selector；选择写入 cookie `kt_rt_videoQuality_{videoId}`（1 小时） |
| 码率自适应 | 无 master playlist，纯手动切档 |
| 每档独立文件 | 详情页各档独立 token；embed 复用 480p 单 token |

**多档 → `Episode` 映射**：每个 `<source>` 映射为一个 `Episode`，`name = label`，`url = get_file 地址`；档位数按实际 `<source>` 数量生成（2 或 3），不要写死三档。

### 3.4 时效签名、IP 绑定与防盗链

| 环节 | 是否签名 | 是否绑 IP | TTL | 稳定性实测 |
| --- | --- | --- | --- | --- |
| 详情页 / embed 页 | 否 | 否 | — | 任意 UA、无 Cookie 均可取 |
| `kt_acctoken` | 是（Base64(客户端 IP)） | **是**（见下方说明） | `Max-Age=86400` | 缺 cookie 10/10 403；伪造/乱码 403；同会话带 cookie 5/5 302 |
| `v-acctoken`（页面内联） | 是（Base64 的 `{n}\|1\|0\|{hex}:{bin}`，不可反推） | 否 | 按边缘节点分桶，跨节点/跨天变化 | 同一页面/会话内稳定 |
| `/get_file/0/{token}.mp4` | 是（token 即文件指纹） | 间接（依赖 cookie） | 与 token 同寿命 | 同一 token 多次请求均 302 |
| CDN 直链 `*.fpvcdn.com` | 是（`key` 覆盖 `end`/`ip`/`country`/`reftag`） | **是**（`ip=` 为签发时客户端 IP） | **3600 s** | 原样 206；篡改任一参数 403；HEAD 200 |

**四条硬约束：**

1. **`/get_file` 必须在设备本地解析**（不能服务端代解析下发），否则 CDN `ip=` 会锁到服务端 IP，客户端 403。
2. **必须透传 `kt_acctoken`**（从详情页/embed 响应头取，与 `/get_file` 在同一会话/连接里使用）。缺 cookie 必 403；本环境出口 IP 轮换会导致跨连接偶发 403，真机稳定网络下应无此问题；403 时重新拉详情页刷新 cookie 即可。
3. **必须携带同源 `Referer: https://www.guru.porn/` 或不带 Referer**；任何外站 Referer → 403。
4. **`v-acctoken` 与 CDN 地址都不能长期缓存**；缓存只存 `slug` + 档位，播放前重新取详情页（或 embed）拿新 token + cookie，再让播放器跟随 302。

**302 跟随**：Media3 `DefaultHttpDataSource` 默认跟随同协议重定向；若使用自定义 `DataSource` / `MediaCache` 包装，确认保留 302 跟随。让**播放器自己**请求 `/get_file` 还能保证 302 的 `ip=` 与随后 CDN 连接出自同一条出口路径。

### 3.5 推荐抓流方案

```kotlin
// fetchVideoDetail(): 解析 <video> 下所有 <source> → episodes；同时从 Set-Cookie 保存 kt_acctoken
PlaybackSource(
    url = video.episodes[episodeIndex].url,          // /get_file/0/{token}.mp4/?v-acctoken=…
    headers = mapOf(
        "Referer" to "https://www.guru.porn/",
        "Cookie"  to "kt_acctoken=$acctoken"
    )
)
```

- 主路径：详情页直读，零额外 HTTP。
- 备选：`/embed/{videoId}/`（1/40 体积，仅 480p）。
- 明确不需要：`M3U8CaptureWebView` 嗅探、JS 执行/解密、第三方 iframe 解析、登录、服务端代理中转。

### 3.6 图片 / 预览片 / 雪碧图 CDN

| 资源 | URL 模式 | 实测 |
| --- | --- | --- |
| 封面小图 | `https://img.guru.porn/{group}/{id}/small/1.jpg` | 206，`image/jpeg`，约 12 KB |
| 封面中图 | `.../medium/1.jpg` | 206，约 18 KB |
| 封面中图 @2x | `.../medium@2x/1.jpg`（列表/详情默认） | 206，约 44 KB |
| 预览封面 | `.../preview.jpg` | 206，约 44 KB（与 medium@2x 同尺寸） |
| 雪碧图 | `.../player/{n}.jpg`（n 从 1 开始） | 206；样本 1.jpg 8.9 KB、100.jpg 4.3 KB、**101.jpg 404** |
| 悬停预览片 | `https://cast.guru.porn/preview/{id}.mp4` | 206，`video/mp4`，样本约 378 KB（32:46 视频） |
| 演员头像 | `https://www.guru.porn/contents/models/{modelId}/{modelId}-{hash}.png` | 200，主站同源 |

- 以上全部 **无 Referer 校验、无 cookie、支持 Range**（外站 Referer 也 206）。
- 详情页内联脚本 `player.thumbnails({...})` 给出时间点 → 雪碧图映射：样本 32:46 视频为 `0→1.jpg, 19→1.jpg, 38→2.jpg, … 1900→100.jpg`（约 19 s 一帧，100 张）。属于可选增强，客户端可忽略。

---

## 4. 与当前项目接口的对照

### 4.1 `VideoSite` 契约覆盖度

| 接口 | guru 可实现性 | 说明 |
| --- | --- | --- |
| `fetchHomeFeed()` | ✅ 直接可用 | 两个区块：`#list_videos_videos_watched_right_now`（标题 “Full Porn”，15 卡，无分页）与 `#list_videos_most_recent_videos`（“Most Recent Full Porn”，25 卡 + 分页）；区块需按容器 `id` 归类 |
| `fetchByCategory(category, page)` | ✅ | `/categories/{slug}/{page}/` |
| `fetchByPath(path, label, page, params)` | ✅ | 路径式排序天然适配；`params` 基本用不上 |
| `fetchVideoDetail(reference)` | ✅ | 标题 / 频道 / 演员 / 分类 / 播放源 / 相关推荐 / JSON-LD 日期全在 SSR |
| `search(keyword, page)` | ✅（v2 纠正） | 必须用 `/search/{kw}/{page}/`；**不要**用 `/search/{page}/?q={kw}` |
| `resolveDirectPlayback(video, i)` | ✅ 强烈推荐 | 见 §3.5；需带 cookie + Referer |
| `parseRelatedFromRenderedHtml()` | ✅ 可返回空 | 相关推荐已 SSR + `/get_related_videos.php` 可翻页，无需 WebView |
| `fetchVideoDetailLocale()` | ✅ | `/zh/`、`/ja/` 等前缀全路由可用 |
| 标签 / 演员×分类 | 需扩展路由 | `/tags/{slug}/{page}/`、`/models/{model}/{category}/` 可作为「分类/筛选」扩展 |
| 搜索建议 | 可选扩展 | `/search_suggestion.php` JSON，可直接做输入联想 |

### 4.2 `JsoupSiteConfig` 现有字段映射（v2 修正）与缺口

**可直接映射（修正后）**

| 配置字段 | guru 取值 |
| --- | --- |
| `baseUrl` | `https://www.guru.porn/` |
| `localePath` | `/zh` |
| `cardSelector` | **`.thumbs.list-videos > .item`**（不要用裸 `div.item`，详情页会误中 `.video-info .item`；并过滤 `.item.ourdreamai-native` 广告卡） |
| `cardCoverLink` | `a[href*="/videos/"]`（卡片首个 `<a>`，带 `target="_blank"`） |
| `cardTitleLink` | `.item-info > a[href*="/videos/"]`（首页/列表）；相关推荐卡片是 `a.thumb_title` |
| `cardImg` | `.thumb-img img`（按 `src` 非 `data:` → `data-src` → `data-original` 取） |
| `cardDuration` | `.duration`（正则 `(\d+(?::\d+){1,2})`，兼容中文 “完整视频”） |
| `cardViews` | `.views`（整数或 K/M 缩写） |
| `cardMeta` | `.models`（可缺失） |
| `sectionSelector` | 首页 `div.new_page`；列表页 `#list_videos_common_videos_list`；搜索 `#custom_list_videos_videos_list_search_result` |
| `sectionTitle` | `.headline h1` / `.headline h2`（首页第 1 区块是 `h1 > span`，第 2 区块是 `h2`；列表页是 `h1 > span`） |
| `pagerSelector` | `div.pagination` |
| `pagerPages` | `ul.pagination-inner li.page > a` |
| `pagerCurrent` | **`a.current`**（不要读容器 `current` 属性） |
| `pagerTotal` | `li.last > a` |
| `pageParam` | **路径式，非查询参数** ⚠️ |
| `searchPath` | `/search/`（美化路径 `/search/{kw}/{page}/`） |
| `searchQueryParam` | `q`（仅用于表单提交；分页不要用） |
| `videoPathSegment` | `videos` |
| `detailTitleSelector` | `.headline.head-desc h1 > span` 或 `h1`（页面有两份相同 h1） |
| `detailMetaItem` | `.video-info__row`（`Posted date:` / `Channel:` / `Pornstars:` / `Categories:`） |
| `detailDescSelector` | **留空**（无简介；`meta[name=description]` 是 SEO 文案） |
| `indexChipSelector` | `.list-categories__row--list > a.item`（分类索引，354 个） |
| `indexActressSelector` | `#custom_list_models_models_list_items > .item`（兼容旧 `.list-models > .item`） |
| `indexMakerSelector` | `#custom_list_content_sources_sponsors_list_items > .item`（兼容旧 `.thumbs.list-categories > .item`） |
| `actressHeroSelector` | `div.card`（演员 / 站点 / 网络详情头） |
| `hotPath` | `/most-popular/` |
| `categoryPaths` | `"最新" to "/latest-updates"`、`"高分" to "/top-rated"`、`"热门" to "/most-popular"` |

**缺口（必须新增能力）**

| 缺口 | 影响 | 建议 |
| --- | --- | --- |
| **没有播放源选择器** | `JsoupPlayerParser` 只认 `player(JSON.parse('...'))`；guru 是 `<video><source>` | 增加 `playerSourceSelector`（`video.video-js source`）+ `playerSourceLabelAttr`（`label`），或新增 `parserKind = "guru"` 专用解析 |
| **没有 cookie 透传** | `kt_acctoken` 被丢弃 → `/get_file` 100% 403 | ① 给 `HttpClient` 加 per-host 内存 `CookieJar`；② 或解析详情页 `Set-Cookie` 塞进 `PlaybackSource.headers` |
| **`HttpResponse.headers` 丢多值** | 4–6 个 `Set-Cookie` 只保留第一个（`PHPSESSID`），拿不到 `kt_acctoken` | 收集 `r.headers.values("Set-Cookie")` 或上 `CookieJar` |
| **搜索分页是路径式且首页链接是坏的** | 用 `pageParam` 查询参数会永远重复第 1 页 | 搜索分页单独走 `/search/{kw}/{page}/`；不要跟随第 1 页的分页 href |
| **分页容器 `current` 属性不可靠** | 第 2/3 页读到 `1` | 只用 `a.current` 文本 |
| **详情页 404 分级** | 硬 404 / 软 404 / embed 404 三种模板 | `fetchVideoDetail()` 先判 HTTP 404；WebView 兜底检测 `div.thumb-404` / `body.404_page` / `<title>404 Not Found</title>` |
| **`/networks/` 与 `/sites/` 双命名空间** | 互转 404 | 频道实体带 `kind`，路由按 kind 拼装；视频详情 `Channel:` 给的是 `sites` |
| **坏排序路由** | `/models/top-rated/`、`/sites/top-rated/`、`/sites/most-popular/` 返回全站视频榜 | 配置里禁用这些路径；只用已验证的排序路径 |
| **封面三种懒加载属性** | 只读 `src` 会拿到占位 gif；只读 `data-src` 会漏演员/站点索引 | 统一回退链：`src`（非 `data:`）→ `data-src` → `data-original` |
| **观看数格式混用** | `views` 有 `41` 也有 `75K` | 解析 K/M/B 缩写 |
| **时长前缀不定 / 多语言** | `Full Video 1:03:00`、`13:01`、中文 `完整视频 32:46` | 正则直接抓 `(\d+(?::\d+){1,2})` |
| **4K 角标** | 无文字可匹配 | 以 `div.k4` 是否存在判断 |
| **绝对发布时间** | 可见文案是 “2 years ago” | 解析 JSON-LD `VideoObject.uploadDate`（`YYYY-MM-DD`）；`duration` 恒为 `PTHMS` 不可用 |
| **`/tags/` 与 `/models/{model}/{category}/`** | 初版未覆盖 | 可作为分类/筛选扩展；标签页无排序路径 |
| **首页板块没有分页 / 列表容器不同** | `div.new_page` 只在首页 | 首页与列表页分别配置容器 |
| **WebView Cookie 横幅** | 真实浏览器会显示横幅（`de`/`fr` 除外） | 若用 WebView 兜底，可预置 `cookiesBanner=true` 或忽略（不阻断内容） |

### 4.3 `HostAllowlist.kt` 行为核对

| 场景 | 现有行为 | 对 guru 是否够用 |
| --- | --- | --- |
| `isAllowedEmbed("https://www.guru.porn/embed/93788111/")` | `host == baseHost` → true | ✅ |
| `isAllowedMedia("https://www.guru.porn/get_file/…")` | `host == baseHost` → true | ✅ |
| `isAllowedMedia("https://d494211.fpvcdn.com/…")` | 需命中 `mediaHosts` | ⚠️ **必须配 `*.fpvcdn.com`** |
| `isAllowedNavigation` 到 CDN | 需 `isAllowedConfiguredMedia` | ✅（配通配后） |
| 动态放行 | `allowDynamicMediaHosts = true` + 可信 embed 来源 | ✅ 兜底建议开启 |
| 私网 / 重绑定后缀拦截 | `nip.io`、`lvh.me` 等已覆盖 | ✅ 不影响 `fpvcdn.com` |
| `img.guru.porn` / `cast.guru.porn` | 需 `mediaHosts` | ✅ 建议一并加入 |

> ExoPlayer 内部跟随 302 不经过 `HostAllowlist`；但 `MediaCache` / 下载 / WebView 路径会经过，`*.fpvcdn.com` 必须配置。

---

## 5. 风险与坑（v2 优先级）

| # | 风险 | 影响 | 对策 |
| --- | --- | --- | --- |
| 1 | **`kt_acctoken` 缺失 / 跨连接失效** | 无 cookie 100% 403；出口 IP 变化时跨连接偶发 403 | 详情页响应取 `kt_acctoken`，与播放器 `/get_file` 同会话透传；403 时重拉详情页刷新 |
| 2 | **外站 Referer → 403** | 若全局注入别的站点 Referer，播放直接挂 | `sendSiteReferer = true` 且按域名路由；对 `fpvcdn.com` 也注入 guru Referer |
| 3 | **搜索第 1 页分页链接是坏的** | 跟随 UI 翻页永远停在第 1 页内容 | 客户端自行拼 `/search/{kw}/{page}/`；排序+页码同理 |
| 4 | **分页 `current` 属性恒为 1** | 页码显示/解析错位 | 只读 `a.current` |
| 5 | **坏排序路由返回全站视频榜** | 演员/站点索引点 “Top Rated” 会变成视频列表 | 黑名单 `/models/top-rated/`、`/sites/top-rated/`、`/sites/most-popular/` |
| 6 | **CDN 直链 1 小时 TTL + 绑 IP** | 长片看到一半 / 切网重连 403 | 缓存 `/get_file` 源地址而非 CDN 地址；`onPlayerError` 重解析一次 302 |
| 7 | **404 三种模板 + 软 404 带 15 张真卡** | 只看 DOM 会把 404 当有效详情 | 先判状态码；WebView 检测 `thumb-404` / `404_page` |
| 8 | **`/networks/` 与 `/sites/` 互转 404** | 频道路由错误 | 实体带 `kind`，原样跟随 href |
| 9 | **`div.item` 选择器过宽 + 相关推荐注入广告卡** | 详情页 `.video-info .item` 被当卡片；`#list_videos_related_videos_items` 内可能混入 `.item.ourdreamai-native`（iframe 广告，无视频链接/封面/`data-preview`） | 卡片解析限定 `.thumbs.list-videos > .item`，并过滤 `.ourdreamai-native` / 以 `a[href*="/videos/"]` 为锚点 |
| 10 | **封面懒加载属性三种并存** | 占位 gif 当封面 / 索引页无图 | 统一回退链 `src` → `data-src` → `data-original` |
| 11 | **观看数缩写** | 直接 `toIntOrNull()` 失败 | 解析 K/M/B |
| 12 | **清晰度档位不固定 + embed 假 4K** | 写死三档 / embed 以为有 4K | 按实际 `<source>` 生成；embed 只当 480p |
| 13 | **`views` / `rating` 与 JSON-LD 不一致** | 展示数据口径混乱 | 以 DOM 为准；JSON-LD 只取 `uploadDate` |
| 14 | **Cookie 横幅（WebView）** | 首次进入底部横幅遮挡 | 不阻断内容；可写 `cookiesBanner=true` 或忽略 |
| 15 | **`/tags/` 无排序、`/tags/{slug}/` h1 不含标签名** | 标题展示错误 | 用 `<title>` “Videos Tagged with X” 或 slug 生成标题 |
| 16 | **`/categories/` 伪分页** | 翻页重复 | 分类索引只取第 1 页；客户端本地分页/搜索 |
| 17 | **`/models-selector/` 6.6 MB** | 误请求拖垮流量 | 只读客户端不要请求选择器页 |
| 18 | **响应偶发慢 / 移动网络抖动** | 当前中位 0.56 s，但弱网仍可能超时 | 20–30 s 超时 + 1–2 次重试 + gzip |
| 19 | **`/latest-updates/` 时间筛选分页异常** | `this-week`/`this-month` 第 3/4 页 404；`3-days`/`3-months`/`6-months` 第 2 页重叠 11 条且 3/6-months 只返回最近 2–3 天 | 时间筛选只取第 1 页，或全量 latest + JSON-LD `uploadDate` 本地过滤 |

---

## 6. 附录：实测样本与请求记录

### 6.1 站点规模与计数（2026-12-17）

| 项目 | 数值 | 来源 |
| --- | --- | --- |
| 视频总数 | 约 161,828 | `/latest-updates/` 6474 页 × 25，末页 3；sitemap videos 324×500=162,000 |
| 分类数 | 354 | `/categories/` 与 sitemap categories 一致 |
| 标签数 | 1,985 | `/tags/` 非语言前缀链接数 |
| 演员数 | 约 23,110 | `/models/` 771 页 × 30，末页 10；sitemap models 47×500=23,500 |
| 站点数 | 1,011 | `/sites/` 34 页 × 30，末页 21；sitemap sponsors 1,011 |
| 网络数 | 无索引 | 首页标签条 14 个 + 详情 Channel/推荐 + 搜索建议 |
| 分类选择器 | 2,613 项 | `/categories-selector/` |
| 演员选择器 | 43,310 项（6.66 MB） | `/models-selector/` |
| 搜索建议上限 | 20 条（4 组 × 5） | `/search_suggestion.php?query=ana` |
| RSS 条数 | 12 | `/rss/`、`/rss/tags/anal/` |
| 相关推荐 | SSR 14 张视频卡；AJAX 再加载 14+14+3 张，累计 45 张（去重 41 条）；每个片段各含 1 个 `.ourdreamai-native` 广告卡 | `get_related_videos.php` offset 0/15/30/45/60 实测 |
| 列表每页 | 视频 25（搜索 24）、演员索引 30、站点索引 30、分类索引全量 354 | 各页面实测 |

### 6.2 关键请求一览（v2）

| 目的 | 请求 | 结果 |
| --- | --- | --- |
| 首页 | `GET /` | 200，350,037 B（gzip 后约 50 KB），40 卡 |
| 列表 | `GET /latest-updates/2/` | 200，25 卡，与第 1 页无重叠 ✅ |
| 分类索引 | `GET /categories/` | 200，354 分类，24 字母行；`/categories/2/`、`/15/` 与第 1 页完全相同 |
| 分类详情 | `GET /categories/anal/2/` | 200，25 卡；1024 页 |
| 演员索引 | `GET /models/2/` | 200，30 卡；771 页；`/rss/models/2/` 与 `/models/2/` 相同 |
| 演员筛选 | `GET /models/?gender_id=0` / `?gender_id=1` / `?country_id=2270` / `?section=A` | 200，736 / 29 / 74 / 91 页 |
| 演员坏排序 | `GET /models/top-rated/` | 200 但返回全站 Top Rated 视频榜（canonical `/top-rated/`，6474 页）❌ |
| 站点坏排序 | `GET /sites/top-rated/`、`/sites/most-popular/` | 200 但返回全站视频榜（canonical `/top-rated/`、`/most-popular/`）❌ |
| 站点排序 | `GET /sites/title-az/`、`/title-za/`、`/total-videos/` | 200，30 卡，34 页 ✅ |
| 模型×分类 | `GET /models/ellie-nova/teen/`、`/top-rated/`、`/most-popular/` | 200，6 卡 |
| 标签 | `GET /tags/`；`/tags/anal/`、`/tags/anal/2/` | 200，1985 标签；25 卡/页，24 页 |
| 标签坏排序 | `GET /tags/01042023/top-rated/` | 404 硬 404 |
| 搜索 | `GET /search/?q=lily`、`/search/lily/` | 200，24 卡，canonical `/search/lily/`，结果集相同 |
| 搜索坏分页 | `GET /search/2/?q=lily`、`?q=lily&page=2` | 200，与第 1 页 24/24 相同 ❌ |
| 搜索好分页 | `GET /search/lily/2/`、`/3/`、`/27/`、`/28/` | 200 不同集合 / 200 不同 / 200 6 卡 / 404 ✅ |
| 搜索排序 | `/search/lily/latest-updates/`、`/top-rated/`、`/most-popular/` | 200，各 24 卡，集合不同 |
| 搜索建议 | `GET /search_suggestion.php?query=ana&lang=en` / `zh` | 200 JSON，20 条，zh 分类名翻译 |
| 时间筛选 | `/latest-updates/3-days/`、`/this-week/`、`/this-month/`、`/3-months/`、`/6-months/` 及其 `/2/`、`/3/` | `this-week`/`this-month` 第 3/4 页 404；`3-days`/`3-months`/`6-months` 仅 2 页且第 2 页与第 1 页重叠 11 条；3/6-months 实际仅最近 2–3 天 |
| 详情 | `GET /videos/ellie-nova-refuses-to-take-no-stepsis-seduction/` | 200，341 KB，3 个 `<source>`，JSON-LD uploadDate `2024-05-31` |
| 详情（3 档样本） | `GET /videos/hime-marie-part-2-casting-fitness-young/` | 200，3 档（2160p/720p/480p）；第 3000/6000/6474 页样本出现 2 档（720p/480p） |
| Embed | `GET /embed/93788111/`、`/embed/93518810/` | 200，4.1 / 3.4 KB；3 / 2 个 source 共用 1 个 token；`q` 无效 |
| 相关推荐 | `GET /get_related_videos.php?id=93788111&count=15&offset=15/30/45/60` | 15/15/4/0 个 `.item`（各含 1 个广告卡 → 14/14/3/0 张视频卡） |
| 详情 404 | `GET /videos/nonexistent-slug-xyz/` | 404，826 B（裸 curl 459 B）JS 跳转页 |
| 顶层 404 | `GET /videos/`、`/networks/`、`/channels/`、`/api/`、`/404.php` | 404，246,570 B 软 404，15 个 `.item`（1 个 `thumb-404` 占位 + 14 张视频卡） |
| Embed 404 | `GET /embed/999999999/` | 404，681 B |
| 中文站 | `GET /zh/`、`/zh/videos/{slug}/`、`/zh/search/lily/2/`、`/zh/tags/anal/2/`、`/zh/rss/` | 200，DOM 一致，文案翻译 |
| RSS | `GET /rss/`、`/rss/tags/anal/` | 200 XML，12 条 |
| Sitemap | `GET /sitemap.xml`、`?type=videos&from_links_videos=1` | 200，374 子图；每子图 500 URL |
| robots | `GET /robots.txt` | 200，569 B |
| 源站 302 | `/get_file/…` + cookie + 同源 Referer | 302 ✅（5/5） |
| 源站无 cookie | 同上，去掉 cookie | 403 ✅（10/10） |
| 源站外站 Referer | cookie + `Referer: https://evil.example/` | 403 |
| 源站无 v-acctoken | 去掉 query `v-acctoken` + cookie | 403（立即） |
| CDN | `GET Location` + `Range: bytes=0-1023` | 206，`video/mp4`，`Content-Range: bytes 0-1023/471098351`，首字节 `ftypisom` |
| CDN 篡改 | 改 `ip` / `end` / `key` 任一 | 403 |
| 图片 / 预览 | `img.guru.porn` 各尺寸、`cast.guru.porn/preview/93788111.mp4` | 206，无 Referer 校验 |
| 静态资源 | `/js/main.js` 无 Referer | 200（推翻初版挂起） |
| 索引异步 | `/categories/?mode=async&function=get_block&block_id=custom_list_categories_categories&q=anal` | 200，分类卡片片段；`q=anal%20teen` 空结果 |
| 列表异步 | `/categories/anal/?sort_by=rating&block_id=list_videos_common_videos_list&function=get_block&mode=async&from=26` | 200，约 99 KB，与第 26 页一致 |

### 6.3 复测方法与局限

- **浏览器遍历**：`agent-browser`（Chromium 159）实际点击：侧栏分类 → 分类索引 → 分类项 → 排序下拉（Most Viewed → Top Rated）→ 搜索建议（输入 `ana`，请求 `search_suggestion.php?lang=en&query=a/an/ana`）→ 点击建议跳 `/models/ana/` → 语言切换 `/zh/models/ana/` → 详情页 “Show more related videos”（`15 → 30` 卡，XHR `get_related_videos.php?...offset=15`）→ Report 弹窗 → 站点索引卡片 → 标签索引 → 标签页 → 分页点击 → 网络标签点击（`.seo__tags`）。
- **延迟样本**：14 个页面（首页、latest 1/2/3000、top-rated、most-popular/week、categories/anal、categories/teen/top-rated、models/ellie-nova、sites/daughter-swap、networks/brazzers-com、tags/teen、search/lily/2、zh 首页）：min 0.43 s，median 0.56 s，max 1.66 s，0 失败。
- **出口**：美国（CF-RAY 后缀 `LAX` 为主，另有 `SJC` / `BOS` / `PDX`）；`kt_acctoken` 解出的 IP 在 IPv4 与 IPv6 池间轮换，故 §1.4 的跨连接 403 属测试环境出口轮换现象，不代表真机行为；真机固定 IP 下透传同页 cookie 即可。
- **未做/不涉及**：未登录账号、未提交投票/举报/上传等写操作；未全量抓取 16 万视频；未穷举 `/models-selector/` 中 4.3 万条脏标签。
- **脱敏样本**：见 [`docs/designs/guru/guru-fixtures/`](file:///c:/code/123_android/docs/designs/guru/guru-fixtures/README.md)（v2 已补齐至 **26 个脱敏样本文件 + README**，覆盖 tags、RSS、sitemap、autocomplete、索引筛选、404 分级、模型×分类等，可直接用于 JVM 单测）。
