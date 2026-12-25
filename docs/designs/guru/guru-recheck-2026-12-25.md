# Guru 站点只读交叉复核报告（2026-12-25 晚间网络环境）

> 复核日期：2026-12-25（晚间，本地时间 GMT+8）
> 对照对象：[`guru-analysis.md`](./guru-analysis.md)（v2，2026-12-17）、[`guru-fixtures/README.md`](./guru-fixtures/README.md)、[`guru-review-and-adaptation-plan.md`](./guru-review-and-adaptation-plan.md)（2026-12-25 早前审查）
> 复核方式：仅做只读 HTTP 探测与本地 DOM / JSON-LD / XML 分析。**未修改任何项目源码、未修改上述原报告、未执行 git 提交**。
> 临时脚本与依赖位置：全部放在系统临时目录（系统 `%TEMP%\guru_recheck_20261225` 与 `%TEMP%\guru_recheck_deps`），未散落在仓库内。
> 脱敏声明：本文件不含任何真实公网 IP、`v-acctoken` / `kt_acctoken` 的值、文件 token、签名 `key=` 值或完整签名跳转 URL；只保留键名、协议族、布尔比较结果与状态码统计。落盘的临时脱敏 JSON 亦经正则扫描核验为 0 泄漏。

---

## 0. 探测方法、重试策略与关键测量注意事项

- **客户端与连接复用**：使用 `requests.Session` + 自定义连接池适配器（按 `(host, port, 目标IP, 是否走代理)` 复用底层 HTTP CONNECT 隧道与 TCP 连接），显式控制每次请求的 `Cookie` / `Referer` / `Origin` / `Range` 头（防止 Session CookieJar 自动串入干扰防盗链矩阵）。
- **重试策略**：每次逻辑请求最多 **1 次初始 + 3 次重试（共 4 次尝试）**；覆盖超时、`ConnectionError`、`RemoteDisconnected`、`IncompleteRead`、`SSLError`、隧道中断及常见 5xx。对关键 `403`（尤其裸域 `'Wrong IP'`）额外做同 Session 与新连接的多次独立复测，区分「确定性业务拒绝」与「网络抖动」。
- **强制 IPv4 / IPv6 的方法**：
  - **IPv4-only**：通过 DoH 取得目标域名 A 记录，隧道 `CONNECT` 指向该 IPv4 字面量，TLS SNI 与 HTTP `Host` 头保持原域名。此方式下出口来源确为 IPv4。
  - **IPv6**：本机无原生全球 IPv6 地址（直接 `socket.connect` IPv6 报 `OSError`；代理 `CONNECT [IPv6]:443` 字面量返回 `502`），因此 IPv6 测试通过**域名代理解析（代理解析目标域名）**实现，并用 Cloudflare `/cdn-cgi/trace` 与 `kt_acctoken` 解码族别验证出口确为 IPv6。
- **三项测量避坑经验（后续复核者注意）**：
  1. **有界读取防全量下载**：部分 CDN 节点对 `Range` 请求会返回 `200` 全量流而非 `206`。若直接无上限 `read()` 会把数百 MB–1 GB 的 MP4 整片拉下造成假死。必须对 `Range` / `HEAD` 限制最多读取 8 KiB（普通 HTML 限制 8 MiB），截断读取后立即关闭底层连接、绝不放回连接池。
  2. **`requests.Response` 的布尔陷阱**：403 等非 2xx 响应执行 `bool(r)` 为 `False`，写 `x if r else None` 会把 403 的状态码/响应头误写为 `None`。全部须使用 `r is not None`。
  3. **302 `Location` 参数分隔符是混用的**：`d*` 节点路径参数全部为逗号分隔；但**裸域 `fpvcdn.com` 前三个参数（`key,end,ip`）用逗号连接，后续参数（`speed`、`buffer`、`initial_buffer`）用斜杠 `/` 分隔**。只按逗号切分会导致 `ip` 值吞入后续路径段，且把 `speed` 等漏判为不存在。客户端业务代码应把 `Location` 原样交给播放器，切勿自行重写参数。

---

## 1. 环境基线（脱敏）

