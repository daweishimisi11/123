# jdb 只读功能接入 123：探索结论与实施交接文档

- 状态：探索与方案调研完成，**尚未修改 123 业务代码**；已归档至本仓库 `docs/designs/jdb-readonly/`（UI 落点为方向性建议，接口参数与范围取舍已定）
- 日期：2026-12-24
- 目标范围：**只读**——剧照、预告、短评列表、相关清单列表；不做登录后互动（点赞/发短评/保存清单）、不做播放、不做 VIP/广告相关
- 结论一句话：123 的网页源（123 / LTX）没有这四类数据，只能在 123 里接入 jdb 后端 `https://jdforrepam.com` 的 API；请求签名（v2）已完全还原并**实测通过**，但**四项在服务端都需要登录 token**，所以 123 里必须先有可用的 jdb 登录态（自己实现登录，或让用户粘贴 token）。
- **⚠️ 重要后续修订（2026-12-24 晚，已完成真实账号登录实测）**：本文 1.4~1.6 的部分结论已过时（验证码实际是 POST、短评/清单匿名也可通、`has_more` 实测不返回、图片需换域名且改 UA、预告是 AES-128 HLS 等）。**实施前请务必阅读本文末尾新增的 `## 6. 2026-12-24 真实账号复测修订与新增`，以及与 JHS-enhance 的完整对比文档 [`jdb-script-references.md`](jdb-script-references.md) 第 13~14 节（最终口径以这两处为准）**。

---

## 1. 已核实的结论（含证据）

### 1.1 123 现有源没有这些数据

- 123 是 Kotlin/Compose + Jsoup 抓 `123av` / `LTX` 网页，详情页由 `JsoupDetailParser` / `LtxJav*` 解析。
- `Video` 模型里只有：封面、悬停预览动图 `previewUrl`、同片推荐 `relatedStatic`、信息行 `infoRows` 等。
- 站点 HTML 中只有 `data-preview` 悬停动图，**没有剧照组图、预告视频、用户短评、用户清单**。纯搬 UI 不会有数据。

### 1.2 jdb 客户端形态（分析素材位置）

- Flutter AOT（Dart 3.14.0，arm64）+ `libsecurity.so`；业务逻辑全在 `libapp.so` 快照里。
- 网络层：dio + `AuthInterceptor`（`net/intercept.dart`）+ `ApiSigner`（`net/api_signer.dart`）。
- 已反编译的符号化汇编（原始未打补丁 libapp.so）：`C:/code/REA/jdb/work/out314/asm/astarte/`
  - 补丁版汇编：`C:/code/REA/jdb/work/out314_clean/asm/astarte/`
  - 原始 APK：`C:/code/REA/jdb/jdb_official_v1.9.44.21.apk`
  - 补丁包/说明：`jdb_patched_v1.9.44.21.apk`、`PATCH_NOTES.md`、`patch_libapp_arm64.py`、`patch_libsecurity_arm64.py`
- 关键文件（asm 内相对路径）：
  - `net/api_signer.dart`：签名、设备注册、设备存取、时钟校正
  - `net/intercept.dart`：`AuthInterceptor`（token、语言头）
  - `net/http_api.dart`：全部 API 路径模板
  - `mine/models/userinfo_entity.dart`、`home/models/movie_info_entity.dart`、`home/models/movie_entity.dart`、`home/models/movie_comment_entity.dart`、`home/models/movie_lists_entity.dart`
  - `home/presenter/movie_comment_presenter.dart`、`movie_related_list_presenter.dart`、`movie_lists_presenter.dart`、`movie_presenter.dart`、`trailer_presenter.dart`
  - `home/movie_preview_page.dart`、`movie_preview_all_page.dart`、`movie_trailer_page.dart`

### 1.3 请求签名 v2（已用真实请求验证）

#### 设备注册（无需登录）

```
POST https://jdforrepam.com/api/v2/devices
Content-Type: application/json
X-JD-Key:   zgderkluz0
X-JD-Ts:    <unix 秒>
X-JD-Nonce: <24 位 [A-Za-z0-9] 随机串>
X-JD-Sign:  <见下>

body（键顺序固定，紧凑 JSON）:
{"platform":"android","app_version":"official","app_version_number":"1.9.44"}
```

canonical（8 行，`\n` 连接，无结尾换行）：

```
JD2
POST
/api/v2/devices
<query，空串>
<sha256_hex(body 的 UTF-8 字节)>
<ts 秒>
<nonce>
zgderkluz0        ← 注册时第 8 段是 keyId，不是 deviceId
```

`X-JD-Sign = lowerHex( HMAC-SHA256( key = ASCII("e1184d85e8e82e466ecc6d6932462eeae0ef6856f15288222234d107b1f812b6"), canonical ) )`

响应（实测）：

```json
{"success":1,"action":null,"message":null,
 "data":{"device_id":"zgderkluz0.<随机>","device_secret":"<64位hex>","server_time":1798115075}}
```

#### 普通业务请求

```
X-JD-Key:    zgderkluz0
X-JD-Device: <device_id>
X-JD-Ts:     <unix 秒>
X-JD-Nonce:  <24 位随机串>
X-JD-Sign:   <见下>
```

canonical 8 段与注册相同，仅第 8 段换成 `device_id`：

```
JD2
<METHOD 大写>
<apiPath：从 "/api/" 开始，含路径、不含域名>
<query：原始 query 串，不含 "?"；无 query 用空串>
<sha256_hex(实际发送的 body 字节)；GET/无 body 用 sha256("") = e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855>
<ts 秒>
<nonce>
<device_id>
```

`X-JD-Sign = lowerHex( HMAC-SHA256( key = ASCII(device_secret), canonical ) )`

要点（都是踩过的坑）：

- **ts 是秒，不是毫秒**（`ApiSigner._now`：micros / 1000 / 1000 + 偏移）。
- 时钟偏差：注册/请求响应里带 `server_time`，原 app 用 `_updateClockOffset` 记录 `offset = server_time - 本地秒`，后续 `ts = 本地秒 + offset`；返回 `action=ClockSkew` 时会校正重试。
- `nonce` 每次请求随机 24 位 `[A-Za-z0-9]`（`_nonce()` 用 SecureRandom 从 62 字符表取 24 个）。
- **query 必须与发送的 URL 原文一致**（Dio 用 `uri.query`；用 OkHttp 就是 `HttpUrl.encodedQuery ?: ""`）。签名里不要带 `?`，也不要把 query 参与 path。
- body hash：app 先 `jsonEncode` 再 UTF-8 编码成字节发送，hash 就是对这串字节做 sha256（小写 hex）。GET 无 body 用 `sha256("")`。
- Dart 里若 `data` 是 String，`_bodyHash` 会返回字面量 `"UNSIGNED"`；app 实际都先编码为字节，正常按上面算即可。
- 原 app 的 native 细节（**123 不需要搬运 `.so`**）：
  - `apiKeyIdV2()` 返回常量 `"zgderkluz0"`（`libsecurity.so` 偏移 `0x15b4d`）
  - `apiSignV2(message)` = 标准 HMAC-SHA256，key 是上面那串 64 字符 ASCII（在 `.rodata` 里以 ipad/opad 块 XOR 混淆存放，已还原）
  - `getSecret()`（Flutter 通道 `getIKey`）只服务旧版 `jdsignature` 链路，v2 不用
  - `libsecurity.so` 的 `JNI_OnLoad` 里有原签名证书 MD5 校验（重打包会 `JNI_ERR`），与 123 接入无关
- 已实测结果（2026-12-24）：
  - 注册成功，拿到测试设备：`device_id = <device_id>`，`device_secret = <64位hex device_secret>`
  - `GET /api/v1/lists/related?movie_id=...&page=1&limit=10` 签名通过、匿名返回 `{"success":1,...,"data":{"lists":[],"current_page":1}}`
  - `GET /api/v4/movies/SNIS-229` 签名通过，但返回 `JWTVerificationError 請登錄帳號`（说明签名对了、缺登录）

#### 响应信封

```json
{"success":1,"action":null,"message":null,"data":{...}}
{"success":0,"action":"InvalidAppKey","message":"無效的簽名","data":null}
```

已知 `action`：`InvalidAppKey`（签名错）、`ParameterInvalid`（缺参数，如 `參數不能爲空: jdsignature`）、`JWTVerificationError`（未登录/过期）、`ResourceNotFound`（404）、`ClockSkew`、`DeviceExpired`（设备需重注册）、`UpgradeRequired`。HTTP 状态码不总是 200（404 会带 HTTP 404）。

#### 已验证的 Python 参考实现

