# JHS-enhance 的 JavDB 实现分析，以及对 123 只读接入的借鉴

- 分析对象：`https://github.com/fireinrain/JHS-enhance`（clone 至本机 `C:/code/REA/jdb/ref/JHS-enhance`（不随本仓库分发），commit `f0b00d6`，2026-12-16）
- 对照对象：[`jdb-readonly-design.md`](jdb-readonly-design.md)（APK 逆向结论，同目录 [`jdb-readonly-design.md`](jdb-readonly-design.md)，下文简称 handoff）
- 实测日期：2026-12-24（只读请求，未改手机 App 数据；测试脚本在本机 `C:/code/REA/jdb/work/probe_jdb.py`（含测试设备凭证，仅存本机，不进仓库），测试设备凭证沿用 handoff，不写入本文）
- 结论范围：只讨论只读数据（短评、相关清单、剧照、预告、元数据），不涉及登录后互动、播放 `/play`、VIP/广告
- **阅读提示**：第 1~9 节为早期（未登录态）结论；**最终可实施结论以第 10、11、13 节（含真实账号实测）为准**，尤其注意第 13 节的图片 URL/UA、HLS、字段计数与 DMM `cover.hd` 修正。

---

## 0. 一句话结论

1. **JHS-enhance 的 JavDB 代码混用了两套签名**：
   - **新版设备签名 v2**（`X-JD-Key/Device/Ts/Nonce/Sign`，HMAC-SHA256）：用于 `getReviews`、`related`，**目前可用**；
   - **旧版 `jdSignature`/`jdsignature`**（`ts.lpw6vgqzsp.md5(ts+salt)`）：用于 `searchMovie`、`getMovieDetail`、`getMagnets`、`top250`、`playback`、`login`，**实测已全部返回 `UpgradeRequired`（請更新 App 到最新版本後再試）**，属于历史遗留死代码，不能照搬。
2. **handoff 的“四项都需要登录”结论需要修正**（实测）：
   - **短评、相关清单不需要登录**，但必须传 **JavDB 的影片 hash id**（如 `QNE0M` / `gyPBgg`），传编号（`SNIS-229`）或数字 id 会得到 `ResourceNotFound` / 空列表；
   - **`/api/v4/movies/{hash}`（剧照 + 预告）仍然需要登录**（`JWTVerificationError`）；
   - **编号 → hash id** 可以通过 JavDB 网页搜索匿名解析（`https://javdb.com/search?q=SNIS-229&f=all` → `/v/QNE0M`，实测可用），不一定要登录 API；
   - **剧照/评分/时长/创作者** 也能从 JavDB 网页详情页匿名拿到（实测 `https://javdb.com/v/QNE0M` 含 `.preview-images .tile-item` 剧照与评分/时长等）；网页上的预告仍要求登录（`data-auth-open="signin"`）。
3. **脚本最值得借鉴的不是签名，而是“数据获取后的工程经验”**：hash id 解析、短评分页/限速/重试、评论链接化与关键词过滤、`normalizeCoverUrl`（统一到 `c0.jdbstatic.com`）、DMM 多画质预告链（Affiliate API → GraphQL → DMMRSC → Javxy）、多源剧照兜底、磁力排序过滤、以及批量评分时的限速/缓存策略。
4. **不要照搬**：旧版 MD5 签名、把用户名密码放 URL query 的登录、硬编码第三方 token（DMMRSC/Javxy/DMM affiliate）、`innerHTML` 直接拼接 API 字段、缺失的时钟偏移校正。

---

## 1. 代码地图：JHS-enhance 里跟 JavDB / 相关能力有关的文件

| 文件 | 作用 | 关键点 |
| --- | --- | --- |
| `src/api/javdb.js` | JavDB API 封装（新旧签名混用） | `normalizeCoverUrl`（L3）、设备 v2 签名（L5-244）、旧版 `buildSignature`（L246-257）、`getReviews`（L260）、`searchMovie`（L269）、`getMovieDetail`（L287）、`related`（L313）、`getMagnets`（L333）、`playback`（L339）、`login`（L349）、`top250`（L358） |
| `src/plugins/review.js` | JavDB/JavBus 详情页短评区块 | 折叠/展开、`sort_by=hotly`、分页加载更多、评论关键词过滤、链接识别 + 115 离线按钮（L49-149） |
| `src/plugins/related.js` | 相关清单区块 | 折叠/展开、分页加载更多、展示名称/影片数/收藏数/浏览数/创建时间（L14-92） |
| `comment.js` | 独立油猴脚本：JavDB 短评完整显示 | 设备 v2 签名；`limit=100` 逐页拉全量；500-800ms 随机间隔 + 指数退避重试；客户端每页 50 条分页（L27-30、L563-637） |
| `filmlist.js` | 独立油猴脚本：JavDB 相关清单 | 设备 v2 签名；`limit=24`；手动上一页/下一页；页面缓存（L373-459） |
| `src/plugins/hit-show.js` | JavDB 热播榜 + 列表评分回填 | 调 `playback`；`loadScore` 逐条调 `getMovieDetail` 取 `score`/`watched_count`，500ms 间隔、失焦暂停、localStorage 缓存（L114-137） |
| `src/plugins/top250.js` | JavDB Top250 页面改造 | 调 `top250`；需要 `jhs_appAuthorization`；有登录弹窗（L61-195） |
| `src/plugins/fc2.js` | FC2 弹窗详情 | 用 `getMovieDetail` 展示创作者、剧照、评分、时长；用 `getMagnets` 展示磁力；再挂评论/清单（L120-185） |
| `src/plugins/screenshot.js` | 多源预览图/剧照 | javfree / projectjav / javstore 三源顺序抓取 + 弹层切换来源、缩放、下载（L4-235、L239-392） |
| `src/plugins/preview-video.js` | JavDB 详情页预告替换 | 用 DMM 多画质替换原生 `<video>`；画质按钮；错误清缓存重试；静音记忆；快进快捷键（L31-187） |
| `src/plugins/bus-preview-video.js` | JavBus 预告弹层 | 同样基于 DMM 多画质，弹层播放 + 画质切换（L33-116） |
| `src/api/dmm.js` | DMM 预告解析 | Affiliate API 搜索（3 种关键词尝试）→ `digitalapi` 播放页解析 `const args` 的 `bitrates` → 画质映射；GraphQL fallback（L32-204） |
| `src/api/dmm-graphql.js` | DMM GraphQL 回退 + 高清封面 | `legacySearchPPV` 查询；`loadDmmCover` 拼 `pics.dmm.co.jp/...pl.jpg`（L47-180） |
| `src/api/dmmrsc.js` | DMMRSC 聚合 API | `getCover`、`getTrailer`（返回多画质 `qualityMap`，域名/token 在源码里 XOR 混淆）（L1-59） |
| `src/api/javxy.js` | Javxy 聚合 API | `/trailers/{code}`、`/covers/{code}`；来源归一化、JP 源失败 30 分钟冷却（L49-237） |
| `src/plugins/javopen-preview-video.js` | DMMRSC 多源视频预览 | 独立按钮、弹层播放器、HLS（hls.js）、画质切换保留进度（L132-229） |
| `src/plugins/highlight-magnet.js` + `detail-page-button.js` | 磁力排序/过滤面板 | 按日期/大小/文件数多键排序、可拖拽优先级；高清/4K/字幕/cnsub 标签并集过滤；4K 行高亮（L34-143；面板 L153-340） |
| `src/plugins/actress-info.js` | 创作者资料 | 抓日文 Wikipedia：生日/年龄/身高/体重/三围/罩杯，localStorage 缓存（L22-91） |
| `src/plugins/cover-button.js` | 列表页封面快捷按钮 | 长缩略图/预览视频/鉴定/第三方跳转/复制编号/下载封面（L60+） |
| `docs/de.js` | 仓库内附带的另一份脚本（JAV老司机-新 v2.8.0） | 更完整的 JavDB API Tab（磁力/短评/清单）、详情页渲染、评分/剧照字段兼容；但同样用旧版 `jdSignature`，现在整体不可用；其渲染/分页/UX 思路可参考（L1600-1977、L4546-4562、L5385-5463） |
| `docs/analysis.md` / `docs/optimization-review-4.md` | 仓库自带审查报告 | 已指出 XSS、硬编码密钥、登录凭证放 URL query 等问题（可快速定位脚本的坑） |

---

## 2. 实测结果（2026-12-24）

### 2.1 API 请求矩阵

| 请求 | 签名/头 | 结果 | 说明 |
| --- | --- | --- | --- |
| `GET /api/v4/movies/QNE0M?from_rankings=false` | 旧版 `jdSignature`（camel/lower 都试了，带/不带版本头） | `success:0 action:UpgradeRequired` | 旧版签名已被服务端拒绝 |
| `GET /api/v2/search?q=SNIS-229&...` | 旧版 `jdsignature` | `UpgradeRequired` | 同上；脚本的 `searchMovie` 已失效 |
| `POST /api/v1/sessions?username=...&password=...` | 旧版 `jdsignature` + multipart 头 | `UpgradeRequired` | 脚本的 `login` 已失效 |
| `GET /api/v1/movies/QNE0M/reviews?sort_by=hotly&page=1&limit=5` | **设备 v2**（无 Bearer） | `success:1`，`data.reviews` | **匿名可用**；`QNE0M` 是 `SNIS-229` 的 hash id |
| `GET /api/v1/movies/gyPBgg/reviews?...` | 设备 v2（无 Bearer） | `success:1`，2 条 | 匿名可用 |
| `GET /api/v1/movies/SNIS-229/reviews?...` 或 `/movies/123456/reviews` | 设备 v2 | HTTP 404 `ResourceNotFound` | 路径只认 hash id，不认编号/数字 id |
| `GET /api/v1/lists/related?movie_id=QNE0M&page=1&limit=20` | 设备 v2（无 Bearer） | `success:1`，`data.{lists,current_page}` | 匿名可用；`limit=100` 实际最多返回 50 条 |
| `GET /api/v1/lists/related?movie_id=123456&...` | 设备 v2 | `success:1`，空 `lists` | 无效 id 不报错，只是空 |
| `GET /api/v4/movies/QNE0M?from_rankings=false` | 设备 v2（无 Bearer） | `success:0 action:JWTVerificationError` | 详情（剧照+预告）仍需登录 |
| `GET /api/v2/search?q=...` | 设备 v2（无 Bearer） | `JWTVerificationError` | 搜索 API 仍需登录 |
| `GET /api/v1/movies/QNE0M/magnets` | 设备 v2（无 Bearer） | `JWTVerificationError` | 磁力仍需登录 |
| 任意匿名接口 | 设备 v2，**不带 `X-JD-Key`** 或带错误 `X-JD-Key` | 仍然 `success:1` | 业务请求的 `X-JD-Key` 服务端不校验；建议仍按 App 发送 |
| 任意匿名接口 | 设备 v2，错误 `X-JD-Sign` | `InvalidSignature` | 签名校验正常 |
| 任意匿名接口 | 设备 v2，`ts` 偏移 ±120 秒 | 仍然成功 | 容忍窗口 ≥2 分钟；但偏移过大仍可能 `ClockSkew`，123 应保留时钟校正 |
| `GET /api/v1/startup?...` | 设备 v2 | `success:1`，`data.web_image_prefix = https://c0.jdbstatic.com/` | 可作图片域名归一化依据 |

### 2.2 短评分页的真实语义（以 `ZY5eq` 为例，共 63 条）

| `limit` | `page=1` | `page=2` | `page=3` |
| --- | --- | --- | --- |
| 3 | 3 条 | 3 条 | 3 条 |
| 20 | 20 条 | 20 条 | 20 条 |
| 48 | 48 条 | 15 条 | 0 条 |
| 100 | **50 条**（被截到 50） | 13 条 | 0 条 |

- `data` 里**只有 `reviews` 数组**，没有 handoff 实体类里的 `has_more`；是否还有下一页要靠 `reviews.size < limit` 或下一页为空判断。
- `limit` 上限实测是 **50**；`comment.js` 里 `apiPageLimit = 100` 实际每页只拿到 50，虽然它“翻到空页为止”的循环仍能工作，但请求数翻倍。
- 单条短评实测字段：`id`、`user_id`、`username`、`watched_count`、`status`、`status_title`、`score`、`content`、`likes_count`、`liked`、`created_at`。**没有** handoff 实体类里列的 `movie`、`user`、`number` 等嵌套字段（至少当前接口没有返回）。
- 相关清单实测字段：`id`、`name`、`description`（常为 null）、`movies_count`、`views_count`、`collections_count`、`is_default`、`share_info`、`created_at`。没有 `privacy`/`type`/`has_movie`。