| 项目 | 本次观测结果 |
| --- | --- |
| 大致出口地区 / CF-RAY 后缀 | `loc=US`（美国）；CF-RAY 后缀与 `colo` 均为 **`SJC`**；`Server: cloudflare` |
| 出口链路性质 | 桌面沙箱/代理环境（本地回环 HTTP 代理 + Mihomo TUN 网卡）。不设 HTTP_PROXY 的直连与走 HTTP 代理在强制同一目标 IPv4 时，出口来源 IP 相等（布尔值为 `true`） |
| 本机 IPv6 能力 | 本机网卡无全球单播 IPv6 地址（原生 IPv6 直连不可达） |
| 出口 IPv4-only 行为 | 强制目标 A 记录字面量连接时，到 `www.guru.porn` 与 `fpvcdn.com` 的出口均为**固定同一 IPv4**（6 条新隧道 distinct IPv4 计数 = **1**，跨主站与 CDN 来源 IP 相等布尔值为 `true`） |
| 出口 IPv6 行为（域名代理解析） | 出口来源确为 IPv6，但**每条新建隧道都会轮换一个不同的 IPv6 地址**：到主站 6 条新隧道有 **6 个不同 IPv6**，到 `fpvcdn.com` 6 条新隧道也有 **6 个不同 IPv6**，且主站隧道与 CDN 隧道之间来源 IPv6 两两不相等（相等布尔值为 `false`）。**同一持久隧道内部连续请求来源 IP 恒定**（distinct=1）。这是本轮 `'Wrong IP'` 复现的核心环境变量 |
| DNS 记录规模 | `www.guru.porn` A=2 / AAAA=2；`fpvcdn.com` A=2 / AAAA=2 |

---

## 2. 总览对照表

归类口径：`一致有效`（与原报告或 2026-12-25 早前 plan 审查一致）/ `确认变化或失效` / `受网络环境影响（波动）` / `本次无法判定`。