```python
import hmac, hashlib, time, secrets, string

KEY_ID = "zgderkluz0"
NATIVE_KEY = "e1184d85e8e82e466ecc6d6932462eeae0ef6856f15288222234d107b1f812b6"
# 由程序运行时调用 /api/v2/devices 注册后获得并持久化；切勿把真实设备凭证硬编码进仓库
DEVICE_ID = "<运行时注册获得的 device_id>"
DEVICE_SECRET = "<运行时注册获得的 device_secret>"

def sha256_hex(b: bytes) -> str:
    return hashlib.sha256(b).hexdigest()

def nonce() -> str:
    return ''.join(secrets.choice(string.ascii_letters + string.digits) for _ in range(24))

def canonical(method, path, query, body_hash, ts, nonce_, device):
    return "\n".join(["JD2", method.upper(), path, query, body_hash, str(ts), nonce_, device])

# 1) 注册：key = NATIVE_KEY，第 8 段 = KEY_ID
body = '{"platform":"android","app_version":"official","app_version_number":"1.9.44"}'
ts = int(time.time()); n = nonce()
c = canonical("POST", "/api/v2/devices", "", sha256_hex(body.encode()), ts, n, KEY_ID)
sign = hmac.new(NATIVE_KEY.encode(), c.encode(), hashlib.sha256).hexdigest()
# headers: X-JD-Key=KEY_ID, X-JD-Ts=ts, X-JD-Nonce=n, X-JD-Sign=sign

# 2) 普通请求：key = DEVICE_SECRET，第 8 段 = DEVICE_ID；登录后再加 authorization: Bearer <token>
def signed_headers(method, path, query, body_bytes=None, token=None):
    ts = int(time.time()); n = nonce()
    bh = sha256_hex(body_bytes) if body_bytes is not None else sha256_hex(b"")
    c = canonical(method, path, query, bh, ts, n, DEVICE_ID)
    sign = hmac.new(DEVICE_SECRET.encode(), c.encode(), hashlib.sha256).hexdigest()
    h = {"X-JD-Key": KEY_ID, "X-JD-Device": DEVICE_ID, "X-JD-Ts": str(ts),
         "X-JD-Nonce": n, "X-JD-Sign": sign}
    if token:
        h["authorization"] = "Bearer " + token
    return h
```

Kotlin 落地要点（123 用 OkHttp 5.5 即可，不需要额外依赖）：

```kotlin
// 用 HttpUrl.encodedPath / encodedQuery 与 HttpUrl 原文保持一致
fun sign(secret: String, canonical: String): String {
    val mac = javax.crypto.Mac.getInstance("HmacSHA256")
    mac.init(javax.crypto.spec.SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
    return mac.doFinal(canonical.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}
// ts 用 seconds；device_secret 以 ASCII 字符串作为 HMAC key（不是 hex 解码后的 32 字节）
```

### 1.4 登录态（四项只读功能的硬前提）

- `AuthInterceptor`（`net/intercept.dart`，0xb78680 起）：`getToken()` 非空时加 `authorization: Bearer <token>`；同时会加 `accept-language`（由 `UserSettingLanguage` / `SystemLanguage` 的 `_` 换成 `-`）和 `connection: keep-alive`。
- 登录接口（asm 确认）：
  - `GET /api/v1/auth/captcha` → `data: { captcha_key, image(base64) }`（`mine/widgets/captcha_field.dart`）
  - `POST /api/v1/sessions`，form-data：`username`、`password`、`captcha_key`、`captcha`（`mine/presenter/login_presenter.dart`）
  - 注册 `/api/v1/auth/signup`、找回 `/api/v1/auth/password_reset`（只读用不到）
- **匿名实测结果**（签名正确前提下）：

| 接口 | 匿名结果 |
| --- | --- |
| `GET /api/v4/movies/{id}` | `JWTVerificationError 請登錄帳號` |
| `GET /api/v2/search?q=...` | `JWTVerificationError` |
| `GET /api/v1/movies/{id}/reviews` | `ResourceNotFound`（SNIS-229 / 123456 都是 404，未到鉴权层，id 形态待实测） |
| `GET /api/v1/lists/related?movie_id=...` | **可用**（`success:1`，返回空 lists/current_page） |
| `GET /api/v1/lists/simple` | `JWTVerificationError` |
| `GET /api/v1/reviews/discover`、`/api/v1/reviews/ranking` | `JWTVerificationError` |
| `GET /api/v1/startup?platform=android&app_channel=official&app_version=official&app_version_number=1.9.44` | **可用**（返回 splash_ad / user / setting 等） |
| `GET /api/v1/articles?page=1&limit=2` | **可用** |

- 结论：jdb 客户端里这四个功能没有登录拦截，但**服务端对详情、短评、搜索都要求 token**；相关清单接口本身匿名可通，但 `movie_id` 要由详情拿到。因此 123 接入时必须先解决登录态：要么在 123 里实现“账号密码 + 图形验证码”登录并安全保存 token；要么做一个调试入口让用户手动粘贴 token。**没有 token 就只能验证签名，拿不到这四项数据。**
- token 是 JWT，过期/失效时服务端返回 `JWTVerificationError`；客户端 `BasePagePresenter` 对这个 action 有专门分支（跳登录）。123 侧建议：401/JWTVerificationError 时提示重新登录。

### 1.5 四项功能对应的接口与字段

> 字段来自实体类 `fromJson` 的字符串键表（asm 逐字确认）；完整 JSON 样本需要有效 token 才能抓，列在 1.6 待实测。

#### ① 剧照

- 来源：`GET /api/v4/movies/{id}?from_rankings=false`（`HttpApi.movie_info` 拼 `/api/v4/movies/` + id；presenter 追加 `from_rankings=true|false`）
- 字段（`MovieInfoEntity`）：
  - `has_preview_images`（bool）
  - `preview_images`：`List<PreviewImages>`，每项 `{ "large_url": "...", "thumb_url": "..." }`（`home/models/movie_entity.dart` 里的 `PreviewImages`）
  - 相关：`number`、`title`、`thumb_url`、`cover_url`
- 原 app 交互：详情页入口 → 全屏查看器（左右滑、保存到相册、分享）；“全部剧照”页是把图片列表 `jsonEncode` 后拼到 web 页（`<静态基址>?imagejson=<encodeComponent(json)>&code=<编号>&initpage=<索引>`）。
- 123 侧建议：不照搬 web 页，直接横向缩略图条 + 全屏查看器（可复用 123 现有大图缩放/保存组件，Coil 加载 `thumb_url` / `large_url`）。

#### ② 预告

- 同详情接口字段：`has_preview_video`（bool）、`preview_video_url`（string）
- 原 app：`AppPlayer` 直接播放 `preview_video_url`，**不走 `/play` 接口、不受 VIP 限制**；`trailer_presenter` 拉一次 `/api/v1/users` 只是登录后存进度。
- 123 侧建议：详情页“预告”按钮 → 复用现有 Media3 播放器弹层/页面，直接把 `preview_video_url` 作为播放源（先按直链 m3u8/mp4 处理，实测 URL 形态后再决定是否需要额外 header）。

#### ③ 短评（只读列表）

- 请求：`GET /api/v1/movies/{id}/reviews?sort_by=hotly|recently&page=<n>&limit=48`
  - 参数名来自 `movie_comment_presenter`（`sort_by`、`page`、`limit`，默认 limit=48；`hotly`=最热、`recently`=最新）
  - 路径模板来自 `HttpApi::modify_comment`：`/api/v1/movies/` + id + `/reviews`
- 响应 `data`（`MovieCommentEntity`）：`{ "reviews": [ ... ], "has_more": bool }`
- `reviews[]` 字段：`id`、`content`、`score`、`likes_count`、`liked`、`user_id`、`username`、`user`（对象，含 `id`/`username` 等）、`created_at`、`movie`（对象，含 `id`/`number`/`title`/`origin_title`/`release_date`/`thumb_url`/`status`/`status_title`/`watched_count` 等）、`number`、`title`、`origin_title`、`release_date`、`thumb_url`、`status`、`status_title`、`watched_count`、`reviews`
- 互动接口（**不在只读范围**，列出供了解）：`POST/DELETE /api/v1/movies/{id}/reviews`（发/删）、`POST /api/v1/movies/{id}/reviews/{rid}/like`、`POST /api/v1/movies/{id}/reviews/{rid}/report`
- 123 侧建议：详情页“短评”入口 → 底部抽屉或子页（`AppModalBottomSheet`），最热/最新切换 + 分页加载；只展示不提供点赞/发布。

#### ④ 相关清单（只读列表）

- 请求：`GET /api/v1/lists/related?movie_id=<id>&page=<n>&limit=<n>`（`movie_related_list_presenter`）
- 响应 `data`：`{ "lists": [ ... ], "current_page": 1 }`（已匿名实测结构）
- `lists[]` 字段（`MovieListsEntity`）：`id`、`name`、`description`、`movies_count`、`collections_count`、`views_count`、`privacy`、`is_default`、`has_movie`、`created_at`、`type`、`share_info`
- 注意：`/api/v1/lists/simple`（`page`/`limit`，无 `movie_id`）是“我的清单/选择清单”，需要登录，只读场景不用；`/api/v1/lists/{id}/movie_actions`、`/collect_actions` 是保存操作，需要登录，不在范围。
- 123 侧建议：详情页“相关清单”入口 → 底部抽屉列出 `name / movies_count / 描述`；不做保存操作。

#### ⑤ 编号 ↔ movie id 映射