### 2.3 JavDB 网页（匿名）实测

| 页面 | 结果 | 可用信息 |
| --- | --- | --- |
| `https://javdb.com/search?q=SNIS-229&f=all` | HTTP 200 | `.movie-list .item a.box[href="/v/QNE0M"]` + `.video-title strong` = `SNIS-229`；`javdb586.com` 镜像同样 200 |
| `https://javdb.com/v/QNE0M` | HTTP 200 | 评分 `4.16分, 由29人評價`、時長 `150 分鍾`、發行/片商/系列/演員、`.preview-images .tile-item` 剧照（实测 28 个节点，`href` 为 `_l_N.jpg`，`img` 为 `_s_N.jpg`，域名 `c0.jdbstatic.com`） |
| 同上，预告入口 | 页面上是 `data-auth-open="signin" href="/login"` | **网页预告需要登录**；没有拿到可匿名播放的预告 URL |

---

## 3. 相同功能：两边实现对比与结论

### 3.1 请求签名 / 设备认证

| 维度 | APK 逆向 / handoff | JHS-enhance | 评价 |
| --- | --- | --- | --- |
| 方案 | 设备注册 `/api/v2/devices` → 拿 `device_id/device_secret`；业务请求用 v2 canonical + HMAC-SHA256 | 同时实现 v2 设备签名（`createSignedHeaders`）和旧版 `jdSignature` MD5 | **handoff 的方案是正确方向**；脚本的旧版已失效，v2 部分与 handoff 等价 |
| 注册时 key | `NATIVE_KEY`（64 字符 ASCII）作 HMAC key | 用 `deviceSignBlock1/2` 两段 64 字节常量做 `SHA256(block2 || SHA256(block1 || msg))` | 两者数学上等价：实测 `block1 XOR 0x36 == NATIVE_KEY`，`block2 XOR 0x5c == NATIVE_KEY`，即标准 HMAC 的 ipad/opad；脚本只是把 key 做了 XOR 混淆 |
| 业务请求 key | `device_secret` 直接按 ASCII 当 HMAC key（不是 hex 解码） | 相同：`hmacSha256Hex(utf8Bytes(device_secret), utf8Bytes(canonical))` | 一致，互相印证 |
| canonical | `JD2\nMETHOD\n/api/...\nquery\nsha256(body)\nts\nnonce\ndevice_id`；ts 秒；nonce 24 位；query 不含 `?` | 相同（`createSignedHeaders` L206-223） | 一致 |
| 请求头 | `X-JD-Key/Device/Ts/Nonce/Sign` + 可选 `authorization` + `accept-language` | 业务请求只发 `X-JD-Device/Ts/Nonce/Sign`，不发 `X-JD-Key` | 实测 `X-JD-Key` 业务请求可省略；但建议按 App 全量发送，避免未来服务端收紧 |
| 时钟偏差 | 记录 `server_time - 本地秒`，`ClockSkew` 时校正重试 | **没有时钟偏移逻辑**，只用本地时间 | handoff 更好；123 必须带 offset 和 `ClockSkew` 重试，否则用户手机时间不准就全挂 |
| 重试 | 建议 `DeviceExpired` 清设备重注册；`JWTVerificationError` 提示登录 | `signedGet` 遇到 `InvalidSignature`/`DeviceExpired` 清设备重注册并重试一次；`getDeviceCredentials` 用单例 Promise 防并发重复注册 | 脚本的**单飞 Promise** 和“失效重注册重试一次”值得借鉴；但 `ClockSkew` 未处理，且并发多个 401 时可能重复注册 |
| 存储 | 建议 DataStore + Keystore 加密 | `localStorage` / `GM_setValue` 明文存 `device_id/device_secret` | 123 用 Keystore/DataStore 更安全 |
| 代码实现 | Kotlin `Mac`/`MessageDigest` 即可 | 浏览器环境手写 SHA-256/HMAC（约 150 行） | 123 不需要手写，用 JCA 即可 |

**结论**：签名实现以 handoff/APK 的 v2 为准；脚本的 v2 实现可作为交叉验证（尤其 `deviceSignBlock1/2` 与 `NATIVE_KEY` 的等价关系）；**不要实现旧版 `jdSignature`**。

### 3.2 登录

| 维度 | APK 逆向 / handoff | JHS-enhance | 评价 |
| --- | --- | --- | --- |
| 流程 | **实时验证修正**：`POST /api/v1/auth/captcha`（带设备 v2 签名）取 `captcha_key` + `image`（base64 GIF）；`POST /api/v1/sessions` 需 **12 个表单字段**：`username/password/captcha_key/captcha/device_uuid/device_name/device_model/platform/system_version/app_version/app_version_number/app_channel`；`application/x-www-form-urlencoded` 实测可被服务端接受并进入验证码校验 | `POST /api/v1/sessions?username=...&password=...&device_uuid=...&platform=ios...`，旧版 `jdsignature`，固定设备 UUID，无验证码 | **脚本的方案不可用且不安全**：账号密码进 URL query（代理/日志/历史可见）、固定设备 UUID、无验证码；实测已 `UpgradeRequired`。123 如做登录，必须按 APK 的 captcha + 12 字段流程（详见第 10 节） |
| token 使用 | `AuthInterceptor` 加 `authorization: Bearer <token>` | `localStorage.jhs_appAuthorization`，拼 `Bearer` | 思路一致；123 用 Keystore 存 token，不要明文 |
| 失效处理 | `JWTVerificationError` 跳登录/提示 | 清 token 并弹登录框（top250/hit-show） | 可借鉴“清 token + 引导重登”；但匿名可用的短评/清单即使 token 失效也应能回退匿名（实测带无效 Bearer 仍可匿名访问短评/清单） |
| 验证码 | 有 | 无 | 脚本的登录基本可以忽略，只参考它的 token 存储/失效 UI 提示 |

### 3.3 编号 → movie id 映射（handoff 1.5⑤ 的空白）

| 方案 | 实现 | 评价 |
| --- | --- | --- |
| APK / handoff | 待实测，建议 `search` 换 id 并缓存 | 方向对，但没给出匿名可行路径 |
| JHS-enhance 在 JavDB 详情页 | `appData.split("/").at(-1)` 或 `parseMovieId(location.href)` 取 URL 最后一段（即 hash id） | 在 JavDB 站内可用；123 的条目没有 JavDB URL，不能直接用 |
| JHS-enhance 在 JavBus 页 | `searchMovie(carNum)` 调旧版 `/api/v2/search` | **已失效**（UpgradeRequired） |
| **推荐给 123** | 抓 `https://javdb.com/search?q=<编号>&f=all`（或可配置镜像）HTML，解析 `.movie-list .item`：`a.box[href^="/v/"]` + `.video-title strong` 精确匹配编号（归一化后比较），得到 hash id；内存 LRU + DataStore 缓存（TTL 7~30 天） | **实测可用、无需登录**；JavDB 网页搜索对 `SNIS-229` 返回 `/v/QNE0M`。若已实现登录，可用 v2 `/api/v2/search` 作后备（但需要 token） |
| 注意 | 编号归一化：大写、去空格、连字符；FC2 可参考脚本 `normalizeJavdbSearchKeyword`（`FC2-PPV-123456` → `123456`）；搜索结果可能有多条近似编号，必须精确匹配 `.video-title strong`，不能拿第一条 | 避免把 `SNIS-289` 当成 `SNIS-229`（实测搜索第一页就混有近似编号） |

### 3.4 短评

| 维度 | APK / handoff | JHS-enhance | 评价 |
| --- | --- | --- | --- |
| 鉴权 | 认为需要登录；匿名用编号测到 404 | **设备 v2，匿名可通**；用 JavDB hash id | **脚本更好**；handoff 的 404 是 id 形态问题，不是鉴权问题 |
| 接口 | `GET /api/v1/movies/{id}/reviews?sort_by=hotly\|recently&page=&limit=48` | 同一接口；`review.js` 默认 `limit=20`，`comment.js` 用 `limit=100`（实际被截到 50） | 接口一致；`sort_by` 支持最热/最新，脚本只用 `hotly`，123 可以两种都做 |
| 分页 | 实体类有 `has_more`，但实际响应没有 | `review.js`：`data.length === reviewCount` 就显示“加载更多”；`comment.js`：循环翻页直到空页；`de.js`：每次 `page=1&limit=已显示+20` 再切片 | `review.js`/`comment.js` 的 page/limit 正确；`de.js` 的“从第 1 页加 limit”在超过 50 条时会丢数据（实测 limit 被截到 50），**不要照搬 de.js 这种分页**。123 用 `page/limit`（limit 20 或 50），`reviews.size < limit` 或空页判断结束 |
| 错误处理 | 401/JWT 提示登录 | `signedGet` 只重试签名/设备失效；`comment.js` 对任何错误最多重试 60 次（指数退避到 15s）；`review.js` 显示“重试” | 脚本对 404 `ResourceNotFound` 也会傻等重试（comment.js 的 60 次上限），**123 应把 404 当致命错误**（说明 id 映射错了，触发重新解析编号→hash），不要重试 |
| 展示 | 建议底部抽屉、最热/最新、分页 | 星级、用户名、时间、点赞数、楼层、内容；评论内 `magnet:/ed2k:/http(s)` 自动转链接（并加 115 离线按钮）；右键选中文本可加入评论过滤关键词 | **链接化 + 本地关键词过滤**值得借鉴；115 离线不适合 123（也不在只读范围），改成“复制链接/浏览器打开”即可 |
| 限速 | 未提 | `comment.js` 请求间 500-800ms 随机延迟 + 指数退避 | 123 应借鉴限速，避免触发风控；短评按需加载，不要一进详情页就拉全量 |

### 3.5 相关清单

| 维度 | APK / handoff | JHS-enhance | 评价 |
| --- | --- | --- | --- |
| 鉴权 | 匿名可通（已实测） | 设备 v2，匿名可通（`signedGet`） | 一致；脚本证明了实现方式 |
| 参数 | `movie_id/page/limit`，limit 建议 20 | `related.js` limit=20；`filmlist.js` limit=24 | 实测 `limit` 上限 50；20/24 都合理 |
| 字段 | 实体类列了 `privacy/type/has_movie` 等 | 实际展示 `name/movies_count/collections_count/views_count/created_at`；`de.js` 还展示 `description` 并链接 `/lists/{id}` | 以实测字段为准：`id/name/description/movies_count/views_count/collections_count/is_default/share_info/created_at`；`description` 常为 null，要做空值处理 |
| 分页 | 未细说 | `related.js` 用 `length === 20` 判断还有更多；`filmlist.js` 用 `length < limit` 判断最后一页并缓存页面 | `length < limit` 更稳；`limit=20` 时刚好 20 条会多请求一次空页，可接受；建议缓存已加载页 |
| 编号 | `movie_id` 要真实 id | 在 JavDB 页用 URL hash；JavBus 用失效的 search | 123 走 3.3 的网页搜索映射 |

### 3.6 剧照