| 复核项 | 归类 | 本次实测证据与对照结论 |
| --- | --- | --- |
| 首页结构与封面懒加载属性 | **一致有效** | `200`，`server=cloudflare`、`cf-cache-status=DYNAMIC`、`x-frame-options=SAMEORIGIN`；gzip 50.1 KB / 解压 350.8 KB；`div.new_page` ×2，`.cookiesBanner.hidden` 存在；`#list_videos_videos_watched_right_now` 标题 “Full Porn”、15 卡全 `data-src`（0 非 `data:` 的 `src`）；`#list_videos_most_recent_videos` 25 卡全 `src`（标题文本含隐藏的 “Reset Filters” 文案 “Most Recent Full Porn Reset Filters”） |
| 分页器容器 `current` vs `a.current` | **一致有效**（陷阱仍在） | `/latest-updates/2/` 容器 `current="1"`，`a.current` 文本为 `"2"`；时间筛选页 p2/p3 同样容器恒 `"1"`、`a.current` 分别为 `2`、`3` |
| `/categories/` 伪分页 | **一致有效** | `/categories/` 与 `/categories/2/` 均 **354** 个 `a.item`，有序列表逐一完全相等 |
| `/models/` 头像 `data-original` | **一致有效** | 30 卡/页，`li.last=773`；其中 **9 张有头像卡全部使用 `img[data-original]` 且 `src` 为 `data:` 占位**，其余 **21 张是 `.no-thumb` 无头像卡**（9/30 是正常形态分布而非属性失效） |
| `/sites/` 卡片与页数 | **一致有效** | 30 卡/页，`li.last=34`（仍为 34 页） |
| 坏排序路由 | **一致有效** | `/models/top-rated/`、`/sites/top-rated/` 返回 `200`、canonical `/top-rated/`、25 张全站视频卡；`/sites/most-popular/` 返回 `200`、canonical `/most-popular/`、25 卡 |
| `networks` 与 `sites` 双命名空间 | **一致有效** | `/networks/brazzers-com/` `200` vs `/sites/brazzers-com/` `404`（459 B、JS 跳 `404.php`）；`/sites/daughter-swap/` `200` vs `/networks/daughter-swap/` `404`（459 B 硬 404） |
| 搜索第 1 页 `a.next` 陷阱 | **一致有效** | `?q=lily` 与 `/search/lily/` 24/24 重叠；第 1 页 `a.next` 仍指向 `/search/2/?q=...`，实际请求它与第 1 页 **24/24 完全重复**；`/search/lily/2/` 与第 1 页 **0 重叠**，其 `a.next` 指向 `/search/lily/3/` |
| `/search_suggestion.php`（`query=ana`） | **一致有效** | `lang=en` 与 `lang=zh` 均 `200 application/json`，各 20 条建议，分组为 categories / channels / networks / pornstars；`zh` 下 categories 的值集合与 `en` 不同（中文翻译生效） |
| `/zh/` 多语言首页 | **一致有效** | `200`，`<html lang="zh">`，解压体积约 352 KB |
| 详情页 JSON-LD 与 `<source>` | **一致有效** | `<source>` 2–3 档（新片常见 `2160p/720p/480p`，部分老片仅 2 档），`selected` 恒在 `720p`；JSON-LD `uploadDate` 为合法 `YYYY-MM-DD`，`duration` 仍为坏值 `"PTHMS"`；详情响应下发 `kt_acctoken` |
| 广告卡 `.ourdreamai-native` 与相关推荐 AJAX | **一致有效** | SSR `#list_videos_related_videos_items > .item` 共 15 项：1 广告卡 + 14 视频卡；`get_related_videos.php`（`count=15`）`offset=15` 与 `offset=30` 均为 15 项（1 广告 + 14 视频），`offset=45` 为 4 项（1 广告 + 3 视频，约 13.4 KB），`offset=60` 为 `200` **0 字节 0 项** |
| 404 / 403 分级 | **一致有效** | 坏详情硬 404（`404`、459 B、含跳 `404.php` 的 JS、0 卡）；`/videos/`、`/networks/` 软 404（`404`、约 248.5 KB、`body` 含 `404_page` 类、`div.thumb-404` 存在、共 15 个 `.item` 其中 **14 张真视频卡**）；无效数字 embed（`404`、314 B、标题 `404 / Page not found`）；`/login/`（`404`、0 B）；`/upgrade/`（`403`、0 B）。字节数与 plan 裸 HTTP 值一致（v2 浏览器值偏大系注入信标所致） |
| 图片/预览 CDN 外站 Referer | **一致有效** | `img.guru.porn` 与 `cast.guru.porn` 带外站 Referer + `Range: bytes=0-1023` 均 **`206`**，分别为 `image/jpeg` 与 `video/mp4`，含 `Content-Range`，实读 1024 B |
| RSS / Sitemap / `main.js` | **一致有效** | `/rss/`：`200 text/xml`、12 个 `<item>`；`/rss/models/2/`：`200 text/html`（HTML 列表页而非 XML，30 张演员卡，canonical `/models/`）；`/sitemap.xml`：`sitemapindex`、**375** 个子图（正常增长）；`/js/main.js` **不带 Referer** 亦 `200`（约 24 KB，0 重试） |
| `d*.fpvcdn.com`（Angie）直链 Range | **一致有效**（且有更强发现） | 直接 302 到 `d*` 的源带 `Range` 均 `206`、`Server: Angie`、`Content-Type: video/mp4`、首部含 `ftyp`，`end - now ≈ 3597s`；`reftag` 尾对应真实档位（`_2160.mp4` / `_720.mp4` / `_480.mp4`）。**Angie `d*` 节点不严格校验来源 IP 变化**：即使 IPv6 签名链接改用强制 IPv4 连接去拉（或反之），依然全部 `206` |
| `d*` 302 参数键与 IP 一致性 | **一致有效** | `param_keys` 恒为 7 键：`['buffer','country','end','ip','key','reftag','speed']`（全逗号分隔）；`loc_ip == decoded(kt_acctoken)` 在 IPv4-only 与 IPv6 出口下均为 **`true`**，协议族一致 |
| `/get_file` 防盗链主矩阵 | **一致有效** | 下表所列主项在 2 部独立影片 × 同 Session/新连接 × 各 4 次重复下全部稳定（详见 §4） |
| 仅带 `PHPSESSID`（不带 `kt_acctoken`） | **确认变化或失效** | v2 报告称只带 `PHPSESSID` 返回 403；本次 `only_PHPSESSID` 在同 Session 与新连接下**全部 `4/4` 返回 `302`**（伪造 `PHPSESSID` 仍 403，配外站 Referer 仍 403）。服务端 PHP 会话本身持有取流凭据；但客户端实现仍应固定透传 `kt_acctoken`，不依赖此替代行为 |
| 无 Cookie 在同 Session 上的表现 | **受网络环境影响（波动）** | 在单一已加载详情的持久同源隧道内不带 `Cookie` 头后续取流曾测到 **48/48 `302`**；但在连接池多隧道切换的其他轮次又测到稳定 `403`。与隧道/出口 IP 状态相关，不是稳定契约 |
| `fpvcdn.com` 裸域首跳存在与参数形态 | **一致有效**（相对 plan 新增发现成立，细节修正） | 裸域首跳确实存在，且同片同档在短时间内结果确定（非随机节点漂移）。首跳 `param_keys` 实际为 **6 键**：`['buffer','end','initial_buffer','ip','key','speed']`（缺 `country`，首跳无 `reftag`；`speed/buffer/initial_buffer` 以 `/` 分隔）。plan 早前记录「仅含 `key/end/ip`」系只按逗号解析导致漏掉斜杠后的参数。`end - now ≈ 3597s`；修正解析后 `loc_ip == kt_ip` 亦为 **`true`** |
| 裸域 `403 'Wrong IP'` 复现性 | **受网络环境影响（波动）**（当前网络 IPv6 下 100% 复现，IPv4 下不复现） | IPv6 出口下：同 Session **3/3**、新连接 **3/3** 均为 `403`、`Server: cloudflare`、`Content-Type: text/plain`、8 字节正文 `'Wrong IP'`；IPv4-only 出口下：同/新 Session 各 **3/3** 跟链后全部最终 **`206`**。根因见 §3.2 |
| `/embed/{id}/` `reftag` 尾 `_480.mp4` 字面规律 | **确认变化或失效**（限定条件字面失效，480p 实质不变） | 直接落 `d*` 的 embed 302：`reftag` 尾 **100% 为 `_480.mp4`**（含 2 档老片）。但命中裸域的 embed：首跳 `Location` **完全没有 `reftag` 键**；IPv4 下跟到二跳 `*.ahcdn.com` 才出现 `reftag` 参数，且该 `reftag` 值以 `.mp4` 结尾、包含 `_480` 标记（布尔验证 `true`）；IPv6 下首跳已 403 看不到二跳。因此 embed 实际内容仍是 480p，但「所有 302 都能直接读 `reftag` 尾为 `_480.mp4`」不成立 |
| `Origin` 头兼容性 | **一致有效**（本次新增验证项，全部通过） | `Origin: https://www.guru.porn` 对 `/get_file`、跟链 CDN 以及 `d*` / 裸域（IPv4）直链均**无负面作用**，不会触发 403（详见 §3.3） |
| `/latest-updates/` 时间筛选**分页机制** | **一致有效**（与 plan 2026-12-25 结论一致，v2 分页异常已不复现） | 5 个筛选（`3-days`、`this-week`、`this-month`、`3-months`、`6-months`）第 1/2/3 页**全部 `200`**，分页器 `li.page` 页码均为 `1–5`（无 `li.last` 链接），`ov12=ov23=ov13=0`；`3-days` 第 3 页 **4 条**，其余 `/3/` 均 **25 条** |
| `/latest-updates/` 时间筛选**筛选语义** | **确认变化或失效** | **5 个时间筛选第 1 页的 25 条结果集两两 `25/25` 完全相同**（10 组两两比较全部重叠 25/25）。对 `3-months`、`6-months` 第 1 页（各 2 部）与第 3 页（各 1 部）详情 JSON-LD `uploadDate` 抽样：第 1 页均为 `2026-12-24`（距复核日 1 天），第 3 页均为 `2026-12-21`（4 天前），与 `3-days` 抽样日期完全相同。结论：**分页结构修好了，但 5 个时间窗口参数均被忽略，返回同一个短窗口最新列表** |
| 14 个不同页面响应稳定性与延迟基线 | **一致有效** | 连续 14 个页面（首页、latest p1/p2、分类索引与详情、演员索引与详情、站点索引与厂牌详情、网络详情、标签详情、搜索 p2、视频详情、`/zh/`）：**14/14 `200`，最终失败 0，传输层重试 0，`IncompleteRead`/断连 0**。耗时 **min 516.6 ms / median 860.0 ms / max 1678.5 ms**；gzip 体积 **45,247–67,584 B**（中位 47,314 B；首页 49,889 B，详情最大 67,584 B） |
| 文档内部 fixture 数量说明 | **确认变化或失效** | `guru-analysis.md` §6.3 末尾仍写「沿用初版 14 个片段，本版新增结论尚未生成 fixture」；实际目录已有 **26 个样本文件 + README（共 27 项）**，与 plan A3 一致 |