- 123 的条目以编号为主（如 `SNIS-229`，见 `VideoCodeNormalizer.kt`）；jdb 接口路径里的 `{id}` 与 `movie_id` 用的是 jdb 的影片 id（实体里同时有 `id` 和 `number` 两个字段）。
- 原 app 的搜索：`GET /api/v2/search?q=<关键词>`（需要登录，响应结构待实测）；首页/列表返回的条目模型 `Movie` 同时带 `id` 与 `number`。
- **待实测**：`/api/v4/movies/{id}` 能否直接传编号（匿名时先被 JWT 拦住，测不出）；`/api/v1/movies/{id}/reviews` 传编号返回 404，可能只接受数字 id。实现时应先确认，再决定“用编号直接请求”还是“search 换 id 并本地缓存映射”。

### 1.6 待实测清单（拿到有效 token 后第一件事）

1. 用 token 请求 `GET /api/v4/movies/{id}?from_rankings=false`：抓完整 JSON，确认 `preview_images`、`preview_video_url` 实际形态、`id` 是数字还是编号、`number` 字段值。
2. `GET /api/v1/movies/{id}/reviews?sort_by=hotly&page=1&limit=48`：确认 `data.reviews` 实际结构、`has_more`、`limit` 上限、未登录是否真的 401。
3. `GET /api/v1/lists/related?movie_id=<真实 id>&page=1&limit=20`：确认真实返回与字段。
4. `GET /api/v2/search?q=SNIS-229`：确认返回结构与 `id`/`number` 映射方式。
5. `POST /api/v1/sessions` 登录全流程：验证码解析、响应里 token 字段名、过期策略、`JWTVerificationError` 行为。
6. 频率限制/风控：连续请求是否 429 或封设备；`DeviceExpired` 触发条件与重注册逻辑。

（以上都可以用第 4 节脚本 + 手机抓到的 token 直接验证；不要改动手机上的 app 数据。）

---

## 2. 123 侧接入方案（只读）

### 2.1 123 现状

- 技术栈（`gradle/libs.versions.toml`）：Kotlin 2.3.20、Compose BOM 2026.09、AGP 9.4.1、minSdk 26 / targetSdk 36、OkHttp 5.5.0、kotlinx.serialization 1.11.0、DataStore 1.2.1、Media3 1.11.1、Coil 2.7.0、Jsoup 1.23.2；版本 v2.1.4（README 徽章）。
- 站点数据源：`data/source/`（`Jsoup*`、`LtxJav*`、`SiteRegistry`），`data/model/Models.kt` 的 `Video`。
- 详情页：`ui/screens/detail/DetailScreen.kt`（`DetailContent` 在 997 行调用）→ `DetailContent.kt` 的 `DetailBody(...)`（215 行，内部是 `Column`，含标题、元信息、信息行、同片推荐等）；`DetailViewModel.kt` 管状态。
- 网络：`data/net/HttpClient.kt`（OkHttp，`HttpResponse`/`HttpStatusException` 等）。
- 无任何 jdb 相关代码。

### 2.2 建议新增模块（不改现有站点抓取）

```
data/jdb/
  JdbSigner.kt        # canonical + HMAC-SHA256 + sha256Hex + nonce + ts(秒)
  JdbDeviceStore.kt   # DataStore 存 device_id / device_secret / token / clockOffset
  JdbApiClient.kt     # OkHttp：注册设备、自动带 X-JD-* 与 authorization、信封解析、JWT 过期提示
  JdbModels.kt        # @Serializable：MovieInfo(仅取需要的字段)、PreviewImage、Review、ReviewPage、ListSummary、ListPage、Envelope<T>
  JdbRepository.kt    # 编号→id 映射缓存、四个只读接口封装
ui/screens/detail/jdb/  # 详情页内嵌区块与各只读弹层（Compose）
  JdbWorkInfoSection.kt     # 「作品资料」区块：横滑剧照 LazyRow + 短评/清单/长图三个入口按钮
  JdbStillsViewerDialog.kt  # 全屏多图剧照查看器（AppDialog + HorizontalPager）
  JdbLongPreviewDialog.kt   # 全屏三源长图查看器（AppDialog，含来源 Chip 切换）
  JdbReviewsSheet.kt        # 短评底部弹层（AppModalBottomSheet）
  JdbRelatedListsSheet.kt   # 相关清单底部弹层（AppModalBottomSheet）
  JdbDetailViewModel.kt     # 详情页 jdb 数据与弹层状态（按 video.id 隔离协程与缓存）
ui/components/jdb/        # 跨页面共享组件（详情页与「我的」页都会打开登录弹层，放这里避免反向依赖）
  JdbAccountSheet.kt        # 登录/账号状态底部弹层（含图形验证码）
  JdbImageLoader.kt         # 专用 Coil ImageLoader / ImageRequest 工厂（Chrome UA + 独立缓存配置）
```

- 设置/“我的”页（`ui/screens/profile/`）加 jdb 区块：登录（用户名/密码/图形验证码）、显示当前账号、退出登录、清除设备；可选“粘贴 token”调试入口。
- 设备注册时机：首次调用任一 jdb 接口前自动注册（`/api/v2/devices` 无需登录），把 `device_id`/`device_secret`/`server_time` 存 DataStore；`DeviceExpired` 时清空重注册。
- 签名实现注意：
  - 路径用 `HttpUrl.encodedPath`（本身从 `/` 开始；若路径不以 `/api/` 开头需按原逻辑截取，但我们自己的路径都是 `/api/...`）。
  - query 用 `HttpUrl.encodedQuery ?: ""`，与发送 URL 完全一致。
  - body 用实际发送的字节算 sha256；GET 用 `sha256("")`。
  - `ts` 秒；`nonce` 24 位；`X-JD-Key` 常量 `zgderkluz0`。
  - `device_secret` 直接按 ASCII 当 HMAC key，不要 hex 解码。
- 安全：token/device_secret 用 Keystore 加密存储或至少 DataStore 私有文件，禁止打印到日志；请求只走 HTTPS；图片域名可能是第三方 CDN（如 `tp.mllsh.com`），Coil 正常加载即可。

### 2.3 UI 落点建议（仅给大致方向，具体布局留给后续实现时发挥）

> **定位说明**：本节只提供**建议放置的区域和交互形态方向**，不是硬性 UI 规范。后续真正改 123 时，实施者可结合当时的界面效果、视觉一致性和实现成本自由调整入口样式、位置与组合方式。唯一需要遵守的是 `AGENTS.md` 的弹窗/应用锁硬性规范（见 2.4）。

#### 参考背景：123 详情页现在的结构（来自代码阅读，便于选址）

- **顶栏**：左侧返回、标题显示编号，右上角一个 `MoreVert` 下拉菜单（`AppDropdownMenu`），里面目前只有「在浏览器打开」「替换封面」两项（`DetailScreen.kt` 的 `TopAppBar` 区域）。
- **封面/播放器**：短按封面起播；非全屏时**长按封面已经会打开 `ZoomableCoverDialog` 看封面大图**（`DetailComponents.kt` 的 `combinedClickable` / `ZoomableCoverDialog` 调用处）。
- **正文 `DetailBody`**：从上到下大致是「标题 → 时长/观看等元信息 → 收藏/锁定/离线操作行（`DetailCacheActionRow`）→ 选集（多集才有）→ 简介 → 详情信息行 `infoRows` → 相关推荐 `RelatedSection`」。整体是一个纵向 `Column` 包在 `LazyColumn` 的单个 item 里，所以往正文里加东西时**内嵌横向列表比较省事，嵌纵向长列表要注意滚动冲突与高度约束**。

#### 各功能的大致落点建议（都可灵活调整）

| 功能 | 大致放哪（建议方向，非硬性） | 打开后的形态参考 |
| --- | --- | --- |
| **剧照** | 建议放在正文「详情信息 `infoRows`」附近（比如信息行下方、相关推荐上方），做一个轻量的「剧照 / 作品资料」小区域；里面可以直接放横滑缩略图条让人一进详情就看到图，也可以只放一个带数量的入口按钮（或先内嵌横滑、也可后续改成按钮，按实测版面效果定） | 点开进全屏多图查看器（`HorizontalPager` 左右滑 + 双指缩放 + 页码/关闭，组件用 `AppDialog`；具体交互细节可参考 8.4 节） |
| **短评** | 放在上面同一个「作品资料」小区域里作为次级入口按钮/胶囊之一；也有人喜欢放详情信息下方独立区块标题，均可 | `AppModalBottomSheet` 底部列表弹层，支持「最热/最新」切换和加载更多分页；纯只读，不做点赞等互动 |
| **相关清单** | 和短评并列放在该区域的入口按钮里（或合并进一个「更多资料」入口里，视按钮数量多少决定，避免一排塞太挤） | `AppModalBottomSheet` 底部列表弹层，展示清单名称、作品数、简介等；「点进清单看具体作品」首期没接接口，可以先只做列表展示或提供浏览器打开链接，避免做了假入口 |
| **三源长图预览** | 免登录就能用，作为剧照之外的补充预览，放在同一资料区域的入口按钮里（如「长图预览」），或和封面预览放一起都可以 | 全屏长图查看器（`AppDialog`），顶部几个来源按钮（`javfree`/`projectjav`/`javstore`）供切换；长图很高，默认按宽度铺满往下滚动看会比整张缩成细条更清楚 |
| **DMM 高清封面预览** | 偏封面工具属性，放 **顶栏 `MoreVert` 菜单**加一项「预览高清封面」比较顺手；或者挂在现有长按封面的 `ZoomableCoverDialog` 里加个「查找更高清」的小按钮也挺好，二选一或都做都行 | 复用/参照现有封面缩放弹层展示，只有确认比现有封面宽（>800px）才弹大图，否则轻提示即可；不保存、不替换主封面 |
| **jdb 登录与账号** | 主入口建议放「我的」页（`ProfileScreen`）设置分组里加一行（比如放「网络与高级」或数据相关分组下，看哪组语义更搭）；如果详情页里遇到需要登录的提示，也可以顺带提供「去登录」按钮直接唤起同一个登录弹层，省得用户专门跑设置页 | `AppModalBottomSheet` 登录弹层；里面放用户名、密码、图形验证码（弹层一打开就自动拉一张并提示 5 分钟内有效，支持点击换一张）和登录按钮。已登录时显示账号名和退出按钮 |