| 维度 | APK / handoff | JHS-enhance | 评价 |
| --- | --- | --- | --- |
| 来源 | `GET /api/v4/movies/{hash}` → `data.movie.preview_images[{large_url,thumb_url}]`；需登录 | `getMovieDetail` 也读 `preview_images[].large_url`，但走旧版 `jdSignature`，**已失效**；`screenshot.js` 另有三源（javfree/projectjav/javstore） | 官方 API 字段最准，但当前需登录；脚本的三源可作为无登录/无数据兜底 |
| URL 处理 | handoff 提醒图片可能是第三方 CDN | `normalizeCoverUrl`：`https://.*?/rhe951l4q` → `https://c0.jdbstatic.com`；实测 `/api/v1/startup` 的 `web_image_prefix` 正是 `https://c0.jdbstatic.com/` | **很实用**：把轮换 CDN 前缀统一到稳定域名；123 可以优先用 startup 返回的 `web_image_prefix`，兜底硬编码 `https://c0.jdbstatic.com` |
| 无登录替代 | 未提 | 未提（脚本依赖旧 API） | 实测 JavDB 网页详情页匿名就有 `.preview-images .tile-item`（`href` 大图、`img` 缩略图），可解析；适合作为无登录 MVP 的剧照来源 |
| 多源兜底 | 未提 | javfree/projectjav/javstore 三源按序尝试；`sessionStorage` 缓存；匹配时校验编号避免拿错片；弹层可切换来源/缩放/新窗口/下载 | 如果 123 要做“剧照”且不想依赖登录，可把三源作为 fallback；但第三方站点结构易变、有限流，建议只作兜底、加缓存与超时 |
| 字段兼容 | 实体类只列 `large_url/thumb_url` | `getMovieDetail` 只取 `large_url`；`de.js` 兼容 `large_url/largeUrl/image_url/url/src/thumb_url...` | 123 解析时对缺字段做兜底（`large_url ?: thumb_url ?: ...`），避免空指针 |

### 3.7 预告

| 维度 | APK / handoff | JHS-enhance | 评价 |
| --- | --- | --- | --- |
| 来源 | v4 详情 `preview_video_url`，直接播放，不走 `/play`、不受 VIP 限制；但需登录 | 不直接用 JavDB 的 `preview_video_url`；走 DMM 多画质（`dmm.js` + `dmm-graphql.js`）、DMMRSC（`dmmrsc.js`）、Javxy（`javxy.js`） | handoff 的方案最直接、官方；脚本的方案画质更多、无需 JavDB 登录，但依赖第三方/需日本 IP |
| DMM 主链 | 无 | `dmm.js`：Affiliate API 用 3 种关键词（`SNIS-229`→`SNIS00229` 这种 00 替换、原编号、无连字符）搜索，校验 `content_id/maker_product`；再抓 `digitalapi/-/html5_player` 页面，解析 `const args = ...;` 里的 `bitrates`，按 `4k/hhbs/hhb/hmb/mhb/...` 映射画质；最多 2 个候选，`Promise.any` 取先成功 | 关键词变体与 `content_id` 校验值得借鉴；`00` 替换是 DMM 对带连字符编号的常见兼容写法；注意 DMM 需要日本 IP（脚本会提示“节点不可用”） |
| GraphQL 回退 | 无 | `legacySearchPPV(limit, offset, sort, floor, queryWord)`，查 `contents { contentId serviceCode floorCode }`；`loadDmmCover` 拼 `pics.dmm.co.jp/digital/video/{cid}/{cid}pl.jpg` | 作为 Affiliate API 失败后的回退，思路好；123 可做成可选源 |
| DMMRSC | 无 | `getTrailer(code)` 返回 `{quality: BASE_URL + item.proxy}`；`javopen-preview-video.js` 用 HLS 播放、画质切换保留 `currentTime`、独立弹层 | 多画质 + HLS + 进度保留的 UX 值得借鉴；但域名/token 是脚本内 XOR 混淆的第三方凭证，**不要直接复制到 123**，且可能随时失效 |
| Javxy | 无 | `/trailers/{code}?client=laosiji-new&skip=&prefer=&source=`；返回 `source/quality/qualities/requiresJP`；`skip` 已失败来源；JP 源失败 30 分钟冷却（sessionStorage） | “失败源冷却/跳过”思路值得借鉴；同样第三方 token，风险自担 |
| 播放器 UX | 复用 Media3 播放器弹层 | 画质按钮、默认画质选择（用户设置 → 倒序优先级 → 第一个）、切换保留进度、加载失败清缓存重试最多 2 次、静音状态记忆、快进 5s 快捷键 | **123 可直接借鉴**：Media3 原生支持 HLS，画质切换保留 `currentTime`，失败重试与静音记忆都是小成本高体验 |
| 结论 | 登录后：`preview_video_url` 作为主源 | 无登录/主源失败：DMM 链作为 fallback | 推荐 123：**主源 = jdb `preview_video_url`（有 token 时）；fallback = DMM Affiliate → DMM GraphQL →（可选）DMMRSC/Javxy**；不要一开始就把第三方源作为唯一依赖 |

### 3.8 元数据 / 评分

| 维度 | APK / handoff | JHS-enhance | 评价 |
| --- | --- | --- | --- |
| 来源 | v4 详情（需登录） | `getMovieDetail` 取 `actors/duration/title/carNum/score/releaseDate/watchedCount/imgList`（旧签名已失效）；`hit-show.js` 列表逐条拉 `score/watched_count`；`de.js` 渲染标题/日期/时长/评分/片商/系列/导演/创作者/标签 | 字段映射有价值；但当前只能走“登录后 v4”或“网页详情匿名解析” |
| 批量评分 | 未提 | `hit-show.js`：逐条请求，每条间隔 500ms，页面隐藏/失焦时暂停，localStorage 缓存；失败不阻塞 | 123 若在列表页补评分，务必限速 + 缓存 + 可见时才加载，避免风控 |
| 网页匿名替代 | 未提 | 未提 | 实测网页详情含评分、评价人数、时长、发行、片商、系列、创作者；123 可以 Jsoup 解析（作为无登录兜底） |

### 3.9 搜索 / 榜单 / 磁力（超出原四项，但脚本里有）

| 功能 | 脚本实现 | 当前可用性 | 对 123 的价值 |
| --- | --- | --- | --- |
| 搜索 `/api/v2/search` | `searchMovie`：旧 `jdsignature`；`de.js` 用 `jdSignature` + 可选 Bearer | 旧签名 `UpgradeRequired`；v2 无 token `JWTVerificationError` | 登录后可用；参数：`q/page/type=movie/limit/movie_type=all/from_recent=false/movie_filter_by=all/movie_sort_by=relevance` |
| Top250 `/api/v1/movies/top` | `top250.js`：`start_rank=1&type=all|year|video_type&type_value=&ignore_watched=false&page=&limit=`；需 `authorization` + 旧签名 | 旧签名已失效；需改成 v2 + token | 登录后可作为 123 的榜单页；脚本的年份/类型/中字筛选与分页 UI 可参考 |
| 热播 `/api/v1/rankings/playback` | `hit-show.js`：`period=daily|weekly|monthly&filter_by=high_score`；需 Bearer + 旧签名 | 同上 | 登录后可用；字段 `data.movies[]` 与列表卡片模型一致 |
| FC2 榜 `/api/v1/rankings?type=3` | `de.js` `fc2({period,page,limit})` | 同上 | 登录后可用 |
| 磁力 `/api/v1/movies/{id}/magnets` | `fc2.js`/`de.js`：字段 `hash/name/size(MB)/files_count/hd/cnsub/created_at/pikpak_url`；`highlight-magnet.js` 做多键排序 + 并集过滤 + 4K 高亮 | 旧签名失效；v2 无 token 返回 JWT | 登录后可用；123 目前没有磁力模块，若要做可借鉴字段与过滤语义 |
| MagnetHub 6 引擎聚合 | `magnet-hub.js`：Sukebei/U9A9/U3C3/BTSearch/SoKitty/ØMagnet；质量标签（中字/4K/LTX）；Whatslink 验车截图；115 离线 | 依赖第三方站点，与 jdb 无关 | 功能很强但超出只读四项；不建议首期做 |

---

## 4. 脚本里值得借鉴的具体技巧（按优先级）

### P0（低成本、直接提升 123 四项只读体验）

1. **hash id 解析与缓存**
   - 参考 `src/api/javdb.js` 的 `parseMovieId`/`appData` 思路，但 123 没有 JavDB URL，改为抓 JavDB 网页搜索（实测可用）。
   - 解析 `.movie-list .item`，用 `a.box[href^="/v/"]` 取 hash，用 `.video-title strong` 精确匹配归一化编号；不要取第一条（近似编号会混入）。
   - 缓存 `code -> hash`，失败/`ResourceNotFound` 时失效重查；可加 TTL 和负缓存（短期记住“未找到”，避免反复请求）。
2. **`normalizeCoverUrl` / `web_image_prefix`**
   - `String(url).replace(/https:\/\/.*?\/rhe951l4q/, "https://c0.jdbstatic.com")`（脚本 L3）。
   - 更稳的做法：启动时请求 `/api/v1/startup` 拿 `web_image_prefix`（实测 `https://c0.jdbstatic.com/`），本地兜底常量。
   - 对 `preview_images`、封面、创作者头像等所有 jdb 图片统一处理。
3. **短评/清单的匿名调用与分页**
   - 用设备 v2 签名，不带 Bearer 也能调 `reviews`/`related`；`limit` 最大 50。
   - 短评用 `page/limit`，`reviews.size < limit` 或下一页空判断结束；404 视为“id 错了”，不要重试。
   - 相关清单 `limit=20`，`length < limit` 判断最后一页；`description` 可能为 null。
   - 参考 `review.js` 的“折叠/展开 + 加载更多”和 `filmlist.js` 的“上一页/下一页 + 页面缓存”。
4. **评论内容链接化 + 本地关键词过滤**
   - `review.js` L132 的正则把 `ed2k://`、`magnet:?`、`http(s)://` 变成可点击链接；123 可改成 Compose `AnnotatedString` + `LinkAnnotation`（或长按复制），不要加 115 离线。
   - `review.js` L138-148 的“选中文本加入过滤关键词”可简化为短评抽屉内的本地关键词过滤（不落盘/只存设置），对长评论/剧透/广告很实用。
5. **`de.js` 的短评/清单 UI 细节**
   - 默认折叠、记住展开状态、字号小/中/大、清单展示 `description` + 影片/收藏/浏览数 + 日期、分页“加载更多/已加载全部/加载失败点击重试”。
   - 注意不要照搬它的“从第 1 页增大 limit”分页（超过 50 条会丢数据）。

### P1（体验增强，建议二期）

6. **预告多源 fallback + 播放器 UX**
   - 主源：jdb `preview_video_url`（登录后）；fallback：DMM Affiliate → DMM GraphQL →（可选）DMMRSC/Javxy。
   - 借鉴 `selectDefaultQuality`（用户设置 → 优先级倒序 → 第一个可用）、切换画质保留 `currentTime`、播放失败清缓存重试（最多 2 次）、静音状态记忆、快进快捷键。
   - Media3 原生支持 HLS；不需要 hls.js。
   - 借鉴 `javxy.js` 的“失败源 30 分钟冷却”避免反复请求坏源；DMM 失败时提示“可能需要日本节点”。
7. **多源剧照兜底 + 查看器**
   - 官方/网页剧照缺失时，按 `javfree → projectjav → javstore` 顺序尝试（`screenshot.js`）；每个源都做编号匹配校验，避免拿错片；结果 `sessionStorage`/内存缓存。
   - 查看器：横向缩略图 + 全屏 `HorizontalPager`、缩放、保存/分享（123 现有组件即可）；脚本的“来源切换/新窗口/下载”在 Web 上体验好，在原生里可简化为“切换来源 + 保存”。
8. **元数据/评分回填**
   - 详情页展示 JavDB 评分/评价人数/时长/发行/片商/系列/创作者（v4 或网页详情）。
   - 列表页如要批量补评分，照 `hit-show.js`：500ms 间隔、仅可见项、失焦暂停、本地缓存、失败静默。
9. **高清封面**
   - `dmmrsc.getCover(code)` 或 `dmm-graphql.loadDmmCover(code)` 可拿 DMM 高清封面；123 已有跨站封面解析，可作为补充源（需评估是否值得引入第三方 API）。

### P2（可选，需登录或超出只读四项）

10. **JavDB 登录后的增强**：v4 官方详情（`preview_images` + `preview_video_url`）、搜索 API、磁力列表、Top250、热播榜、FC2 榜。
11. **磁力列表 + 排序/过滤**：字段与过滤语义参考 `highlight-magnet.js`（日期/大小/文件数多键排序；高清/4K/字幕/cnsub 标签并集过滤；4K 高亮）；面板 UI 参考 `detail-page-button.js` L153-340。
12. **创作者资料（日文 Wikipedia）**：`actress-info.js` 取生日/年龄/身高/体重/三围/罩杯；123 已有 TPDb 创作者资料，可作为缺资料时的补充（需处理姓名别名，如“三上悠亞”→“三上悠亜”）。
13. **标题翻译**：`translate.js` 用 Google 翻译接口；123 目前没有翻译，可作可选功能（第三方接口稳定性/限流需评估）。
14. **MagnetHub / 字幕搜索 / 115**：功能很强但依赖第三方站点、超出只读范围，不建议首期做。