### 本次无法判定项（受环境边界限制，不强行下结论）

1. **固定不变 IPv6 单地址下裸域是否仍报错**：本网络 IPv6 每开新隧道必换地址，本机又无原生 IPv6 网卡，无法构造「主站连接与 `fpvcdn.com` 连接来源 IPv6 相同且固定」的对照组。逻辑上 IP 相等应通过校验，但是否另有 IPv6 特定限制需外部固定 IPv6 网络验证。
2. **Android 真机网络栈表现**：本环境为桌面沙箱代理/TUN 出口，不能替代手机 Wi-Fi（家庭宽带 IPv4/固定前缀 IPv6）与运营商移动网络的出口行为。

---

## 3. 三项重点问题的独立结论

### 3.1 当前网络下 `fpvcdn.com` 裸域出现频率

1. **跨时期混合大样本（11 部影片）**：
   - 取样来源：首页 Most Recent 2 部、首页 watched 2 部（额外补充）、`/latest-updates/100/` 1 部、`/latest-updates/3000/` 2 部（含 2 档老片）、`/top-rated/` 2 部、`/most-popular/` 2 部；详情与 embed 各在 IPv6 出口与 IPv4-only 下各测一轮。
   - **影片维度**：**1 / 11 部（9.1%）**命中裸域，且 IPv4/IPv6 命中的是同一部同一档（资产/档位级确定，非请求随机）。
   - **详情源维度**：合计 **2 / 62（3.2%）**（IPv6 下 1/31、IPv4 下 1/31）。该片仅 `480p` 落裸域，`2160p` 与 `720p` 均落 `d*`。
   - **embed 源维度**：合计 **6 / 62（9.7%）**（IPv6 下 3/31、IPv4 下 3/31）。命中影片的 embed 全部档位均落裸域。
   - 其余 10 部（`/latest-updates/100/`、`/latest-updates/3000/`、watched、`top-rated`、`most-popular` 及另一部 Most Recent）**全部 0 裸域**。