#### 几条软原则（供发挥时参考，不是强制模板）

- **别把入口全塞进顶栏菜单**：顶栏菜单适合放「高清封面」「浏览器打开」这类工具项；剧照这种图形化内容放在正文里直接能看到缩略图，通常比藏菜单里体验好（但如果后续想保持正文干净、先做按钮入口也完全可以）。
- **别挤占播放器封面的点击/长按**：封面上叠加悬浮小按钮容易误触起播，尽量用菜单或弹层内按钮。
- **按需请求、失败安静降级**：短评、相关清单、长图预览、高清封面这类非首屏必需的内容，建议**等用户点开了再去请求**；剧照可以考虑进详情页后稍微延迟一点在后台预取（也可以先做点击再加载，最简单）。第三方接口失败或没数据时隐藏对应内容或显示空态即可，不要影响 123 原本的播放和详情浏览。
- **切换作品时清理状态**：从相关推荐切到另一部作品时，记得关掉旧作品还开着的弹层、取消旧请求，避免数据串台。
- **保存按钮可留可不留**：原口径是“只预览不落地”，先不加保存按钮最省事；后续如果觉得用户有收藏好图需求，再加也不迟。

### 2.4 需要遵守的 123 仓库规范（来自 `C:/code/123_android/AGENTS.md`）

- 提交信息、Release 更新日志、Telegram 文案**必须简体中文**；对外文档统一用中性表述（`123` / `LTX`、创作者、编号等，不出现敏感词）。
- 新增弹窗/抽屉/菜单必须用 `ui/components/AppModalOverlays.kt` 的 `AppDialog` / `AppAlertDialog` / `AppModalBottomSheet` / `AppDropdownMenu` / `AppPopup`，禁止原生 `Dialog` / `ModalBottomSheet` / `AlertDialog`。
- 保持单 Activity 与 `AppLockGate`；新增独立媒体组件要读 `LocalAppLockState.current`。
- 文档按类型放 `docs/designs/<version>-<topic>/` 或 `docs/plans/<version>-<topic>/`，不要放 `docs/` 根目录；本文档开工时可移入 `docs/designs/jdb-readonly/`（已归档；目录名不带版本号，与既有 `docs/designs/guru/` 同理，待确定落地版本）。
- 改动需补单元测试（签名 canonical、body hash、信封解析、编号映射缓存等纯逻辑可单测），至少跑 `:app:testDebugUnitTest`；发版同步 `README.md` 与 `AppChangelog.kt`。
- 提交作者固定 `daweishimisi11 <360553218+daweishimisi11@users.noreply.github.com>`，只推 `origin`。

### 2.5 风险与边界

- 依赖 jdb 私有接口与签名：对方改接口/换 key 即失效；建议接口层隔离、失败时静默降级（不显示入口或显示空态），不影响 123 主流程。
- 不要接入 VIP / 广告 / 播放 `/play` / 遥测等接口；只读四项。
- UGC 内容（短评、清单）涉及隐私与合规，仅展示公开列表；不缓存到磁盘（或只内存缓存），不做用户画像。
- 频率：按页加载、加缓存（详情与编号映射），避免触发风控。
- 测试设备/测试 token 不要提交进仓库。

---

## 3. 与现有 jdb 补丁包的关系

- 本任务与 `jdb_patched_v1.9.44.21.apk`（去广告、去遥测、本地 VIP、`libsecurity.so` 校验绕过）无关；那套补丁只用于在手机上运行原 app。
- 123 接入只复用**协议知识**（签名、接口、字段），不依赖补丁后的 APK 或 `libsecurity.so`。

---

## 4. 立即可用的验证命令（给下一个对话）

```bash
# 1) 用上面的 Python 片段生成签名头后 curl（或直接 requests/OkHttp 实现）
# 2) 匿名可用接口（应返回 success:1）
curl -s "https://jdforrepam.com/api/v1/lists/related?movie_id=123456&page=1&limit=10" \
  -H "X-JD-Key: zgderkluz0" -H "X-JD-Device: <device_id>" \
  -H "X-JD-Ts: <ts>" -H "X-JD-Nonce: <nonce>" -H "X-JD-Sign: <sign>" -A "okhttp/4.12.0"

# 3) 需要登录的接口：加 -H "authorization: Bearer <token>"
curl -s "https://jdforrepam.com/api/v4/movies/<id>?from_rankings=false" \
  -H "X-JD-Key: zgderkluz0" -H "X-JD-Device: <device_id>" \
  -H "X-JD-Ts: <ts>" -H "X-JD-Nonce: <nonce>" -H "X-JD-Sign: <sign>" \
  -H "authorization: Bearer <token>" -A "okhttp/4.12.0"
```

> 注意：`curl` 默认 UA 可能被 Cloudflare 拦截（403 error code: 1010），请带 `-A "okhttp/4.12.0"` 或使用 OkHttp 默认 UA。

---

## 5. 关键地址索引（asm 证据）

| 内容 | 位置 |
| --- | --- |
| 签名入口 / canonical / hmac / nonce / now | `net/api_signer.dart`：`0xb73e6c` `_signRequest`、`0xb74490` `_canonical`、`0xb74184` `_hmac`、`0xb7462c` `_bodyHash`、`0xb746d0` `_nonce`、`0xb74818` `_now` |
| 设备注册 / 保存 / 时钟校正 | `net/api_signer.dart`：`0xb74a8c` `_register`、`0xb75624` `_saveDevice`、`0xb75788` `_updateClockOffset`、`0xb75948` `_nativeKeyId` |
| token 头 | `net/intercept.dart`：`0xb78680` 起 `AuthInterceptor.onRequest`（`"Bearer "` @ `0xb78708`，`"authorization"` @ `0xb78734`，`"accept-language"` @ `0xb787c8`） |
| 详情接口模板 | `net/http_api.dart`：`0x8e216c` `movie_info`（`/api/v4/movies/`），`home/presenter/movie_presenter.dart` `0x8e2018`（`from_rankings`） |
| 短评接口模板 | `net/http_api.dart`：`0x8f5030` `modify_comment`（`/api/v1/movies/{id}/reviews`）；`home/presenter/movie_comment_presenter.dart` `0x8f4e68`（`sort_by`/`page`/`limit`=48） |
| 相关清单 | `home/presenter/movie_related_list_presenter.dart`（`/api/v1/lists/related`，`movie_id`/`page`/`limit`） |
| 我的清单（登录） | `home/presenter/movie_lists_presenter.dart`（`/api/v1/lists/simple`） |
| 实体字段 | `home/models/movie_info_entity.dart`、`movie_entity.dart`（`PreviewImages`）、`movie_comment_entity.dart`、`movie_lists_entity.dart` |
| 剧照页/预告页 | `home/movie_preview_page.dart`、`movie_preview_all_page.dart`（`?imagejson=&code=&initpage=`）、`movie_trailer_page.dart` |
| 登录/验证码 | `mine/presenter/login_presenter.dart`（`/api/v1/sessions`）、`mine/widgets/captcha_field.dart`（`/api/v1/auth/captcha`） |

---

## 6. 2026-12-24 真实账号复测修订与新增（优先级高于上文旧结论）

> 本节与 `JHS_ENHANCE_JAVDB_ANALYSIS.md` 第 13~14 节基于真实账号实测（用户手动输入验证码登录成功），全程只读，未做任何互动修改；文档不记录账号密码/token。下文若与 1.4~1.5 冲突，以本节为准。

### 6.1 登录接口修订（已真实登录成功）

- **验证码**：`POST /api/v1/auth/captcha`（**不是 GET**；设备 v2 签名、空 body，body hash = `sha256("")`）→ `data = { captcha_type: "image", captcha_key, image, expires_in }`，`image` 为 **base64 GIF**（`R0lGOD...`），**`expires_in = 300` 秒**。
  - 过期与输错都返回同一 `action: "InvalidCaptcha"`；`captcha_key` 在有效期内允许多次提交（不会一次输错就作废）。
  - UI 要求：验证码图片可点击/按钮刷新；本地超过约 4 分钟自动刷新；`InvalidCaptcha` 时自动换新图但保留账号密码输入框；拿到图尽快让用户输入（本次曾因超过 5 分钟导致过期）。