---

## 5. 脚本里的“坑”，123 不要照搬

| 坑 | 位置 | 说明 |
| --- | --- | --- |
| 旧版 `jdSignature` | `src/api/javdb.js` L246-257，以及 `searchMovie/getMovieDetail/getMagnets/playback/login/top250` | 实测全部 `UpgradeRequired`；`docs/de.js` 的 `javdbApiRequest` 也全是旧签名，所以它整套 JavDB API Tab 现在也不可用 |
| 登录把密码放 query | `src/api/javdb.js` L349-357 | 明文账号密码进 URL；且固定 iPhone UUID、无验证码；已失效。必须用 APK 的 captcha + POST form-data 流程 |
| 硬编码第三方 token | `dmmrsc.js`、`javxy.js`、`dmm.js` 的 affiliate id | 开源脚本里的 token 会过期/被滥用；123 若用这些源，至少做成可配置/可关闭，不要把 token 当长期依赖 |
| `innerHTML` 拼接 API 字段 | `javdb.js` L369-375 `markDataListHtml`、`review.js`、`related.js`、`de.js` 多处 | 仓库自己的 `docs/optimization-review-4.md` 也指出了 XSS；123 用 Compose 默认安全，但若用 WebView 展示评论/清单必须转义 |
| 对 404 重试 60 次 | `comment.js` L509-559 | `ResourceNotFound` 是 id 错误，重试无意义；123 要区分 404（重新解析 id）与网络错误（退避重试） |
| `limit=100` | `comment.js` L30 | 服务端上限 50，实际请求数翻倍；123 直接用 50 |
| 缺时钟校正 | `javdb.js` `createSignedHeaders` | 只用本地时间；`ClockSkew` 未处理；123 按 handoff 记录 offset 并校正 |
| 业务请求漏发 `X-JD-Key` | `javdb.js` L217-222 | 实测目前不校验，但属于偏离 App 行为；123 建议照 App 全量发 |
| `getMovieDetail` 对 `preview_images` 无空值保护 | `javdb.js` L296-300 | 字段缺失会抛错；123 解析时做安全调用 |
| `de.js` 分页 | `de.js` L4725-4733 | 用 `page=1&limit=已显示+20`，超过 50 条会丢；123 用 `page/limit` |
| 没有区分“空结果”和“id 错误” | `related` 对无效 id 返回空列表；`reviews` 对无效 id 404 | 123 应在 `reviews` 404 时触发 id 重解析；`related` 空列表可能只是该片没有清单，不要误判 |

---

## 6. 建议给 123 的落地路线（对 handoff 的修订版）

### 6.1 无登录 MVP（P0，建议先做）

目标：不要求用户登录 JavDB，就能拿到短评、相关清单、剧照、评分元数据；预告先用 DMM fallback（可选）。

```
编号（123 的 code）
  │
  ├─ JdbIdResolver：JavDB 网页搜索 → hash id（内存 LRU + DataStore 缓存）
  │
  ├─ JdbApiClient（设备 v2 签名，自动注册设备 + 时钟偏移）
  │    ├─ GET /api/v1/movies/{hash}/reviews?sort_by=hotly|recently&page=&limit=20
  │    └─ GET /api/v1/lists/related?movie_id={hash}&page=&limit=20
  │
  ├─ JdbWebFallback（Jsoup，匿名）
  │    ├─ 搜索页：code → /v/{hash}
  │    └─ 详情页：剧照 .preview-images .tile-item、评分/评价人数/时长/演员/发行
  │
  └─ JdbTrailerResolver（可选，匿名）
       └─ DMM Affiliate API → DMM GraphQL →（可选）DMMRSC/Javxy → Media3 播放
```

- 设备注册：首次调用前自动 `POST /api/v2/devices`，存 `device_id/device_secret/clockOffset`；`InvalidSignature`/`DeviceExpired` 清设备重注册并重试一次；`ClockSkew` 校正。
- 短评：底部抽屉 `AppModalBottomSheet`；最热/最新切换；每页 20；`load more`；空态/错误态/重试；404 触发 id 重解析；评论内链接可复制/打开；可选本地关键词过滤。
- 相关清单：入口/区块；`name`、`description`（可空）、`movies_count`、`collections_count`、`views_count`、`created_at`；分页/加载更多；点击可外部打开 `https://javdb.com/lists/{id}`（或仅展示，取决于 123 交互）。
- 剧照：优先登录后的 v4 `preview_images`；无 token 时解析网页详情 `.tile-item`；统一 URL 到 `web_image_prefix`/`c0.jdbstatic.com`；全屏查看器（左右滑、保存/分享）。
- 预告：若实现登录则 `preview_video_url` 直链；否则 DMM 链；Media3 播放，画质切换保留进度，失败重试，静音记忆。

### 6.2 登录增强（P1，可选）

- 登录流程按第 10 节实时验证结果：`POST /api/v1/auth/captcha`（设备 v2 签名，返回 `captcha_type/captcha_key/image` base64 GIF）→ 显示图片 → `POST /api/v1/sessions`（`application/x-www-form-urlencoded`，12 个字段：`username/password/captcha_key/captcha/device_uuid/device_name/device_model/platform/system_version/app_version/app_version_number/app_channel`）→ 取 `data.token`（字段名按脚本与 asm，真实响应待账号实测）→ 存 token（Keystore 加密）。
- 登录后解锁：
  - `GET /api/v4/movies/{hash}?from_rankings=false`：官方 `preview_images`、`preview_video_url`、评分/创作者/时长等；
  - `GET /api/v2/search`：API 级搜索（网页搜索失败时后备）；
  - `GET /api/v1/movies/{hash}/magnets`：磁力（如果 123 要做）；
  - `GET /api/v1/movies/top`、`/api/v1/rankings/playback`、`/api/v1/rankings?type=3`：榜单（如果 123 要做）。
- 注意：即使有 token，短评/清单也保留匿名回退（实测带无效 Bearer 仍可匿名访问），token 失效不应影响只读四项。

### 6.3 建议模块（在 handoff 2.2 基础上增补）

```
data/jdb/
  JdbSigner.kt          # v2 canonical + HMAC-SHA256 + sha256Hex + nonce + ts(秒) + clockOffset
  JdbDeviceStore.kt     # DataStore/Keystore：device_id/device_secret/token/clockOffset
  JdbApiClient.kt       # OkHttp：注册、签名、信封解析、动作处理、限速
  JdbModels.kt          # @Serializable：Envelope、Review、ReviewPage、ListSummary、ListPage、MovieDetail...
  JdbIdResolver.kt      # 编号 → hash id：JavDB 网页搜索 + 缓存 + 精确匹配
  JdbWebFallback.kt     # Jsoup：网页搜索/详情（剧照、评分、元数据）
  JdbRepository.kt      # reviews/related/detail/magnets/search 封装 + 缓存
  JdbTrailerResolver.kt # jdb preview_video_url / DMM Affiliate / GraphQL / DMMRSC / Javxy 回退链
ui/screens/detail/jdb/
  JdbReviewsSheet.kt    # 短评抽屉（最热/最新、分页、链接化、关键词过滤）
  JdbRelatedListsSheet.kt
  JdbStillsViewer.kt    # 剧照查看器
  JdbTrailerPlayer.kt   # 或复用现有 Media3 播放器弹层
```

### 6.4 错误码处理矩阵

| 动作/HTTP | 含义 | 123 处理 |
| --- | --- | --- |
| `InvalidSignature` | 签名错/设备 secret 不匹配 | 清设备重注册一次后重试；仍失败则降级隐藏 jdb 入口 |
| `DeviceExpired` | 设备失效 | 清设备重注册一次后重试 |
| `ClockSkew` | 本地时间偏差 | 用响应/注册返回的 `server_time` 更新 offset 后重试一次 |
| `JWTVerificationError` | 登录失效/需要登录 | 有 token：清 token 并提示重登；匿名接口：不弹错，正常展示；需要登录的入口：隐藏或引导登录 |
| `ResourceNotFound`（404） | id 不存在/形态不对 | 触发 `JdbIdResolver` 重新解析 code→hash；不要重试原请求 |
| `ParameterInvalid` | 缺参数 | 检查必填参数（如 movie_id） |
| 403 / 429 | 风控/限流 | 指数退避 + 冷却（可参考 Javxy 的 30 分钟冷却），提示稍后再试 |
| 网络错误/超时 | — | 短重试（1-2 次）+ 可手动重试 |

### 6.5 安全与合规

- `device_secret`/token 用 Keystore 加密或 DataStore 私有存储，禁止打印到日志；请求只走 HTTPS。
- 短评/清单是 UGC：只展示公开列表，不落盘或只做短 TTL 内存缓存；不做用户画像。
- 短评/清单接口按需加载 + 限速（参考 `comment.js` 500-800ms 随机间隔；正常翻页 1 页/次即可）。
- 新增弹层/抽屉全部走 `AppModalOverlays.kt`（`AppModalBottomSheet`/`AppDialog`），保持单 Activity 与 `AppLockGate`；独立播放器组件读 `LocalAppLockState.current`。
- 对外文档/提交信息遵守 123 仓库的中性表述规范。

---

## 7. 对 handoff 的具体修订建议

| handoff 位置 | 原结论 | 实测/建议修订 |
| --- | --- | --- |
| 1.4 表格：`/api/v1/movies/{id}/reviews` | 匿名 `ResourceNotFound`（SNIS-229 / 123456 都是 404，未到鉴权层） | 404 是因为传了编号/数字 id；传 JavDB hash id（如 `QNE0M`）时**匿名 `success:1`**，不需要登录 |
| 1.4 结论“四项在服务端都需要登录 token” | 四项都需登录 | **短评、相关清单不需要登录**；仅 `v4/movies/{hash}`（剧照+预告）、`v2/search`、`magnets` 需要 token |
| 1.5③ 短评响应 `{reviews, has_more}` | 有 `has_more` | 实测 `data` 只有 `reviews`；用 `reviews.size < limit` 或空页判断；`limit` 上限 50 |
| 1.5④ 相关清单字段 | 列了 `privacy/type/has_movie` 等 | 实测字段为 `id/name/description/movies_count/views_count/collections_count/is_default/share_info/created_at`；`description` 常为 null；`limit` 上限 50 |
| 1.5⑤ 编号 ↔ movie id | 待实测 | 可用 JavDB 网页搜索匿名解析 `/v/{hash}`（实测 `SNIS-229 → QNE0M`）；或登录后 `/api/v2/search`；必须缓存 |
| 1.5① 剧照 | 只能 v4（需登录） | v4 仍需登录；但 JavDB 网页详情页匿名有 `.preview-images .tile-item` 剧照，可作为无登录 fallback；也可用脚本的三源兜底 |
| 1.5② 预告 | 只能 v4 `preview_video_url`（需登录） | v4 仍是官方主源；无登录时可用 DMM Affiliate/GraphQL（及可选 DMMRSC/Javxy）fallback；网页预告需登录 |
| 2.2 模块 | 未提 id 解析/网页兜底 | 增补 `JdbIdResolver`、`JdbWebFallback`、`JdbTrailerResolver`；`JdbApiClient` 保留 v2 + 时钟校正 |

---

## 8. 证据与复现

- 测试脚本：`C:/code/REA/jdb/work/probe_jdb.py`（只读 GET/POST 探测；含 handoff 的测试设备凭证，**不要提交到任何仓库**）。
- 关键请求样例（设备 v2 签名后）：
  - `GET https://jdforrepam.com/api/v1/movies/QNE0M/reviews?sort_by=hotly&page=1&limit=5`
  - `GET https://jdforrepam.com/api/v1/lists/related?movie_id=QNE0M&page=1&limit=20`
  - `GET https://jdforrepam.com/api/v4/movies/QNE0M?from_rankings=false`（无 token → `JWTVerificationError`）
- 网页样例：
  - `https://javdb.com/search?q=SNIS-229&f=all` → `.movie-list .item a.box[href="/v/QNE0M"]`，`.video-title strong` = `SNIS-229`
  - `https://javdb.com/v/QNE0M` → `.preview-images .tile-item` 剧照；评分 `4.16分, 由29人評價`；時長 `150 分鍾`；预告入口 `data-auth-open="signin"`