2. **裸域高度集中在「最新上传的特定批次」**：
   - 后续对当时首页 Most Recent 前 4 部（`uploadDate` 均为 `2026-12-24`）即时复测，其中 **3 部命中 `480p` 裸域 + embed 裸域**（前 3 部中 2/3 命中，最新前 3 候选另轮检测也出现过 2/3 命中）。
   - 结论：裸域频率随抽样时刻与最新片构成明显变化，不能用一个固定百分比概括；稳定规律是——**老片/中期片与榜单片基本都走 `d*`；近 1–2 天部分新片的详情 `480p` 与全部 embed 档容易落裸域，而这些片的 `2160p`/`720p` 详情档通常仍落 `d*`**。

### 3.2 `403 'Wrong IP'` 是否复现及触发条件

**在当前网络下明确、稳定复现。根因是「本网络 IPv6 出口按新隧道轮换 IP 地址」叠加「裸域 `fpvcdn.com` 严格比对签名 `ip` 与连接来源 IP」，并非单纯的 IPv4/IPv6 协议族不一致，也不是站点节点随机故障。**

- **链路形态对照**：
  - 正常主链：`/get_file` → `302 https://dXXXXXX.fpvcdn.com/...`（7 键）→ `206`（Angie）。
  - 裸域链首跳：`/get_file` → `302 https://fpvcdn.com/...`（6 键：`buffer/end/initial_buffer/ip/key/speed`，无 `country`、首跳无 `reftag`）。
    - **IPv6 签名（或连接来源 IPv6 与签名不符）**：首跳直接 **`403`**，`Server: cloudflare`，`Content-Type: text/plain`，正文 8 字节 `'Wrong IP'`，无 `Content-Range`、无 `ftyp`。
    - **IPv4 签名且后续连接保持 IPv4**：首跳返回 **`302`**（`Server: cloudflare`），跳向二跳 **`ip<9位数字>.ahcdn.com`**（**注意：这是 `ahcdn.com` 域，不属于 `fpvcdn.com` 域！**）→ 二跳返回 **`206`**，`Server: nginx/1.22.0` 或 `nginx/1.26.2`，`Content-Type: video/mp4`，含 `ftyp`，`Content-Range` 正常（例如 480p 文件总大小约 152 MB / 187 MB / 193 MB，与同片详情 480p 一致）。