- **登录**：`POST /api/v1/sessions`，设备 v2 签名，**`application/x-www-form-urlencoded` 实测可用**（手写 multipart boundary 曾报 `InvalidSignature`），**12 个必填字段**：
  `username, password, captcha_key, captcha, device_uuid, device_name, device_model, platform("android"), system_version(Build.VERSION.RELEASE), app_version("official"), app_version_number("1.9.44"), app_channel("official")`。
- **登录成功响应 `data`**：`{ token, user, banner_type, following_tags }`；`user` 含 `id/username/email/is_vip/...`。
  - `token` 为 116 字符 HS256 JWT，payload 只有 `{ id, username }`，**没有 `exp`** → 不要本地解析 exp 判断过期，依赖服务端 `JWTVerificationError` 清 token 重登。
- **安全**：不存密码；token/device_secret 用 Keystore 加密或私有 DataStore；不入日志；测试账号不写入文档/fixture；后续开发前 AI 应主动向用户索取临时测试账号并让用户辅助输验证码（流程见分析文档第 14 节）。

### 6.2 四项接口的真实响应与鉴权修订

| 项 | 真实结论（修正上文） |
| --- | --- |
| 鉴权 | **短评、相关清单用设备 v2 签名匿名即可**（需正确 hash id；带无效 Bearer 也不影响匿名访问）；`v4` 详情、`/api/v2/search`、`/magnets`、榜单需要登录 Bearer。123 默认做登录，但短评/清单保留匿名回退 |
| 编号 ↔ hash id | 登录后优先 `GET /api/v2/search`（v2 + Bearer）→ `data = { movies, current_page }`，`movies[].id` 是 hash id、`number` 是编号。普通编号搜 `SNIS229`（无连字符）也可命中，但必须按归一化 `number` 精确匹配；**FC2 不要搜 `FC2-PPV-...`（返回空），搜纯数字**，JavDB 的 `number` 是 `FC2-4025269`，匹配时按数字部分对齐。缓存映射。搜索/榜单列表项里的 `preview_images` 是空数组，剧照必须取详情 |
| 详情外层与字段 | `GET /api/v4/movies/{hash}?from_rankings=false` → **`data = { share_info, show_vip_banner, movie }`**（在 `data.movie`）。有用字段：`preview_images[{large_url,thumb_url}]`、`preview_video_url`、`has_preview_images`、`has_preview_video`、`score`、`watched_count`、`comments_count`、`reviews_count`、`duration`、`release_date`、`actors[{id,name,gender,avatar_url}]`、`tags`、`summary`，以及免费的 `relative_movies`/`actor_movies`（各约 9 条 `{id,number,thumb_url}`，可做相关推荐）。FC2 可能 `has_preview_video=false` 且 `preview_video_url=null` |
| 剧照 URL（大坑） | API 给的 `https://tp.mllsh.com/rhe951l4q/...` 图片**返回的是混淆字节，直接喂给 Coil/PIL 无法解码**。必须把前缀替换为 `web_image_prefix`（startup 实测为 `https://c0.jdbstatic.com/`），替换后 `/covers/`、`/samples/`、`/avatars/` 才是正常 JPEG。但 `thumb_url` 的 `/small_covers/` 在 `c0` 上 403 AccessDenied，**不要用归一化后的 `small_covers`**，卡片封面用归一化 `cover_url`，剧照缩略图用 `preview_images` 的 `thumb_url` |
| 图片 UA（大坑） | `c0.jdbstatic.com` 对 **`User-Agent: okhttp/4.12.0` 返回 403 Cloudflare**，对 `Dart/3.5 (dart:io)`（以及浏览器/Media3 UA）返回 200。**Coil 必须给 jdb 图片配独立 OkHttpClient/ImageLoader 并设 `User-Agent: Dart/3.5 (dart:io)`**，否则默认 OkHttp UA 全 403 |
| 预告 | `preview_video_url` 是**带签名参数（`sign`、`t`）的 HLS m3u8**（`.../preview/.../720p.m3u8?...`），不是裸 mp4：playlist 为 AES-128 HLS（`EXT-X-KEY` 指向 `h1.hnhr01.com/.../encryption.key`），分片是绝对 URL（`.../seg-N.ts?sign=...&t=...`）。实测 m3u8、key、分片不带 `Authorization`、用 Media3 UA 均 200 → **Media3 HLS 直接播放**（DataSource UA 建议 `Dart/3.5 (dart:io)`）。签名 URL 现取现播，过期重拉详情 |
| 短评 | `/api/v1/movies/{hash}/reviews?sort_by=hotly|recently&page=&limit=` → `data` 只有 `reviews`（**无 `has_more`**），`limit` 上限实测 **50**，用 `reviews.size < limit` 或空页判尾页。条目字段 `id,user_id,username,watched_count,status,status_title,score,content,likes_count,liked,created_at`（无 `movie`）。**`reviews_count` 不是短评条数**（如 `QNE0M` 为 149 但列表为 0；`comments_count` 更接近条数但也不完全准），入口不要硬挂 `reviews_count`。404 表示 hash id 错误，触发重查 id，不要重试 |
| 相关清单 | `related` 匿名/登录均可用，`limit` 上限 **50**；实测字段 `id,name,description(可空),movies_count,views_count,collections_count,is_default,share_info,created_at`（无 `has_more`，用 `lists.size < limit`） |

### 6.3 登录后可选新增数据源（已实测可用）

- **磁力** `GET /api/v1/movies/{hash}/magnets` → `data.magnets[]`：`hash, name, size(MB), files_count, hd, cnsub, created_at(YYYY-MM-DD), pikpak_url`。123 若加磁力列表，可借鉴 JHS-enhance 的日期/大小/文件数多键排序 + HD/4K/字幕/cnsub过滤（注意 `size` 单位 MB、用 `hd`/`cnsub` 布尔字段）。
- **榜单**：
  - Top250 `GET /api/v1/movies/top?start_rank=1&type=all|year|video_type&type_value=&ignore_watched=false&page=&limit=` → `data.{generated_at, movies, current_page}`，项含 `ranking`；**`has_cnsub` query 参数服务端不生效，要在客户端按 `item.has_cnsub` 过滤**（和脚本一致）。
  - 热播 `GET /api/v1/rankings/playback?period=daily|weekly|monthly&filter_by=high_score|all` → `data.movies` 一次 **60 条**（本地分页）。
  - FC2 榜 `GET /api/v1/rankings?period=...&type=3` → `data.movies` 60 条。
- **短评广场（可选）**：`GET /api/v1/reviews/discover?page=&limit=`（`data.reviews`）与 `GET /api/v1/reviews/ranking?page=&limit=`（`data.{reviews, has_more}`）带 token 可用；条目含嵌套 `movie`（`id/number/...`，无 `status`），所以 `Review` 模型里 `movie/status` 都要可空。
- **非 jdb 扩展（实时验证）**：
  - DMM 多画质预告 fallback：直接候选 cid（前缀小写+5位补零）抓 digitalapi 播放页解析 `const args` 的 `bitrates` 已验证可用；Affiliate 需 `hits=100` 且 `imageURL` 字段名注意；GraphQL 旧查询字段已过期需改 `{ id floor contentType }`。DMM 画质后缀需宽松匹配/看 `size` 文案。
  - **DMM 高清封面**：DMMRSC `cover` 有 `hd`（`https://awsimgsrc.dmm.co.jp/pics_dig/...pl.jpg`）和 `large`/`sd`（800px）；脚本的 `getCover` 取了 `cover.large`（800）漏掉了高清 `hd`。实测 `hd` 可达 **2184x1468**（加 `?f=webp` 为同尺寸 WebP），但部分作品（如 `MIDV-001/IPZZ-001`）最高只有 800px。建议 `DmmCoverResolver` 优先 `cover.hd`（直链，不缓存带 exp 的 proxy），用于详情大图/保存高清封面，按实际位图尺寸决定是否比现有封面更清晰。
  - Javxy 的脚本 token 实测已 401（`account_required`），不要接。DMMRSC 的 proxy 媒体 URL `exp` 仅约 3~5 分钟，现取现用。

---

## 7. 最终范围取舍（2026-12-24 用户拍板，优先于第 6 节推荐）