- 实测限制：仅验证了当前网络/当前时间下的行为；服务端可能随时调整字段、限流或签名校验。123 接入时请保持“接口层隔离 + 失败静默降级”，不要让 jdb 不可用影响 123 主流程。

---

## 9. 最终建议（给决策用）

- **先做无登录 MVP**：`JdbIdResolver`（网页搜索）+ 设备 v2 的短评/相关清单 + 网页详情剧照/元数据；这已经覆盖了 handoff 四项中的三项半（预告用 DMM fallback 可选）。
- **登录作为增强项**：只有为了“官方 `preview_video_url`、官方 v4 剧照、搜索 API、磁力、榜单”才需要做登录；登录流程按 APK，不要照脚本。
- **最值得抄的 5 个点**：`normalizeCoverUrl`/`web_image_prefix`；短评分页与限速重试；评论链接化 + 关键词过滤；DMM 多画质预告链与播放器 UX；多源剧照兜底。
- **最不该抄的 5 个点**：旧版 MD5 签名；query 登录；硬编码第三方 token；未转义 `innerHTML`；对 404 重试 60 次。

---

## 10. 追加：默认在 123 做 JavDB 登录后的方案修订（2026-12-24 实时验证）

> 前提变更：123 默认实现 JavDB 登录（账号 + 图形验证码），因此四项只读数据以**官方 API 为主路径**，网页/第三方源只作为失败兜底。下面登录相关结论均做了实时请求验证（未使用真实账号，验证到鉴权/验证码边界）。

### 10.1 登录接口实时验证结果（修正 handoff 1.4）

| 项 | 实测结果 |
| --- | --- |
| 验证码接口 | **`POST /api/v1/auth/captcha`**（不是 handoff 写的 GET），带设备 v2 签名、无 body（body hash = `sha256("")`）→ HTTP 200 `success:1`，`data = { captcha_type: "image", captcha_key, image }`；`image` 是 **base64 GIF**（以 `R0lGOD...` 开头），可直接 `data:image/gif;base64,` 展示。用 GET 请求同一路径返回 404 `{"status":404,"error":"Not Found"}` |
| 登录接口 | `POST /api/v1/sessions`，带设备 v2 签名；`application/x-www-form-urlencoded` 实测被服务端接受并进入字段校验（说明签名与编码正确） |
| 必填字段（逐个试出） | 共 **12 个**：`username`、`password`、`captcha_key`、`captcha`、`device_uuid`、`device_name`、`device_model`、`platform`、`system_version`、`app_version`、`app_version_number`、`app_channel`。缺字段时依次返回 `ParameterInvalid: 參數不能爲空: device_uuid / device_name / device_model / platform / system_version / app_version / app_version_number / app_channel` |
| 错误验证码 | 12 个字段齐全但验证码错误时返回 `success:0, action:"InvalidCaptcha", message:"驗證碼錯誤，請重新輸入"` |
| 建议取值 | `platform="android"`、`app_version="official"`、`app_version_number="1.9.44"`、`app_channel="official"`；`device_uuid` 用持久化的随机 UUID；`device_name/device_model` 用 `Build.MODEL`；`system_version` 用 `Build.VERSION.RELEASE` |
| token 字段（已真实账号验证） | 登录成功 `data` 为 `{ user, banner_type, following_tags, token }`，token 在 **`data.token`**；token 是 HS256 JWT，payload 只有 `{"id":..., "username":...}`（**无 `exp`/`iat`**，长度 116 字符）；`user` 含 `id/username/email/is_vip/...`。过期只能靠服务端返回 `JWTVerificationError` 判断，不要本地按 JWT exp 判断 |
| 登录前设备 | 验证码与登录请求都要设备 v2 签名，所以必须先完成 `/api/v2/devices` 注册；设备注册本身不需要登录 |
| multipart 注意 | 手写 multipart boundary 的登录请求实测返回 `InvalidSignature`；`x-www-form-urlencoded` 已验证可用，123 直接用 urlencoded 最省事（若坚持 multipart，body 字节必须与实际发送完全一致） |
| 登录失败/重试 | `InvalidCaptcha` 时应刷新验证码（重新 `POST /api/v1/auth/captcha` 拿新 `captcha_key`/图片）并清空输入；`ParameterInvalid` 属于客户端字段缺失；`JWTVerificationError` 属于 token 失效；登录接口应加频率限制，避免连续撞验证码 |

### 10.2 登录成为默认后，架构上的修订

> 说明：以下接口已用用户提供的真实账号在 2026-12-24 完成实测（详见第 13 节）；其中图片 URL 归一化与 UA、HLS 播放、字段计数等有重要新结论，请结合第 13 节实施。

1. **ID 解析以 API 优先**：
   - 登录后用 `GET /api/v2/search?q=<code>&page=1&type=movie&limit=5&movie_type=all&from_recent=false&movie_filter_by=all&movie_sort_by=relevance`（v2 签名 + Bearer）→ `data.movies[]`；按 `number` 归一化后精确匹配，取 `id`（即 hash id）。
   - 网页搜索 `/search?q=...` 只作为 API 失败/未登录的兜底，不再作为主路径；映射结果仍要缓存（内存 + DataStore，TTL 7~30 天）。
2. **详情以 v4 官方数据为主**：
   - `GET /api/v4/movies/{hash}?from_rankings=false`（Bearer）→ `data.movie`，asm 已确认字段：`number/origin_title/duration/score/watched_count/reviews_count/magnets_count/has_preview_images/has_preview_video/release_date/actors/preview_images[{large_url,thumb_url}]/preview_video_url` 等。
   - 剧照直接取 `preview_images`，预告直接取 `preview_video_url`；`reviews_count`/`magnets_count` 可用于详情页入口角标。
   - 网页详情/多源剧照/DMM 预告降级为 fallback（接口变更、单条数据缺失、或未登录时）。
3. **短评/相关清单保留匿名兜底**：
   - 即使有 token，遇到 `JWTVerificationError` 时可以丢弃 Bearer 重试匿名（实测带无效 Bearer 仍可匿名访问这两个接口）；不要因为 token 过期把短评/清单整块打挂。
   - 仍按实测：`reviews` 无 `has_more`、`limit<=50`；`related` 的 `description` 可空、`limit<=50`。
4. **登录后新增能力（按需）**：
   - 磁力：`GET /api/v1/movies/{hash}/magnets`（字段 `hash/name/size(MB)/files_count/hd/cnsub/created_at/pikpak_url`）；123 目前没有磁力模块，若要做，建议独立成“磁力”入口，并借鉴 `highlight-magnet.js` 的日期/大小/文件数多键排序 + 高清/4K/字幕/cnsub 标签并集过滤 + 4K 高亮。
   - 榜单：`/api/v1/movies/top`、`/api/v1/rankings/playback`、`/api/v1/rankings?type=3`（FC2）；可作为后续频道，不作为首期。
5. **登录 UI/状态机**：
   - 入口放“我的/设置”的 JavDB 区块：未登录显示登录按钮；已登录显示用户名/头像、退出登录、清除设备。
   - 登录弹层（用 `AppDialog`/`AppModalBottomSheet`）：用户名、密码（密码框、可切换可见）、验证码图片（点击刷新）、验证码输入、提交 loading、错误提示（验证码错误/账号密码错误/网络错误/版本过低）。
   - 登录成功后可关闭弹层并刷新详情页相关区块；token 失效时对受保护入口（剧照/预告/搜索/磁力/榜单）引导重登，对短评/清单继续匿名可用。
   - 不在客户端保存密码；token 用 Keystore 加密/DataStore 私有存储；日志脱敏；退出登录清 token 但保留设备凭证（或一并清除，按安全偏好）。
6. **新增建议模块**：
   - `data/jdb/JdbAuthRepository.kt`（captcha/login/logout/token 状态流）
   - `data/jdb/JdbTokenStore.kt`（加密存储 token + 设备信息）
   - `ui/screens/profile/JdbLoginDialog.kt` 或 `ui/screens/detail/jdb/JdbLoginSheet.kt`
   - `JdbIdResolver` 改为 API 优先、网页兜底；`JdbWebFallback` 保留但降级。
   - 可选非 jdb 模块见第 11 节。

### 10.3 对 handoff 的补充修订表（登录默认场景）

| handoff 位置 | 需要修订 |
| --- | --- |
| 1.4 登录接口 `GET /api/v1/auth/captcha` | 改为 **`POST /api/v1/auth/captcha`**（设备 v2 签名）；响应含 `captcha_type/captcha_key/image`（base64 GIF） |
| 1.4 `POST /api/v1/sessions` form-data `username/password/captcha_key/captcha` | 还需 8 个设备字段：`device_uuid/device_name/device_model/platform/system_version/app_version/app_version_number/app_channel`；`x-www-form-urlencoded` 已验证；错误验证码返回 `InvalidCaptcha` |
| 1.4 “四项都需要登录” | 登录后四项走官方 API；仍保留短评/清单匿名兜底；网页/DMM 只作 fallback |
| 1.5③ `has_more` | 实测响应无 `has_more`，用 `reviews.size < limit` 或空页判断；`limit<=50` |
| 1.5④ 相关清单字段 | 以实测字段为准：`id/name/description/movies_count/views_count/collections_count/is_default/share_info/created_at` |
| 1.5⑤ 编号→id | 登录后优先 `/api/v2/search`（v2 + Bearer），精确匹配 `number`；缓存；网页搜索兜底 |
| 1.5①/② 剧照/预告 | 登录后直接用 v4 `preview_images` + `preview_video_url`；DMM/网页只作 fallback |
| 2.2 模块 | 增加 `JdbAuthRepository`/`JdbTokenStore`/登录 UI；`JdbIdResolver` API 优先；保留 `JdbWebFallback`/`JdbTrailerResolver` 为降级链 |
| 2.3 UI | 增加“我的/设置”JavDB 登录入口、验证码弹层、账号状态、退出登录、token 失效重登提示 |
| 2.5 风险 | 增加：登录频率限制/验证码刷新、账号安全（不存密码、token 加密）、设备绑定/换设备、服务端改登录字段、真实账号的响应体与过期策略待实测 |
| 1.6 待实测清单 | 增加：真实账号登录成功响应体（`data.token`/user/过期）、v4 详情完整 JSON、`/api/v2/search` 响应、`magnets`/`top`/`playback` 响应、`JWTVerificationError` 时匿名回退是否稳定 |

### 10.4 登录默认后的实施顺序建议

1. 先做设备 v2 签名 + 设备注册 + `JdbAuthRepository`（验证码 POST + 登录 12 字段 + token 存储/失效处理）。
2. 再做 `JdbIdResolver`（API search 优先）+ `JdbRepository` 的 v4 详情 / reviews / related。
3. 详情页 UI：剧照、预告、短评、清单（登录后主路径；失败/未登录降级到网页或 DMM）。
4. 最后按需做磁力/榜单/DMM fallback 等扩展。

---

## 11. 非 JavDB 功能：哪些值得放进 123（含实时验证）

> 这一节覆盖脚本里除 JavDB API 之外的能力。凡是可匿名验证的都做了实时请求；“建议”按 123 现状（已有 TPDb 创作者资料、800px 封面解析、Media3 播放器、无磁力/无翻译/无字幕模块）评估。