- **根因证据链**：
  1. 修正 `Location` 混合分隔符解析后，裸域 URL 里签名携带的 `ip` 与 `kt_acctoken` 解码出的 IP **完全相等**（`loc_ip == kt_ip` 为 `true`，族别与 `kt` 一致）——说明 `/get_file` 签名本身没签错。
  2. 但在本网络普通域名解析模式下，访问 `www.guru.porn` 的持久隧道与访问 `fpvcdn.com` 必须另建的新隧道，出口 IPv6 **不是同一个地址**（同一 `requests.Session` 对象也无法跨域共用同一条底层隧道）。裸域严格比对来源 IP，因 `A ≠ B` 返回 `'Wrong IP'`。
  3. 交叉实验：把 IPv4 签名的裸域链接放到 IPv6 出口（`family=any`）去请求 → `403`；把 IPv4 签名链接全程保持强制 IPv4-only → 同 Session 3/3、新 Session 3/3 均经二跳拿到 `206`。把 IPv6 签名裸链改走强制 IPv4 CDN → 也 `403`（来源 IPv4 ≠ 签名 IPv6）。
  4. `d*` 的 Angie 节点行为不同：跨来源 IP 甚至跨 v4/v6 族连接请求 `d*` 直链仍全部 `206`，所以常规主链在本网络 IPv6 隧道轮换下依然可靠。
- **工程影响**：
  - `HostAllowlist` 的 `*.fpvcdn.com` 不匹配裸域 `fpvcdn.com`；且即便支持了裸域，IPv4 链的**第二跳在 `*.ahcdn.com`**——若下载器、校验器或自定义缓存逻辑对每一跳做域名白名单校验，仅加 `fpvcdn.com` 仍会在二跳被拦。`routeHeadersForUrl()` 对 `ahcdn.com` 返回空 headers，但实测二跳不带 Referer/Origin 也 `206`。
  - 在「IPv6 每隧道换地址」的网络里，裸域遇 `'Wrong IP'` 时**重拉详情页刷新 cookie 无效**（重刷后下一跳仍拿到新 IPv6），必须有防无限重试与明确报错兜底。

### 3.3 `Origin` 头是否安全

**结论：安全。`SiteRegistry.routeHeadersForUrl()` 同时注入 `Referer: https://www.guru.porn/` 与 `Origin: https://www.guru.porn` 与 Guru 防盗链完全兼容，不会引发额外 403。**

> 说明：测试 `/get_file` 的四种头变体时，均固定携带有效的 `kt_acctoken` Cookie（否则「无 cookie 403」会掩盖 `Origin` 的真实影响）。

| 目标 / 链路 | ① 仅同源 Referer | ② 同源 Referer + `Origin: https://www.guru.porn` | ③ 无 Referer 无 Origin | ④ 外站 Referer |
| --- | --- | --- | --- | --- |
| `/get_file`（多片 `d*` 源与裸域源；nat 与强制 IPv4 两种出口；同 Session 与新 Session 各 3 次） | 全部 `302` | 全部 `302`（跳转目标 host 类型与①一致） | 全部 `302` | 全部 `403`（若再带外站 Origin 同样 `403`） |
| `/get_file` 起每跳透传同组 Referer/Origin 跟随至终点 | `d*` 全 `206`；裸域 IPv4 下最终 `206` | `d*` 全 `206`（`Angie`）；裸域 IPv4 下最终 `206` | `d*` 全 `206`；裸域 IPv4 下最终 `206` | `/get_file` 入口即 `403` |
| `d*.fpvcdn.com` CDN 直链（Angie，3 条不同源；同 Session 4 次、新连接 3 次；nat 与 IPv4 均测） | 全 `206 video/mp4` 含 `ftyp` | 全 `206` 含 `ftyp` | 全 `206` 含 `ftyp` | **也全 `206`**（补充测「外站 Referer + 外站 Origin」同样全 `206`；防盗链在 `/get_file` 入口完成） |
| 裸域 `fpvcdn.com` CDN 直链（同 Session ×3） | IPv4 最终 `206`；IPv6 `403` | IPv4 最终 `206`；IPv6 `403`（与无 Origin 一致） | IPv4 最终 `206`；IPv6 `403` | IPv4 直链也最终 `206`（二跳 `ahcdn.com` 不敏感）；IPv6 `403`（`ip` 校验优先于 Referer，与 Origin 无关） |