| 功能 | 最终决策 | 实施口径 |
| --- | --- | --- |
| **登录验证码** | **保留 P0；必须由用户手动输入验证码** | 登录强制需要图形验证码，**让真实用户手动输入**（不要依赖 OCR/AI 猜图反复试错，容易触发风控）。验证码 `expires_in=300` 秒：**弹层一打开就立即请求并展示验证码图片，明确提示“验证码 5 分钟内有效，请尽早输入”**，并提供“点击换一张”。 |
| 四项核心范围 | 首期保留：**登录态、编号→hash id、剧照、短评、相关清单** | 全部走官方 API（主路径），网页抓取只作 id 解析的兜底（或备用）。 |
| 短评“拿全部还是分页” | **接口本身是分页接口，但可以通过翻页拿全部** | 已实测：`limit` 上限 **50**，无 `has_more`；`ZY5eq` 用 `limit=50` 请求第 1 页 50 条、第 2 页 13 条即拿完全部 63 条；`sort_by=hotly`（按赞数降序）与 `recently`（按时间降序）均验证有效。**123 默认用每页 20 条的“加载更多”懒加载**（`size<limit` 或空页判尾页）；“一次性拿全部”仅作为可选的后台全量拉取（`limit=50` 串行翻页、页间约 400~500ms 限速，拉完再客户端分页），不做默认阻塞行为。入口角标不用 `reviews_count`。 |
| **预告（含 DMM 预告 fallback）** | **降优先级（P2/默认不做）** | 123 本身就能看正片，预告非刚需。首期详情页**不做预告入口**，也不用做 `DmmTrailerResolver`。如以后真要做，只需 v4 返回的 `preview_video_url`（AES-128 HLS）交 Media3 直接播即可，不需要自建 DMM 解析链。 |
| `relative_movies` / `actor_movies` 相关/同创作者作品区块 | **不做** | 123 详情页本身已有同片推荐，再加冗余。忽略这两个 v4 字段即可。 |
| 磁力 `/magnets` 与磁力排序过滤 | **不做** | 超出 123 播放器定位；首期不实现磁力模块与磁力榜单。 |
| 榜单（Top250 / 热播 / FC2） | **降优先级（P2 可选）** | 不进首期实施范围；如以后想做再按第 6.3 节参数（注意 `has_cnsub` 客户端过滤、playback 60 条本地分页）。 |

> **补充（2026-12-25）**：各功能在 123 界面上的大致落点建议见 **2.3 节（方向性建议，具体布局实现时可调整）**。上表「剧照」的免登录网页兜底（`javdb.com/v/{hash}` 直接出 `c0` 直链剧照）、多图查看器改进，以及参考油猴脚本三源单图预览新增的「长图预览」方案，统一见文末 **第 8 节**。

### 7.1 DMM 高清封面：只做“预览大图”按钮，不做保存/替换主封面（采纳用户思路）

**用户提议**：DMM 封面清晰度取决于片源（`ipzz00982pl.jpg` 实测 2184x1468，而 `midv00001` 只有 800x538），只有 800 就没必要展示；做一个按钮用来预览大图，不存下来。
**我的意见：非常赞成，比塞进封面替换流程更好。** 理由：
1. 123 已有 800px 封面体系（卡片上限 800px）与手动封面替换逻辑；DMM 封面混进主封面会引入横版/不同来源风格不一致与额外缓存维护成本。
2. “预览大图”是低耦合的一次性只读动作：看完即走，不污染 Room 的 `cover_mappings`/`manual_covers`，也不需要下载到相册。

**推荐实现（轻量、无第三方 token 优先）**：
- **入口建议**（方向性建议，后续可调整，详见 2.3 节）：可考虑放详情页右上角 `MoreVert` 下拉菜单（`AppDropdownMenu`）的「预览高清封面」菜单项，或在现有长按封面弹出的 `ZoomableCoverDialog` 里加一个「查找更高清」的入口；尽量避免在播放器封面上叠悬浮小按钮以免误触起播。
- **cid 解析**：先试零依赖直拼 `awsimgsrc` 地址：把编号前缀转小写 + 数字部分补足 5 位（如 `IPZZ-982 → ipzz00982`）拼
  `https://awsimgsrc.dmm.co.jp/pics_dig/digital/video/{cid}/{cid}pl.jpg`；失败或尺寸不达标时可选回退查 DMMRSC `/api/cover/{code}` 取 `cid` 和 **`cover.hd`**（不要取 `cover.large`）。排除 FC2/纯日期编号等 DMM 不支持的格式（可用脚本 `isEligibleDmmCoverCode` 的正则骨架，放宽其过宽的厂牌黑名单）。
- **是否展示**：把图片字节真正解码一次校验宽高（下载 JPEG 约 0.5~0.8MB）：
  - **宽度 > 800px**（如 2184px）才弹出全屏大图预览（复用/参照 123 现有 `ZoomableCoverDialog` 缩放组件，注意 DMM `awsimgsrc` 默认 UA 即可，只保留手势缩放/关闭，不加保存按钮）；
  - **只有 800px 或 404** → 弹轻量提示“该片源暂无更高分辨率封面”，不打开大图、不展示 800px 原图。
  - 结果（含“无高清”负结果）只放**内存会话缓存**，同一作品重复点不重复下载。
- **加载参数实测**：`awsimgsrc.dmm.co.jp` 直接 GET 普通 JPEG（不带 `?f=webp` 也行）在**默认 `okhttp` / `Coil` UA 下就是 200**（实测 `ipzz00982` 2184x1468，795KB），不需要像 `c0.jdbstatic.com` 那样特殊处理 UA 或 Referer。

---

## 8. 预览图与剧照增强：参考油猴脚本「JAV老司机-新」v4.1.0（2026-12-25 源码拆解 + 本机实时实测）

> 脚本来源：`https://sleazyfork.org/zh-CN/scripts/576375`（第三方脚本源码与临时拆解文件保留在本机逆向目录 `C:/code/REA/jdb/ref/sleazy/`，不随本仓库分发；实测脚本已收入本目录 [`jdb-fixtures/probe_preview_sources.py`](jdb-fixtures/probe_preview_sources.py)）。
> **一句话结论**：这个脚本里其实有**两套完全不同的“预览”机制**，不要混为一谈——
> 1. **「预览图」按钮（`mr` + `ku`）**：抓的是**第三方站的单张纵向拼接长条截图**（一张几 MB 的超长图），优点是**完全免登录、不依赖 jdb token**；适合在 123 里作为独立的「长图预览」入口或并入大图预览的来源 Tab。
> 2. **详情页「剧照」rail（`xn` + `Du`）**：本质是**多图样张（stills）列表 + 自建多图查看器**；它界面上写的「源站 / 老司机」切换**只是原生 lightbox 与脚本自建查看器之争，不是两个剧照数据源**，图片仍然来自当前页 DOM（JavDB 详情页的 `.preview-images .tile-item`）。
> 3. 顺带的大收获（本次实测新确认）：**JavDB 匿名网页详情页 `https://javdb.com/v/{hash}` 直接给出完整的 `c0.jdbstatic.com/samples/...` 剧照直链**（`_l_` 大图 + `_s_` 缩略图），与登录后 v4 API `preview_images` 归一化后的 URL **完全一致**！因此 123 的「剧照」即使**未登录或 token 失效**也能出图。

### 8.1 三源单图预览（`mr`）原逻辑与实测结果

脚本默认顺序：`thumb_source_order`（默认 `["javfree","projectjav","javstore"]`），可在设置里左右调序；依次串行尝试第一个返回非空的来源。`lookupCode` 会把 `FC2-PPV-123456` 转成纯数字 `123456` 再传给三个源。