| 功能 | 脚本位置 | 实时验证结果（2026-12-24） | 对 123 的价值 | 建议 |
| --- | --- | --- | --- | --- |
| **DMM 多画质预告**（Affiliate/GraphQL + digitalapi 播放页） | `src/api/dmm.js`、`src/api/dmm-graphql.js` | **可用，且可简化**：直接用“编号前缀小写 + 5 位补零”拼 `cid`（如 `SNIS-229→snis00229`、`MIDV-001→midv00001`、`IPX-001→ipx00001`、`MIDE-001→mide00001`、`SSIS-001→ssis00001`、`JUL-001→jul00001`、`PRED-001→pred00001`）请求 `https://www.dmm.co.jp/service/digitalapi/-/html5_player/=/cid={cid}/mtype=AhRVShI_/service=digital/floor=AV/mode=/`，页面含 `const args = ...;`，解析 `bitrates` 即得多画质 mp4；当前网络**未出现日本 IP 拦截**（仍保留“节点不可用”提示）。失败的例子：`ABP-001/START-001/CAWD-001` 该 cid 下无 `args`（可能无预告或编号/服务不同） | **高**：123 目前只有悬停预览动图/无多画质预告；可作为 JavDB 预告的 fallback 或独立“预告”源 | **推荐**。实现顺序：直接候选 cid → Affiliate API（`hits=100` 扫描精确项）→ GraphQL（修正字段后）→（可选）DMMRSC；画质解析不要只靠文件名后缀（见下） |
| DMM Affiliate API | `src/api/dmm.js` L44-98 | API 可访问；`keyword=SNIS00229` 返回 3 条（含 `snis00229`）；但默认 `hits=20` 时 `MIDV-001/IPX-001/SSIS-001` 的精确项不在前 20，且返回的 `content_id` 可能是不补零的 `midv001`（digitalapi 不认，返回空页面）；`hits=100` 才找到精确项 | 中：搜索接口排序不保证精确匹配 | 若用 Affiliate，必须 `hits=100` + 自行校验 `content_id` 与编号；不要拿第一条；更推荐直接候选 cid |
| DMM GraphQL | `src/api/dmm-graphql.js` L73-117 | **脚本原查询已过期**：`contentId/serviceCode/floorCode` 在当前 schema 报 422（`Cannot query field ... on type PPVContentSearchContent`）；改成 `{ id floor contentType }` 后正常返回。关键词按脚本的 5 位补零（`snis00229/midv00001/ssis00001`）有效；但 `IPX-001/ABP-001/MIDE-001` 查询为空（旧片/下架/索引问题），说明 GraphQL 也有覆盖缺口 | 中：作为 Affiliate/直接 cid 失败后的补充 | 若用，改查询字段；保留直接候选 cid 作为第一优先 |
| DMM 画质后缀解析 | `dmm.js` L126、`dmm-graphql.js` L154-158 | 实测 `bitrates` 文件名后缀不只脚本列的那些：`midv00001` 出现 `4ks / hhbs / hmbs / mhb / mmb / dm / sm`；`snis00229` 出现 `dmb_w / dm_w / sm_w`；`h_687mabp00001` 出现 `mhb_w / dmb_w / dm_w / sm_w`。脚本正则（`hhb/hmb/...`）会漏掉 `hmbs`、`dm`、`sm`、`dm_w`、`sm_w` 等 | 中：影响画质按钮完整性 | 123 解析时同时看 `bitrate.size`（如 “4K (2160p60)”“FullHD (1080p60)”）或宽松匹配后缀，别硬编码旧正则 |
| **DMMRSC 聚合 API** | `src/api/dmmrsc.js`、`src/plugins/javopen-preview-video.js` | 封面 `GET /api/cover/{code}` 的 `cover` 对象含 **`hd`**（`https://awsimgsrc.dmm.co.jp/pics_dig/...pl.jpg`）、`sd`/`large`（800px）、`small`、`proxy.{hd,sd,small}`（带签名、约 3~5 分钟过期）。**脚本 `getCover` 错拿了 `cover.large`（800px）**，高清封面应该用 `cover.hd` 或直接拼 `awsimgsrc` 直链（直链无过期）。预告 `GET /api/trailer/{code}`：`MIDV-001` 返回 `hhb/hmb/mhb` 3 档，`SSIS-001/JUL-001` 返回 `mhb`，`SNIS-229/IPX-001/START-001` 404；proxy 视频 `exp` 同样约 3~5 分钟 | 高（封面 `hd` 可达 2184px）；预告可作 fallback | **封面可用**：优先 `cover.hd`（直链）+ `?f=webp`（可选省流量），404/800px 时再回退；预告 proxy 现取现播、不缓存；token 需可配置/可关闭 |
| **Javxy 聚合 API** | `src/api/javxy.js` | 实测 `https://javxy.cc.cd/trailers|/covers/{code}?client=laosiji-new` 带脚本 token 返回 **401 `{"code":"account_required","error":"Unauthorized"}`**；`worker.javxy.cc.cd` SSL 握手失败。脚本里的 token 已失效 | 低（当前不可用） | **不建议依赖**；如未来恢复，保留“失败源冷却/跳过”思路即可 |
| **DMM 高清封面** | `dmmrsc.getCover`、`dmm-graphql.loadDmmCover` + 直链 | **确实有高分辨率版本**：用户提示的 `https://awsimgsrc.dmm.co.jp/pics_dig/digital/video/{cid}/{cid}pl.jpg` 实测：`SONE-846` 为 **2184x1468**（JPEG 847KB；加 `?f=webp` 得 WebP 同尺寸 506KB），`SONE-001` 为 2184x1638，`SSIS-001` 为 2184x1468；而 `MIDV-001/IPZZ-001/SNIS-229` 同路径仍为 800x538（说明取决于原片素材上限）。DMMRSC 的 `cover.hd` 就指向这个 `awsimgsrc` 地址，但脚本的 `getCover` 返回的是 `cover.large`（800px），把高清版漏掉了。Affiliate 的封面字段名是 `imageURL`（不是 `image_url`），其 `large` 也是 800px `pics.dmm` | **中~高**：对详情页大图查看、全屏封面、保存/下载封面有明显画质提升（123 的 `CoverUrlPolicy.MAX_COVER_WIDTH_PX=800` 只限制卡片展示，不应限制原图保存）；但**部分作品最高只有 800px**，不能假设全部 2184px | **推荐（P1）**：优先请求 `hd`（`awsimgsrc` 直链或 `cover.hd`），下载后用位图尺寸判断是否比现有封面更清晰再替换/提供“保存高清封面”；保留 800px 回退；排除 FC2/cnsub厂牌格式可参考 `isEligibleDmmCoverCode`（L1073-1081），但不建议照抄其中过宽的厂牌黑名单 |
| **DMM 官方样图（剧照）** | DMM Affiliate `sampleImageURL.sample_l`（`dmm.js` 未使用，但 API 返回） | 实测 `sample_l` 为 `pics.dmm.co.jp/...jp-N.jpg` 尺寸 800x537（与 JavDB 归一化后的 `preview_images` 800x537 同分辨率），`sample_s` 为 120x90；Affiliate 封面字段为 `imageURL`（`list/small/large`） | 中：分辨率与 JavDB 官方剧照相当，官方 API 稳定、无需登录，但带 DMM 水印 | **可选 fallback**（JavDB 无剧照或接口失败时），不必与 JavDB 剧照混合（水印来源不同）；若 JavDB 剧照正常，优先用 JavDB |
| 创作者资料（日文 Wikipedia） | `src/plugins/actress-info.js` | 实测 `https://ja.wikipedia.org/wiki/三上悠亜` 200，可解析生日（1993年8月16日）、现年龄、身高、三围、罩杯等；脚本有别名映射（三上悠亞→三上悠亜）和 localStorage 缓存 | 中：123 已有 TPDb 创作者资料，可作为 TPDb 缺失时的补充（尤其日文原名/旧名） | 可选 P2；注意维基结构变化、请求频率、缓存与别名 |
| 标题翻译 | `src/plugins/translate.js`、`list-page-button.js` | 实测脚本用的 `https://translate-pa.googleapis.com/v1/translate?...`（硬编码 key）返回 200，`SNIS-229` 标题可翻译为中文；但这是非官方接口 + 硬编码 key，随时可能限流/失效 | 中：123 目前无翻译；对日文标题/简介可读性有帮助 | 可选 P2：做开关、缓存、失败静默；更稳妥是换官方翻译 API 或可配置 key |
| 磁力列表排序/过滤 | `src/plugins/highlight-magnet.js`、`detail-page-button.js` | 已实测 `/magnets` 可用：`data.magnets[]` 字段为 `hash/name/size(MB)/files_count/hd/cnsub/created_at(YYYY-MM-DD)/pikpak_url`；脚本的排序过滤基于 DOM data 属性（`data-size` 也是 MB），移植到 API 模型时要注意单位（MB）和 `hd`/`cnsub` 布尔字段 | 中：登录后可用；123 目前无磁力模块，若做磁力这是现成交互语义 | 可选 P1/P2（先决定是否做磁力）；移植纯排序/过滤逻辑到 Kotlin 并单测；复制链接/外部打开即可，不接 115 |
| MagnetHub 6 引擎聚合 | `src/plugins/magnet-hub.js` | 未逐引擎实时验证；依赖 Sukebei/U9A9/U3C3/BTSearch/SoKitty/ØMagnet 等第三方站点，反爬/结构易变；还带 Whatslink 验车截图、115 离线 | 低~中：功能强但超出只读范围，工程量大、维护成本高 | 不建议首期；除非 123 明确要做“磁力搜索” |
| 字幕搜索 / 115 网盘 | `subtitles.js`、`req115.js`、`wangpan-115*.js` | 未验证；依赖迅雷/SubTitleCat/115 Cookie，115 还有风控与账号风险 | 低：与 123 播放器/只读目标无关 | 不建议 |
| 123-FC2 / FC2 支持 | `fc2-by123av.js`、`fc2.js`、`docs/de.js` 的 123 解析 | 123 的 `LtxJavParsers.kt` 已有 FC2 过滤；123 页面解析可参考 `de.js` 的 `.card`/`.watch__*`/player JSON 解析（未做本轮实时验证） | 低~中：取决于 123 是否缺 123 FC2 入口 | 可选；如要做，先对比 123 现有解析器，不要重复造轮子 |
| 列表页增强（状态标签/黑名单/自动翻页/历史/想看已看/收藏创作者/新作品检测/翻译） | `list-page*.js`、`blacklist.js`、`auto-page.js`、`history.js`、`want-watched.js`、`favorite-actresses.js`、`new-video.js`、`task.js` 等 | 未逐一验证；大部分是 JavDB/JavBus 网页 DOM 增强，与 123 原生 App 已有功能（历史/收藏/关注/分类）重叠 | 低（原生已有对应功能） | 不迁移；只借鉴“黑名单关键词/创作者过滤”“批量操作限速”等思路（如 123 尚无） |
| Web 专用小功能（复制编号/第三方跳转/封面快捷按钮/页面布局/缩放/二维码打赏/WebDAV 备份） | `cover-button.js`、`other-site.js`、`setting.js` 等 | 不适用原生 App | 无 | 不迁移 |

### 11.1 非 JavDB 功能的最终建议（按优先级）

- **P0（建议随 JavDB 登录一起做）**：
  - `DmmTrailerResolver`：直接候选 cid 请求 digitalapi → 解析 `bitrates`（按 `size` 文案 + 宽松后缀映射画质）→ 失败再走 Affiliate `hits=100` / 修正后的 GraphQL；Media3 播放 + 画质切换保留进度 + 失败重试；作为 JavDB `preview_video_url` 的 fallback（或独立预告源）。
- **P1（体验增强，成本低）**：
  - `DmmCoverResolver`：拿 DMMRSC `cover.hd`（或直接拼 `awsimgsrc...pl.jpg`），优先原图直链、`?f=webp` 可选；用于**详情大图/保存高清封面**（最高 2184px，但部分仅 800px，按实际位图尺寸判断），卡片展示仍走 123 现有 800px 策略；排除 FC2/日期编号等不适用类型。
  - `DmmSampleResolver`：Affiliate `sampleImageURL.sample_l`（800x537，带 DMM 水印）仅在 JavDB 剧照缺失时作为兜底。
  - `TitleTranslator`：可选开关 + 缓存；注意非官方接口风险。
- **P2（可选，视 123 产品方向）**：
  - 磁力列表 + 排序/过滤（JavDB 登录后 `/magnets` 可用）；先做纯逻辑单测。
  - 创作者 Wikipedia 资料补全（TPDb 缺失时）。
  - DMMRSC 作为第二 fallback（注意 proxy URL 约 3~5 分钟过期，现取现播）。
  - Top250/热播/FC2 榜单（登录后）。
- **不建议**：Javxy（token 已 401）、MagnetHub（6 引擎重且第三方）、字幕/115（超出范围）、Web 专用插件迁移。

---

## 12. 本轮实时验证命令/证据补充