---

## 4. `/get_file` 防盗链矩阵复测明细

测试对象为稳定 302 到 `d*` 的源，每项在同 Session（复用连接）与全新 Session（新隧道）下各测 4 次：

| 测试条件 | 同 Session 状态码 | 新连接状态码 | 备注 |
| --- | --- | --- | --- |
| `kt_acctoken` + 同源 Referer | `302,302,302,302` | `302,302,302,302` | 与既有结论一致 |
| `kt_acctoken` + 无 Referer | `302,302,302,302` | `302,302,302,302` | 同源 Referer 非强制，但外站 Referer 禁止 |
| 无 Cookie + 同源 Referer（干净全新连接） | `403,403,403,403` | `403,403,403,403` | 稳定 403（约 0.37–0.63s） |
| 伪造 Cookie（乱码 Base64 / 非真实公网文档段 IP 的 Base64） | `403,403,403,403` | `403,403,403,403` | 稳定 403（同隧道内伪造 Cookie 也会显式触发 403） |
| 去掉 `v-acctoken`（保留 `kt_acctoken` 与同源 Referer） | `403,403,403,403` | `403,403,403,403` | 立即返回 403（0.37–0.65s），不挂起 |
| `HEAD` + `kt_acctoken` + 同源 Referer | `302,302,302,302` | `302,302,302,302` | HEAD 行为与 GET 一致 |
| `HEAD` + 无 Cookie | `403,403,403,403` | `403,403,403,403` | 稳定 403 |
| `kt_acctoken` + 外站 Referer | `403,403,403,403` | `403,403,403,403` | 稳定 403（约 0.37–0.68s） |
| **仅带真实 `PHPSESSID` Cookie（无 `kt_acctoken`）+ 同源 Referer** | **`302,302,302,302`** | **`302,302,302,302`** | **与 v2 文档「403」不一致（已放宽/服务端会话持有凭据）**；伪造 `PHPSESSID` 为 403，配外站 Referer 为 403 |

---

## 5. 对 `guru-review-and-adaptation-plan.md`「阶段 0 前置问题」的结论

计划原文阶段 0 要求：「在真机（Wi-Fi 与移动网络各一次）核实：裸域 `fpvcdn.com` 的 `403 'Wrong IP'` 是否仍出现（区分双栈 IPv4/IPv6 差异与站点节点故障），以及携带 `Origin` 头请求 `/get_file` 与 `fpvcdn.com` 是否正常。」

### 5.1 可以解除的顾虑

1. **`Origin` 头兼容顾虑彻底解除**：桌面侧 IPv6 与 IPv4-only 双环境矩阵已全部验证 `Origin: https://www.guru.porn` 兼容，无需再把 `Origin` 作为阻塞性问题留到真机排查。`routeHeadersForUrl()` 的现有组合可直接用（需保证 `matched.baseUrl` 确为 `https://www.guru.porn`）。
2. **常规 `d*.fpvcdn.com` 主链稳定性顾虑解除**：`d*` 节点 `206` / `video/mp4` / `ftyp` 表现稳定，且对来源 IP 变化、跨协议族连接、Referer/Origin 均不敏感。正常详情页 `<source>` 的 `2160p/720p` 大多走这条可靠主链。
3. **`/get_file` 防盗链与签名时效无异常收紧**：主矩阵（Cookie + Referer + `v-acctoken`）结果与文档一致；无 `v-acctoken` 立即 403 而非挂起，客户端超时（20–30s）不会卡死。

### 5.2 必须保留的防御（部分需要加强）