| 来源 | 脚本抓取流程 | 实测产物（本机 2026-12-25） | UA / Referer 实测 | 实测坑点 |
| --- | --- | --- | --- | --- |
| **javfree** `javfree.me` | `GET https://javfree.me/search/{code}` → 找 `.entry-title > a` 编号匹配者进详情 → 校验编号 → 在 `p > img[src]` 里只挑 `-1080p.` 或 `-demosaic.`（FC2 纯数字时额外允许 `{num}_{i}.jpg`），优先级 `-1080p` > `-demosaic` > `_1` | `IPZZ-001` 命中 `https://cf.javfree.me/HLIC/IPZZ-001-demosaic.jpeg` = **1200×6848 WebP（约 782KB）拼接长图**。<br>详情页同时还有未匹配到的 `IPZZ-001-1.jpg`…`-12.jpg`（独立样图 800×534）和 `IPZZ-001.jpg`（封面 800×536） | 图片带默认 `okhttp/4.12.0` UA、**不带 Referer 即 200**；`.jpg` 扩展名实际返回 `image/webp`，Coil 原生可解码 | **漏选普通长图**：`SNIS-229` 详情里有 `SNIS-229.jpeg`（**1440×4040 WebP** 拼接长图，303KB）和 `-1.jpg`…`-10.jpg`，但因不以 `-1080p`/`-demosaic` 结尾，脚本返回 `null`。<br>**FC2 长图很大**：`FC2-PPV-5025035_1.jpeg`/`_2.jpeg` 实测 **1602×9156**（2.8~3.2MB），另有 `-1.jpg` 为 **1280×720** 高清独立样图（比 JavDB 的 800px 剧照更清晰！） |
| **projectjav** `projectjav.com` | `GET https://projectjav.com/?searchTerm={code}`（带桌面 Chrome UA + Accept/Accept-Language）→ 若未直接跳 `/movie/` 则从 `a[href*="/movie/"]` 选编号匹配项 → 详情页 `.col-md-12.thumbnail a[data-featherlight="image"]` 的 `href`（或 `img src` 去 query） | `IPZZ-001` → `https://images.projectjav.com/data/screenshots/133637.jpg` = **1224×5817 JPEG（约 1.12MB）拼接长图**。<br>FC2 用 `5025035` 或 `FC2-PPV-5025035` 搜，详情路径是 `/movie/ppv-5025035-239184`（注意 slug 是 `ppv-` 不是 `fc2-`） | 脚本加载图片时用 XHR `responseType:"blob"` 带 `Referer: https://projectjav.com/` + 桌面 Chrome UA，再 `URL.createObjectURL`。<br>**实测不加 Referer、甚至用默认 `okhttp/4.12.0` UA 也返回 200**（1.12MB 完整 JPEG）→ Android 上 Coil 直接加载即可，Referer 加上更保险（实测带 Referer 也 200） | 脚本挑图那行把详情页 URL `u` 也拼进了匹配文本：`isCodeMatched([N.outerHTML, closest.outerHTML, u].join(" "), e)`，导致 `u` 里含编号时**页面上所有候选永远“匹配”，实际只取 DOM 里第一个**（实测第一个恰好是主片长图，其余 25 个 `featherlight` 链接是相关推荐，**移植时必须限定主片区域 `.col-md-12.thumbnail` 且不要把详情 URL 拼进匹配条件**） |
| **javstore** `javstore.net` | `GET https://javstore.net/search?q={code}` → 筛 `javstore.net` 本域且路径以 `.html` 结尾或 `/数字-` 开头、末段去 `-` 后包含目标码的链接 → 逐个进详情校验编号 → 优先找文本含 `"CLICK HERE"` 的 `<a>` 的 `href`；找不到再找 `img[src*="_s.jpg"]` 并把 `_s.jpg` 换成 `_l.jpg` | 点进 `CLICK HERE` 的 `<a>` 的 `href` **本身就是 `_s.jpg` 长图直链**：`https://img.javstore.net/images/2023/03/10/ARCHIVE-SD-IPZZ-001_s.jpg` = **1024×2743 JPEG（约 960KB）**。<br>而 fallback 的 `_s.jpg`→`_l.jpg` **实测 404**！ | 图片本身在 `img.javstore.net`（纯 ASCII URL），**不带 Referer、`okhttp/4.12.0` UA 直接 200** | ① 详情页 URL 含日文（如 `...-セックスレス...html`），**绝不能把未编码详情 URL 塞进 HTTP `Referer` 头**（会触发非 Latin-1 编码异常，OkHttp 抛 `IllegalArgumentException`）；② 候选顺序拿到的是普通版，第 2~4 个候选才依次是 `reducing-mosaic`、破壊版、`6000kbps-fhd`；③ FC2 搜纯数字 `5025035` 时结果页前几条都是分类导航链接，匹配不到详情 |

#### 脚本共用的匹配与缓存逻辑（移植时要修正的地方）

- 原匹配：`normalizeForCompare = lowercase().replace(/[^a-z0-9]/g,"")`，然后做 **`includes` 子串匹配**（`isDetailMatched` 检查 URL + `<title>` + `h1/h2/h3/.entry-title/.movie-title/.post-title` + `body.textContent` 前 5000 字）。
  - **风险**：`IPZZ-1` 归一化成 `ipzz1` 会误配 `ipzz1234`；纯数字短码更容易误中页面其它数字。
  - **Android 改进**：从候选 href 的 slug 中提取编号 token（`字母+数字` 或纯数字），统一去 `-`/`_`、数字段去前导零（如 `ipzz-001` 与 `ipzz1` 都归一成 `ipzz:1`）后与目标**全等比较**；FC2 只比纯数字串相等。详情页二次校验同理。
- 原缓存：用 `sessionStorage`（`thumb_cache_v3_{code}` 存 JSON `{url, source}`，外加 javfree 单独的 `thumb_cache_v3_javfree_{code}` 缓存；javstore/projectjav 没写分源缓存），关闭浏览器标签页即清空。
  - **Android 建议**：只放**内存会话缓存**（`LruCache<String, PreviewHit>`，key 含 `code`），命中结果记录 `{ url, source }`，负结果（三源全空）只缓存 10 分钟防反复狂点重抓；不写 Room、不写 `cover_mappings`。每次打开查看器仍允许用户手动点来源按钮强制刷新该来源。

### 8.2 多图剧照（JavDB 样张）：免登录网页兜底实测

脚本在详情页收集 `:scope > a[href]`（内部有 `img[src]`）组成 `{url, title}` 列表。本次用 JavDB 匿名网页实测：

- **找 hash id（免登录兜底）**：`GET https://javdb.com/search?q={code}&f=all`（Chrome UA）→ 200，解析 `.video-title strong`，按去连字符大写全等匹配 `code`，取其祖先 `a` 的 `href` 得到 `/v/{hash}`。例如 `SNIS-229 → /v/QNE0M`，`IPZZ-001 → /v/J2q4px`（FC2 搜纯数字，JavDB `number` 显示 `FC2-...`，匹配时按数字部分对齐）。
- **取剧照（免登录）**：`GET https://javdb.com/v/{hash}` → 200，解析 `.preview-images .tile-item`：
  - `href` = `https://c0.jdbstatic.com/samples/qn/QNE0M_l_0.jpg`（**已经是 `c0` 直链，不是混淆域名**）
  - `img src` = `https://c0.jdbstatic.com/samples/qn/QNE0M_s_0.jpg`
  - 实测 `SNIS-229` 有 **10 张**，`IPZZ-001` 有 **12 张**；`_l_` 大图尺寸 **800×537 / 800×534**（78~115KB），`_s_` 缩略图 **120×90**。
  - 与登录后 v4 API `preview_images` 对比：fixture 里 `large_url = https://tp.mllsh.com/rhe951l4q/samples/qn/QNE0M_l_0.jpg`，把前缀换到 `c0.jdbstatic.com` 后**和网页版一字不差**。`_b_` / 无后缀更高清文件名在 `c0` 上实测不存在（返回非图片），所以 JavDB 剧照原生上限就是 800px 宽。
- **统一图片加载参数（再次实测确认）**：
  - `c0.jdbstatic.com` 的 `/samples/` 与 `/covers/` 对 `okhttp/4.12.0` UA 返回 **403 Cloudflare HTML**；对 **`Mozilla/5.0 (Linux; Android 13; ...) Chrome/120... Mobile Safari/537.36`** 和桌面 Chrome UA 均 **200 JPEG**。
  - 因此建议 jdb 剧照 + 三源预览共用一个**专用 Coil `ImageLoader`**（`okhttpClient` 拦截器统一加桌面或 Android Chrome `User-Agent`），**不要**走 `CoverCacheManager.buildHighResImageRequest(...)`（它会套用 123 标准封面 URL 改写规则，可能破坏 `c0` 路径，且默认 UA 不对）。

### 8.3 给 123 的整合设计（对齐第 7 节已拍板范围，不重做预告/磁力）

#### A. 「剧照」升级：登录 API 主路径 + 双免登录兜底（P0，强烈推荐）

数据源优先级：
1. 已登录且 v4 详情成功 → `preview_images`：`_l_` 作为查看器大图、`_s_` 作为缩略图，统一把 `https://tp.mllsh.com/rhe951l4q/`（或任意 `http(s)://<host>/...` 路径）映射为 `https://c0.jdbstatic.com/<原路径>`，并剔除路径里多余的 `/rhe951l4q/` 前缀段（规则：只保留 `samples/...` 起始的子路径）。**注意 `thumb_url` 若在 `small_covers/` 下才 403，`preview_images` 的 `thumb_url` 是 `samples/..._s_` 正常可用**。
2. 未登录 / token 失效（`JWTVerificationError`）/ v4 返回 `has_preview_images=false` 时 → **JavDB 匿名网页详情页兜底**（`javdb.com/v/{hash}` 的 `c0` 直链，免 token）。
3. 若网页兜底也为空且编号非 FC2，可选再降级 javfree 详情页的**独立样图序列** `https://cf.javfree.me/HLIC/{CODE}-{1..N}.jpg`（用 HEAD 或前 3 张存在性探测到断号为止，或直接并发拉详情 HTML 里 `p > img[src]` 收集符合 `^{CODE}-\d+\.(jpg|jpeg|png)$` 的全部 URL，按序号排序——无需发 N 次探测请求，从详情 HTML 一次拿全最稳；实测 800×534 WebP，Coil 直接显示，质量与 JavDB `_l_` 相当甚至更好）。**只作为剧照兜底，不阻塞主路径**。

> 这样改后，即便用户懒得登录 jdb，只要 hash id 能解析（匿名网页搜索兜底），「剧照」功能依然可用；登录只是提升接口稳定性与顺带拿 `comments`/`lists` 鉴权便利。

#### B. 新增「长图预览」入口：把脚本三源预览图搬进来（P1，可选但体验差异化明显）

定位：它不是多图剧照，而是**一张超长拼接预览截图**（一眼滑完整部作品的高亮镜头，部分源还有 `-demosaic` demosaic 拼接版本）。和 7.1 的「DMM 高清封面预览」高度互补：