- 验证码：`POST https://jdforrepam.com/api/v1/auth/captcha`（设备 v2 签名，无 body）→ `success:1`，`data.captcha_type="image"`，`data.image` 为 base64 GIF。
- 登录字段：`POST https://jdforrepam.com/api/v1/sessions`（设备 v2 签名，`application/x-www-form-urlencoded`）逐次补字段，最终 12 字段齐全 + 假验证码 → `action:"InvalidCaptcha"`。
- DMM 播放页：`GET https://www.dmm.co.jp/service/digitalapi/-/html5_player/=/cid={cid}/mtype=AhRVShI_/service=digital/floor=AV/mode=/`（`Cookie: age_check_done=1`）→ 200，含 `const args = ...;`；直接候选 cid 命中 `snis00229/midv00001/ipx00001/mide00001/ssis00001/jul00001/pred00001`。
- DMM GraphQL：`POST https://api.video.dmm.co.jp/graphql`，查询 `{ legacySearchPPV(limit:10, offset:0, sort:SALES_RANK_SCORE, floor:AV, queryWord:"midv00001") { result { contents { id floor contentType } } } }` → 返回 `midv00001`；旧字段 `contentId/serviceCode/floorCode` 返回 422。
- DMMRSC：`GET https://api-dmmrsc.131433.xyz/api/cover/{code}`、`/api/trailer/{code}`（Bearer token）→ 结果见 11 节；proxy URL 的 `exp` 约 3~5 分钟。
- Javxy：`GET https://javxy.cc.cd/trailers/MIDV-001?client=laosiji-new` + 脚本 token → 401 `account_required`。
- Wikipedia：`GET https://ja.wikipedia.org/wiki/三上悠亜` → 200，字段可解析。
- 翻译：`GET https://translate-pa.googleapis.com/v1/translate?...` → 200，返回中文译文。
- 以上均为只读/匿名或无效凭证探测，未创建账号、未登录真实账号；登录成功响应体与登录后 API 响应仍需真实账号实测。

---

## 13. 真实账号实测结果（2026-12-24，登录态已全部打通）

> 使用用户提供的真实账号，在 AI 识别失败后由用户手动输入验证码完成登录。全程只读：只调用了登录、验证码、搜索、详情、短评、相关清单、磁力、榜单接口，未做任何点赞/发布/收藏/修改操作。测试结束后已删除本地 token 文件与验证码临时文件；测试账号明文密码不写入本文。

### 13.1 登录与验证码（已跑通）

- **验证码接口**：`POST /api/v1/auth/captcha`（设备 v2 签名、空 body）→ `data` 实测包含 `{ captcha_type, captcha_key, image, expires_in }`，**`expires_in = 300`（5 分钟）**。
- **验证码过期与错误行为**：
  - 同一张图超过 5 分钟后提交，返回 `InvalidCaptcha`（与验证码填错返回相同 action/message，客户端无法区分是输错还是过期）。
  - 同一 `captcha_key` 在连续几次输错后仍可继续提交（未立即锁死 key），但**过期即失效**。因此 123 的登录弹层应：
    1. 显示图片 + 明显的“刷新验证码”按钮；
    2. 本地记录验证码获取时间，超过约 4 分钟自动换一张新图；
    3. `InvalidCaptcha` 时提示“验证码错误或已过期”，保留输入框并自动刷新图片（清掉旧 `captcha_key`），让用户重新输入，不必重输账号密码（密码保留在内存输入框直到本次登录成功/主动关闭弹层，不落盘）。
- **登录成功响应**：`POST /api/v1/sessions`（`application/x-www-form-urlencoded`，12 字段，设备 v2 签名）→ `success:1`，`data` 包含：
  - `token`：116 字符的 JWT（`alg: HS256`），payload 只有 `{"id":...,"username":...}`，**没有 `exp`/`iat`**；
  - `user`：`{ id, username, email, is_vip, vip_expired_at, want_watch_count, watched_count, promote_users_count, share_url, promotion_code, promotion_days, checkin_days, last_checkin_at }`；
  - `banner_type`、`following_tags`。
- **token 过期策略**：JWT 本身无 `exp` 声明，客户端不要解析 `exp` 自动过期；服务端在 token 失效时返回 `JWTVerificationError`，123 收到后清 token 并引导重新登录（保留匿名短评/清单回退）。退出登录只清本地 token（不调用未知注销接口）。

### 13.2 搜索 `/api/v2/search`（登录后）

- 请求参数（已实测通过）：`q`、`page=1`、`type=movie`、`limit=5`、`movie_type=all`、`from_recent=false`、`movie_filter_by=all`、`movie_sort_by=relevance`。
- 响应 `data = { movies: [...], current_page: 1 }`（没有总页数/总数，只有 `current_page`）。
- `movies[]` 实测字段：`id`（hash id，如 `QNE0M`）、`number`（编号，如 `SNIS-229`）、`title`、`origin_title`、`release_date`、`duration`、`thumb_url`、`cover_url`、`has_cnsub`、`magnets_count`、`has_preview_images`、`has_preview_video`、`new_magnets`、`can_play`、`first_magnets`、`play_subtitle`、`crack_model`、`preview_images`。
  - 注意：**列表/搜索结果里的 `preview_images` 实测为空数组 `[]`**，不能用它当剧照；剧照必须请求 v4 详情。
- **编号查询兼容**：
  - `SNIS229`（无连字符）搜索可正常返回 `SNIS-229`；但返回顺序有近似编号，仍需精确匹配 `number`（比较时统一大写、去连字符/空格）。
  - **FC2 特殊**：搜 `FC2-PPV-4025269` 返回空数组；搜纯数字 `4025269` 才能搜到，且 JavDB 的 `number` 是 **`FC2-4025269`**（不是 `FC2-PPV-...`）。
  - 123 的 `VideoCodeNormalizer` 里 FC2 规范是 `fc2-ppv-xxxx`，所以 `JdbIdResolver` 必须做格式转换：
    - 查询词：FC2 系列先提取纯数字去搜；
    - 精确匹配：把两边都归一成“数字部分”（对 FC2）或去连字符大写形式（普通编号），不要直接用 `FC2-PPV` 字符串相等比较。

### 13.3 详情 `/api/v4/movies/{hash}?from_rankings=false`（登录后）

- 外层 `data` 实测为 `{ share_info, show_vip_banner, movie }`，影片数据在 **`data.movie`**（不在 `data` 根）。
- `movie` 完整字段键（实测）：`actor_movies, actors, can_play, comments_count, cover_url, crack_model, director_id, director_name, duration, has_cnsub, has_preview_images, has_preview_video, id, magnets_count, maker_id, maker_name, number, number_letter, origin_title, play_sources, play_subtitle, preview_images, preview_video_url, publisher_id, publisher_name, relative_movies, release_date, review, reviews_count, score, series_id, series_name, summary, tags, thumb_url, title, top_rankings, type, want_watch_count, watched_count`。
- 重点字段实测值（SNIS-229）：
  - `preview_images`：10 项，`[{ "thumb_url": "https://tp.mllsh.com/rhe951l4q/samples/qn/QNE0M_s_0.jpg", "large_url": ".../QNE0M_l_0.jpg" }]`；
  - `preview_video_url`：`https://jdforrepam.com/api/v1/movies/ttm3u8/preview/109015/0/720p.m3u8?sign=...&t=...`（**HLS m3u8**，不是裸 mp4；详见 13.5）；
  - `actors[]`：`{ id, name, gender, avatar_url }`（`avatar_url` 也是 `tp.mllsh.com/rhe951l4q/...`，需归一化）；
  - `tags[]`：`{ id, name }`；`duration` 分钟（Int）；`score` Double；`summary` 简介。
- **FC2 详情实测**：`has_preview_video=false` 时 `preview_video_url=null`，`preview_images` 可能只有 2 张——必须根据 `has_preview_images/has_preview_video` 与 null 判断入口显隐，不能默认非空。
- **意外收获（免费相关推荐数据）**：`movie.relative_movies`（实测 9 条）与 `movie.actor_movies`（实测 9 条，同创作者作品）返回 `{ id, number, thumb_url }`，123 可用 `number` 直接映射到自己库里的条目做“相关作品/同创作者作品”横向区块（零额外请求），或点击跳转搜索。

### 13.4 图片 URL 与 User-Agent（接入 123 最容易踩的两个坑，已实测）

1. **`tp.mllsh.com/rhe951l4q/...` 原样下载拿到的不是正常 JPEG**：
   - 实测头像、剧照、封面的 `tp.mllsh.com` URL 返回 `content-type: image/jpeg` 且 HTTP 200，但**字节流是加密/混淆后的内容，PIL 无法解码**（首字节非 `FF D8 FF`），直接喂给 Coil 也会加载失败。
2. **把前缀替换为 `web_image_prefix`（`https://c0.jdbstatic.com/`）后得到正常 JPEG**：
   - `/avatars/...`（125x125）、`/samples/..._l_0.jpg`（800x537）、`/covers/...`（`cover_url` 归一化后 800x536）在 `c0.jdbstatic.com` 全部 200 且是正常 JPEG。
   - 因此 `normalizeCoverUrl` 是**必需的解码/转域名步骤**，不只是换 CDN：把 `https://.*?/rhe951l4q` 前缀替换为 startup 返回的 `web_image_prefix`（兜底 `https://c0.jdbstatic.com`）。
3. **例外路径**：`thumb_url` 的 `.../small_covers/...` 在 `c0.jdbstatic.com` 上实测返回 **403 AccessDenied**。123 不要给卡片用归一化后的 `thumb_url`；封面直接用归一化后的 `cover_url`（800px），剧照缩略图用 `preview_images` 的 `thumb_url`（`/samples/..._s_N.jpg`）。
4. **`c0.jdbstatic.com` 会拦截 OkHttp 默认 UA**：
   - 实测 `User-Agent: okhttp/4.12.0` 请求 `c0.jdbstatic.com` 返回 **403 Cloudflare HTML**；而 `Dart/3.5 (dart:io)`、`Media3/1.11.1`、`ExoPlayerLib/...`、浏览器 UA 都返回 200 正常 JPEG。
   - 123 的 Coil 默认走 OkHttp UA（`okhttp/...`），**必须给 JavDB 图片单独配置带 `User-Agent: Dart/3.5 (dart:io)` 的 OkHttpClient/ImageLoader**（或在拦截器里对 `c0.jdbstatic.com` 重写 UA），否则全部图片静默 403。
   - API 域名 `jdforrepam.com` 的 JSON/HLS 请求对 `Dart/3.5` 和 `okhttp/4.12.0` 均实测 200（仍建议统一用 `Dart/3.5 (dart:io)` 贴近原 App）。

### 13.5 预告播放：确认是 AES-128 HLS，Media3 可直接播

- `preview_video_url` 是 `jdforrepam.com/api/v1/movies/ttm3u8/preview/.../720p.m3u8?sign=...&t=...`，带临时签名参数（`t` 为秒级时间戳）；每次进详情拿到的 URL 签名不同，**播放前现取详情，不要长期缓存完整签名 URL**。
- 实测 playlist 内容（无 `Authorization` 头也能获取，200）：
  - `#EXT-X-PLAYLIST-TYPE:VOD`、`#EXT-X-KEY:METHOD=AES-128,URI="https://h1.hnhr01.com/rhe951l4q/preview_videos/.../encryption.key"`；
  - 分片为**绝对 URL**：`https://h1.hnhr01.com/rhe951l4q/preview_videos/.../seg-1-v1-a1.ts?sign=...&t=...`。
- 实测 `encryption.key`（16 字节，`application/octet-stream`）和 `.ts` 分片在**不带 token/cookie**、使用 `Media3/1.11.1` 或 `Dart/3.5` UA 下均 200 下载成功。
- 结论：123 用现有 **Media3 HLS 播放器直接播放 `preview_video_url` 即可**（Media3 原生支持 AES-128 HLS），DataSource 的 User-Agent 建议显式设为 `Dart/3.5 (dart:io)`；播放失败（签名过期）时重新请求一次 v4 详情拿新 URL 重试。

### 13.6 短评字段与“数量”陷阱（真实数据验证）

- `/api/v1/movies/{hash}/reviews` 带 token 正常返回；`data` 仍只有 `reviews`（无 `has_more`）。无效 hash 才 404。
- **`reviews_count` 不是 `/reviews` 列表的短评条数**（实测对比）：