1. **裸域与 `ahcdn.com` 二跳白名单防御必须保留**：
   - `mediaHosts` 只配 `*.fpvcdn.com` 不够；若要让 IPv4 裸域链可播，需要同时考虑裸域 `fpvcdn.com` 与二跳 `*.ahcdn.com` 在白名单/缓存/下载/校验链中的放行边界。
   - 但 `*.ahcdn.com` 是跨域新后缀，**建议在真机确认其二跳稳定性与信任范围后再决定是否纳入长期静态白名单**，不要不加验证就宽泛放行。
   - **优先走详情页 `<source>` 的 `720p` 作为主默认清晰度**（本次观测裸域在详情侧集中打 `480p`）；**不要把 `/embed/{id}/` 当作可靠播放降级兜底**（受影响新片 embed 全档落裸域，IPv6 不稳网络下全灭）。
2. **`403` 恢复必须防死循环，并区分 `'Wrong IP'` 与普通鉴权失败**：
   - 保留计划「遇 403 重拉详情刷新 `kt_acctoken` 与 `v-acctoken` 一次，仍失败即停止报错」。
   - 补充：若响应体为 `'Wrong IP'`，表示来源 IP 与签名不符（在 IP 轮换网络下重刷 token 无效），应直接停止重试并提示「网络出口 IP 变化或当前清晰度源不可用，建议切换清晰度/网络」。
3. **MP4 播放、缓存与域名白名单既有改造项全部保留**：
   - `PlaybackValidator` 必须支持非 HLS（检查 `Content-Type: video/mp4`、`ftyp` 或 `Content-Range` 等，不能只看 `#EXTM3U`）。
   - 不持久化 302 后的 CDN 签名直链（TTL 1h + 绑 IP）；缓存键剔除 `v-acctoken`；跨站逻辑显式白名单隔离新空间，勿误走 `123`/`LTX` 二元分支。
   - 客户端不要把 `Location` 拆解重组（混用 `,` 与 `/` 分隔符），直接把 `Location` 原样交给播放器跟随跳转；跨域 302 时确认播放器头注入逻辑不会把外站或错误站点的 `Referer` 塞给 `/get_file`。
4. **时间筛选功能不可直接信任路由参数（需补进适配方案约束）**：
   - 虽然 5 个时间筛选分页已修好（均 200、零重叠、页码 1–5），但 **5 个筛选第 1 页结果集 25/25 完全相同，时间窗口语义失效**。
   - 客户端若做时间筛选 UI，应隐藏/禁用，或拉取后按详情 JSON-LD `uploadDate` 做本地过滤，并保留按 `slug` 去重防御。
5. **文档与样本说明维护建议**（本次未改动原文件）：
   - 修正 `guru-analysis.md` §6.3「仅 14 个 fixture」的过时说明；把 §1.4「仅 `PHPSESSID` 必 403」更新为本次实测状态并注明仍须带 `kt_acctoken`；在 `embed` 与 `Location` 参数说明中补充裸域变体（首跳 6 键、混用 `/` 分隔、无 `reftag`、IPv4 二跳 `ahcdn.com`）。

### 5.3 阶段 0 真机验证的收窄清单（剩余唯一硬前置）

桌面侧能隔离的变量均已隔离，真机阶段 0 不再需要对 `Origin` 大海捞针，只需在 Android 真机 **Wi-Fi 与移动数据各一次**验证同一件事：

- **样本**：2 部当前详情 `480p` / embed 落裸域的最新片（另看其 `720p` 是否走 `d*`）+ 2 部常规 `d*` 片。
- **动作**：用真实 Media3/OkHttp 走 `resolveDirectPlayback()` 直链播放，跟随 `fpvcdn.com → ipXXXX.ahcdn.com` 二次 302，验证起播、Range Seek、切清晰度，并记录裸域在真机固定/半固定出口 IP 下的实际成功率。
- **决策分支**：
  - 真机裸域链路可稳定 `206`：再放开裸域 `fpvcdn.com` 与（经确认的）二跳 `*.ahcdn.com` 白名单。
  - 真机裸域仍报 `'Wrong IP'` 或二跳不可控：默认选 `720p`（优先 `d*`），对裸域命中源给出明确的「当前档位源不可用，请切换其他清晰度」提示，依靠有限次刷新 + 熔断保证不死循环。