- **入口建议**（方向性建议，具体形式后续可调整）：可放在正文「剧照 / 作品资料」区域里作为「长图预览」入口按钮，点开一个独立的长图查看器（`AppDialog`），查看器顶部带三个来源按钮（`javfree`/`projectjav`/`javstore`）供手动切换与重试即可。
- **三源并发 vs 串行**：脚本默认串行按顺序试（javfree → projectjav → javstore），WebView/油猴跨域慢；Android OkHttp 里建议：
  - 默认按 `javfree → projectjav → javstore` **串行短超时尝试**（每源总预算 8~10s，javfree 选图规则放宽见下），命中即停；
  - 查看器顶部常驻三个来源 Chip（`javfree` / `projectjav` / `javstore`）+ 圆点色标，用户点哪个就单独拉哪个；点击切换时**取消上一个未完成的请求协程，并用单调递增 requestId 丢弃迟到响应**（照抄脚本 `++l !== current` 的防串图思路）。
- **javfree 选图规则修正版**（在原脚本基础上补漏）：
  - 从详情 HTML `p > img[src]` 收集所有含目标归一化编号的图片 URL；
  - 长图优先级：`-1080p.` > `-demosaic.` > 精确 `{CODE}.jpeg`（补上 `SNIS-229.jpeg` 这种普通版拼接长图）> FC2 的 `{num}_1.jpeg`（排除体积超大的 `_2` 变体，避免一次拉 3.2MB，若用户要看第二版可放次级选项）；
  - 若上述长图都没有，**不返回 null**，改为返回收集到的独立样图列表 `{CODE}-{1..N}.jpg` 并走「多图查看器」展示（保证 javfree 命中率接近 100%）。
- **projectjav 修正版**：只在详情页主片容器 `.col-md-12.thumbnail` 范围内找 `a[data-featherlight="image"]` 的第一个（不要把 `detailUrl` 拼进 `isCodeMatched`）；若主容器外再嵌套了多个 `.thumbnail`，取第一个非空且 `href` 非空的即可。图片请求可附带 `Referer: https://projectjav.com/`，失败时去掉 Referer 重试一次（实测两者均 200）。
- **javstore 修正版**：
  - 候选过滤排除路径含 `/search`、`/tag`、`/category` 的链接，要求 href slug 提取出的编号 token 与目标**精确相等**（不要纯 `includes`）；
  - 依次尝试前 3 个候选详情页，优先取 `"CLICK HERE"` 链接的 `href`（它本身就是 `_s.jpg` 长图直链，**不要替换成 `_l.jpg`**）；
  - 若没匹配到 `"CLICK HERE"`，也不要盲目 `_l.jpg` 替换，改用 `img[src*="_s.jpg"]` 原图或放弃该候选；
  - Referer 只用固定 ASCII 常量 `https://javstore.net/`（或不带 Referer）。

### 8.4 查看器交互规格：提炼脚本 `ku` + `xn`/`Du`，映射到 123 Compose

123 已有 `app/src/main/java/com/av123/video/ui/components/ZoomableCoverDialog.kt`（已用合规的 `AppDialog` 实现双指 1x–4x 缩放、双击放大/还原、放大后单指拖拽，单图封面场景）。参考脚本后建议如下：

1. **多图剧照查看器（新建 `JdbStillsViewerDialog`，放在 `ui/screens/detail/jdb/`）**：
   - 外层必须用 `AppDialog`（`properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)`），禁止直接调原生 `Dialog`（遵守 `AGENTS.md` 应用锁规范）。
   - 主体用 `HorizontalPager(state = rememberPagerState(pageCount = { images.size }, initialPage = initialIndex))`，**`userScrollEnabled = currentScale <= 1f`**（放大后禁掉 pager 滑动，让位给拖拽平移，避免手势打架）。
   - 缩放/平移手势：把 `ZoomableCoverDialog` 里的 `detectTransformGestures` + `detectTapGestures` 变换与边界 clamp 逻辑抽成内部可复用 Modifier/State（或同文件私有函数，避免大改公共组件），支持 1x–4x、双击切换、切页时重置 `scale=1f, offset=Offset.Zero`。注意 `ZoomableCoverDialog` 现有行为是「未放大时单击即关闭」，而多图浏览容易误触——建议**多图查看器单击切换工具栏显隐，双击落放大，点右上角 X / 系统返回键 / 背景空白处关闭**（比脚本单击切换缩放也更符合手机习惯）。
   - 顶部浮层：`{index+1} / {images.size}` 计数 + 关闭按钮；底部（可选）横滑缩略图条 `LazyRow`（用 `_s_` 120×90 小图，内存占用极小）或左右两个圆形切换按钮。
   - **相邻预取**：参考脚本 `B(z[(idx±1)%N])`，在 `LaunchedEffect(pagerState.currentPage)` 里对前后各 1 页调用 `previewImageLoader.prefetch(ImageRequest.Builder(context).data(url).build())`（用**同一个带 Chrome UA 的专用 `ImageLoader`** 预取，缓存才能命中）。
   - **横滑缩略图 rail（可选增强）**：若以后做详情页内嵌剧照横滑条（若 2.3 节实现时选的是按钮入口，此条可作为后续增强参考），脚本 rail 的两个细节可借鉴：左右箭头每次滚 `72%` 可视宽度并**到头循环回绕**；内嵌 rail 首位塞「预告 tile」的做法**不要学**（第 7 节已定预告不做）。
   - 平板/键鼠适配（可选）：滚轮切换带 **150ms 冷却**、`ctrlKey` 按下或缩放态忽略；物理键盘左右方向键翻页、`Esc` 关闭（脚本 `Du.key`/`Du.wheel` 原参数）。
2. **单张长图预览查看器（「长图预览」专用，直接增强复用 `ZoomableCoverDialog` 或新建姊妹组件）**：
   - 三源拼接长图高宽比高达 **1:5.7 ~ 1:6.3**（如 1200×6848、1602×9156），若默认「适应全图」整张缩在屏幕里会缩成一条细带。
   - **建议默认按宽度铺满（`ContentScale.FillWidth`）+ 初始 `scale = 1f` 从头往下垂直滑动查看**，提供「适应宽度 / 适应全图」切换按钮和最大 **5x~6x** 双指缩放（`ZoomableCoverDialog` 固定 4x 对 9156px 长图放大后字会偏小，所以长图单独做一个姊妹 Composable 更干净，不改动 7.1 高清封面在用的公共组件）。长图查看器内只保留：来源 Chip 组（`javfree`/`projectjav`/`javstore`）、适应宽度切换、浏览器打开原图按钮、关闭按钮——**不加保存相册按钮**（延续 7.1“只预览不保存”的口径）。
   - **大图内存红线**：1602×9156 ARGB_8888 解码全尺寸约需 **58MB** 堆内存。必须用 Coil `AsyncImage`（自动按 `Modifier.fillMaxSize()` 布局尺寸采样解码），**禁止**用 `ImageBitmap`/`BitmapFactory` 手动 decode 完整原始字节再缩放显示；如果未来做自定义 Subsampling 分块解码再放开更高倍数。
3. **内存缓存**：三源解析结果 `LruCache`（上限 100 条，含 URL 与 source，负结果带 `cachedAt` 10 分钟 TTL）；图片字节本身交给 Coil 默认磁盘缓存（第三方预览长图会占磁盘，可给这个专用 `ImageLoader` 配独立的 `diskCache` 目录或沿用 Coil 默认策略，不进 `CoverCacheManager` 的封面缓存账本，以免污染 123 封面缓存统计）。

### 8.5 实施优先级建议（供下次在 `C:/code/123_android` 开工时参考）

| 优先级 | 内容 | 理由 |
| --- | --- | --- |
| **P0** | ① 专用 Coil `ImageLoader`（Android Chrome UA）加载所有 `c0.jdbstatic.com` 图；② 「剧照」增加匿名网页 `javdb.com/v/{hash}` 免登录兜底（URL 直接就是 `c0` 直链）；③ 多图剧照查看器改为 `AppDialog` + `HorizontalPager`（`userScrollEnabled = scale<=1f`、计数器、相邻预取、双指缩放） | 直接补齐登录态缺失时的剧照短板，并把多图体验做到位；改动局限在 `data/jdb/` 与 `ui/screens/detail/jdb/` 新文件，不动 123 原有站点解析 |
| **P1** | 「作品资料」区域（剧照缩略图或入口按钮，加短评/相关清单/长图预览等次级入口）与长图预览查看器：三源按序抓取 + 来源切换 + 默认按宽度铺满垂直看长图；javfree 无长图时降级独立样图多图模式。接入短评/相关清单弹层与登录弹层 | 完全免登录长图与 DMM 高清封面互补。具体 UI 摆法参考 2.3 节方向即可，留给实现时灵活调整 |
| **不做 / P2** | 预告 tile 混进剧照列表、`fc2cmadb`/`adult.contents.fc2.com` FC2 补剧照链、脚本旧的 javxy token | 第 7 节已定预告不做；FC2 补剧照源实测不稳（`5025035` 在 fc2cmadb 无 `samples` 字段、fc2 官方页 404）；javxy 接口已 401 |