| hash | `reviews_count` | `comments_count` | `/reviews` 实际返回条数（limit=5） |
| --- | --- | --- | --- |
| `QNE0M` | 149 | 1 | **0** |
| `gyPBgg` | 1442 | 2 | **2** |
| `ZY5eq` | 10212 | 58 | **5**（limit 48 时共约 58~63 条） |
| `pkm8w` | 115 | 1 | **1** |

  - 结论：`comments_count` 更接近短评列表量级，但个别影片（如 `QNE0M`）会因隐藏/审核等原因显示 1 条而 API 返回 0；`reviews_count` 是大得多的统计口径。**123 的短评入口不要直接标 `reviews_count` 作为短评数**，建议不显示数字角标，或者入口写“短评”并在列表里按实际加载分页。
- 短评条目字段差异：
  - 影片下 `/reviews` 返回：`id, user_id, username, watched_count, status, status_title, score, content, likes_count, liked, created_at`（**没有 `movie`**）；
  - 新发现的两个登录后只读接口（可扩展“短评广场”）：
    - `GET /api/v1/reviews/discover?page=1&limit=5` → `data.reviews[]`（无 `has_more`）；
    - `GET /api/v1/reviews/ranking?page=1&limit=5` → `data.reviews` + `data.has_more`（bool）；
    - 这两个接口的 `reviews[]` **包含嵌套 `movie`**（`{ id, number, title, origin_title, score, thumb_url, release_date }`），但不含 `status/status_title`。因此 123 的 `Review` 模型必须把 `movie`、`status`、`status_title` 设为可空/默认值。
  - 扩展想法：如果 123 以后想加“短评广场/高分短评”，`/reviews/ranking` 和 `/reviews/discover` 是现成数据源，且每条自带 `movie.number`，可以直接点回 123 对应编号的详情页（复用 `JdbIdResolver` 反查或直接搜编号）。

### 13.7 磁力与榜单（登录后实测通过）

- **磁力** `GET /api/v1/movies/{hash}/magnets`：
  - `data = { magnets: [...] }`（SNIS-229 返回 14 条，FC2 样本返回 5 条）；
  - 字段：`hash, name, size, files_count, hd, cnsub, created_at, pikpak_url`；`size` 单位是 **MB**（如 `6237` = 约 6.1GB，脚本用 `size/1024` 转 GB），`created_at` 是 `YYYY-MM-DD` 字符串，`pikpak_url` 为第三方跳转链接（只读展示可不处理，复制 magnet 链接用 `magnet:?xt=urn:btih:${hash}`）。
- **Top250** `GET /api/v1/movies/top?start_rank=1&type=all|year|video_type&type_value=&ignore_watched=false&page=1&limit=50`：
  - `data = { generated_at, movies: [...], current_page }`，列表项含 `ranking` 排名（1..N）；
  - **`has_cnsub` 作为 query 参数传给服务端不生效**（实测 `has_cnsub=0` 仍返回 `has_cnsub:true` 的条目）——脚本是在客户端过滤 `item.has_cnsub`（`top250.js` L90），123 也要在客户端过滤；注意脚本 UI 只分页 5 页，API `current_page` 正常返回。
- **热播榜** `GET /api/v1/rankings/playback?period=daily|weekly|monthly&filter_by=high_score|all`：实测 `data = { movies: [...] }`，一次返回 **60 条**（asm `rank_presenter.dart` 确认 `filter_by` 取值为 `all`/`high_score`）；123 若做榜单页可对这 60 条做本地分页/懒加载（参考 `de.js` 的 slice 做法），无需再传分页参数刷请求。
- **FC2 榜** `GET /api/v1/rankings?period=daily|weekly|monthly&type=3`：同样返回 `data.movies` 60 条。

### 13.8 登录打通后的最终推荐落地清单（替换旧方案冲突处）

| 模块 | 最终做法 |
| --- | --- |
| `JdbSigner` / `JdbDeviceStore` | 按 handoff v2 实现 + 时钟偏移；设备注册在登录/请求前自动完成；`device_secret`/token 用 Keystore 加密或私有 DataStore |
| `JdbAuthRepository` | `POST` captcha（存 `captcha_key` 与获取时间）→ 12 字段 urlencoded 登录 → 存 `data.token` 与 `data.user.username`；`InvalidCaptcha` 自动换新图；本地超 4 分钟自动换新图 |
| `JdbApiClient` | OkHttp（UA `Dart/3.5 (dart:io)`）；自动带 `X-JD-*` 与有则带 `Bearer`；信封 `success==1` 判成功；按 `action` 分流：`InvalidSignature/DeviceExpired` 重注册设备重试 1 次，`ClockSkew` 校正重试，`JWTVerificationError` 清 token 提示重登（匿名接口可去 token 重试），`InvalidCaptcha` 返回登录层刷新验证码；非 2xx 也先尝试解析信封 |
| `JdbIdResolver` | `/api/v2/search`（Bearer）拿 `movies[]`；FC2 提取纯数字查询、按数字匹配 `number`；普通编号按去连字符大写匹配；缓存 `code -> hash`；网页搜索仅兜底 |
| 详情数据 | `/api/v4/movies/{hash}?from_rankings=false` → `data.movie`；一次详情可同时驱动剧照、预告、评分/时长/创作者/标签、相关作品（`relative_movies`/`actor_movies`），可用 `reviews_count` 以外的字段做展示 |
| 图片加载 | URL 统一 `normalizeImageUrl`（`https://.*?/rhe951l4q` → `web_image_prefix` 或 `https://c0.jdbstatic.com`，仅 `/covers`、`/samples`、`/avatars` 路径放心用，`/small_covers` 避免用）；Coil 用独立 OkHttpClient 设置 `User-Agent: Dart/3.5 (dart:io)`；原始 `tp.mllsh.com` 不要直接给 Coil |
| 剧照 | `preview_images`（`thumb_url` 列表 + `large_url` 大图，Coil 按上面规则加载）→ 全屏 `HorizontalPager` 查看/保存；缺失时 DMM `sample_l` 兜底（标来源） |
| 预告 | 主源 `preview_video_url`（Media3 HLS，UA `Dart/3.5`，现取现播，签名失效重拉详情）→ fallback `DmmTrailerResolver`（候选 cid 直抓 digitalapi → Affiliate `hits=100` → 修正后 GraphQL） |
| 短评 | `reviews` 接口分页（`limit=20`，`size<limit` 判尾页），`hotly/recently` 切换；链接化（magnet/ed2k/http 可复制/打开）、关键词本地过滤；条目不依赖 `movie`/`status`；入口不硬挂 `reviews_count` |
| 相关清单 | `related` 接口分页（`limit=20`），展示 `name/description?/movies_count/collections_count/views_count/created_at`；不做保存/收藏 |
| 可选扩展 | 磁力列表（字段与单位见 13.7 + Kotlin 排序过滤）；Top250/热播/FC2 榜（注意 `has_cnsub` 客户端过滤、playback 60 条本地分页）；`relative_movies`/`actor_movies` 相关推荐区块；短评广场（`/reviews/ranking`、`/reviews/discover`） |

---

## 14. 给后续开发 AI 的协作约定（用户要求记录）

在后续开发 123 的 JavDB 功能时，AI 应按以下流程向用户要测试账号并做实时验证：

1. **开工前主动索取账号与测试授权**：
   - 开发 AI 应在开始联调前主动向用户询问：“是否有可用于测试的 JavDB 账号和密码？我会只调用只读接口（登录、搜索、详情、短评、清单、磁力、榜单），不做点赞/发布/修改；登录时会抓验证码图片给你人工输入，也可以你告诉我验证码。”
   - 只有用户明确同意后才开始登录测试；不要自己注册新账号，也不要从用户手机 App 里偷读 token。
2. **验证码由用户辅助输入的高效流程（已验证）**：
   - 先自动完成设备 v2 注册与 `POST /api/v1/auth/captcha`；
   - 把 base64 GIF 解码保存到本地临时目录并放大（建议 4x 高清插值）后**立即展示给用户**（文件预览或内嵌图片），同时用提问工具请用户输入字符；
   - 验证码 `expires_in=300` 秒，**拿到图后必须马上让用户输入、拿到后立即提交**（本次曾因间隔超过 5 分钟导致验证码过期返回 `InvalidCaptcha`）；
   - 若返回 `InvalidCaptcha`，重新获取新图再请用户确认，不要在同一个快过期的 key 上反复猜。
3. **凭据安全红线**：
   - 测试账号密码、token **只通过环境变量/内存/临时文件传递**，用完立即删除临时 token 文件；
   - **绝不写进仓库文档、设计文档、单元测试 fixture、提交记录或日志**；文档只记录接口字段与“测试时向用户索取”的约定；
   - 脱敏样本可以保留（例如 `jdb/work/jdb-fixtures/v4-movie-detail.json`，其中 `preview_video_url` 的 `sign`/`t` 已替换为 `<redacted>`），但真实响应里若含用户个人信息（email、username 等）要先脱敏再作为测试 fixture。
4. **测试范围纪律**：
   - 默认只测只读接口；即使手上有有效 token，也不要顺手调用 `POST/DELETE` 评论、清单保存、点赞、资料修改等接口；
   - 测试并发与频率保持低（串行、必要时 300ms+ 间隔），避免触发账号风控；
   - 单元测试优先用脱敏 fixture + mock 信封（覆盖 `InvalidCaptcha`、`JWTVerificationError`、`ResourceNotFound`、`DeviceExpired`、无 `has_more` 的分页等分支），不要依赖真账号跑 CI。

---

## 15. 最终范围取舍（用户拍板，2026-12-24 深夜）

> 本节覆盖前文（含 11、13.8 节）与之冲突的推荐，后续按本节范围实施。

1. **登录验证码必须写进用户交互与文档**：登录强制图形验证码，**由用户手动输入**（不要靠 OCR/AI 猜图反复提交）。验证码有效期 300 秒，**弹层打开立即拉取并展示图片，提示用户尽早输入**，配“换一张”按钮。
2. **首期核心保留**：JavDB 登录态 + 编号→hash id + **剧照** + **短评** + **相关清单**（官方 API 主路径）。
3. **短评能拿到全部，接口是分页的**：`limit` 上限 50、响应无 `has_more`，翻页直到某页条数 `< limit`（或 0）即可拿全。本轮匿名实测 `ZY5eq`：`limit=50` 第 1 页 50 条、第 2 页 13 条，共 63 条拿全；`sort_by=hotly` 与 `recently` 排序均验证有效（hotly 按赞数、recently 按日期）。**123 默认每页 20 条懒加载**；全量加载作为可选后台模式（串行 `limit=50`、间隔 400~500ms）。
4. **预告降优先级（默认不做）**：123 本身能看正片，预告不是刚需。首期不做预告入口，也不做 DMM 预告 fallback 链；以后需要时仅用 v4 的 `preview_video_url`（AES-128 HLS）给 Media3 播。
5. **`relative_movies` / `actor_movies` 区块不做**：123 详情已有同片推荐。
6. **磁力不做**：不做 `/magnets` 和磁力排序过滤模块。
7. **榜单降优先级（P2 可选）**：Top250/热播/FC2 不进首期。

### 15.1 DMM 高清封面：同意“只做预览大图按钮，不保存、不替换主封面”

- 已验证用户给的 `ipzz00982pl.jpg`：2184x1468（JPEG 795KB，`?f=webp` 为 WebP 520KB）；`ipzz00982` 等普通 JPEG 直链在默认 `okhttp`/`Coil` UA 下直接 200，**无需自定义 UA/Referer**（区别于 JavDB `c0.jdbstatic.com` 图片）。
- **同意理由**：123 已有 800px 封面与手动封面体系，主封面混入 DMM 横版高图收益小、维护成本高；做一个“预览高清封面”按钮干净、零数据污染（不写 Room、不进相册）。
- **交互与判定**：点击后解析候选 cid（前缀小写+5位补零）直拼 `awsimgsrc...pl.jpg`（必要时 DMMRSC `cover.hd` 回退）→ 下载并解码尺寸：**只有宽度 > 800px 才弹出全屏缩放预览（不加保存按钮）**；若 800px 或 404 则提示“暂无更高分辨率封面”。会话内存缓存正/负结果，避免重复点击重复下载。
