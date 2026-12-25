# Guru Media3 真机播放栈验证（2026-12-25 晚）

> 验证环境：USB 连接的 Android 真机，保持当前日常代理状态（未切换 Wi-Fi / 移动数据）。
> 验证范围：仅做最精简的 Media3 播放栈验证（起播 + Range Seek），不重复桌面端已测的页面抓取与防盗链矩阵。
> 脱敏声明：本文件不含真实公网 IP、`kt_acctoken` / `v-acctoken` 值、文件 token、`key=` 或完整签名 URL；仅保留域名形态、状态码、耗时、协议族与布尔值。

## 验证方法

- 从首页 Most Recent 动态选取 2 部不同影片：第 4 条常规 `d*` 源的 `720p`，第 1 条命中裸域的 `480p`。
- 使用真机 Media3 `DefaultHttpDataSource`（`setAllowCrossProtocolRedirects(true)`），携带站点 `kt_acctoken` 及同源 `Referer` / `Origin` 请求头；原样跟随 302，不拆解重写 `Location`。
- 首段请求 `Range: bytes=0-65535`；Seek 请求 `Range: bytes=1048576-1114111`；若返回 `200` 全量流则最多读取 64 KiB 后立即关闭（本次未遇到）。
- 若返回 `403` 仅记录响应体前 40 字节并停止，不循环重试（本次未遇到）。

## 结果

| 样本（详情页源） | 请求 | 首跳 / Media3 最终域名 | 状态码 | Server / Content-Type | `ftyp` | 首字节耗时 / 总耗时 | 协议族 |
|---|---|---|---|---|---|---|---|
| 常规 `d*` 720p（Most Recent 第 4 条） | `Range: bytes=0-65535` | 首跳 302 `d*.fpvcdn.com` → 最终 `d*.fpvcdn.com` | **206** | `Angie` / `video/mp4` | true | 5230.7 ms / 5929.2 ms（open 5209.7 ms） | IPv4（`kt_acctoken`=IPv4，`ip_eq=true`） |
| 常规 `d*` 720p（同上） | Seek `Range: bytes=1048576-1114111` | 最终 `d*.fpvcdn.com` | **206** | `Angie` / `video/mp4` | — | 4810.7 ms / 5832.9 ms（open 4806.6 ms） | IPv4 |
| 裸域 480p（Most Recent 第 1 条） | `Range: bytes=0-65535` | 首跳 302 `fpvcdn.com` → 最终 `ip*.ahcdn.com` | **206** | `nginx/1.22.0` / `video/mp4` | true | 12595.6 ms / 15432.0 ms（open 12591.2 ms） | IPv4（`kt_acctoken`=IPv4，`ip_eq=true`） |
| 裸域 480p（同上） | Seek `Range: bytes=1048576-1114111` | 最终 `ip*.ahcdn.com` | **206** | `nginx/1.22.0` / `video/mp4` | — | 8931.9 ms / 12106.4 ms（open 8929.3 ms） | IPv4 |

> 说明：每段均只读满 64 KiB 后关闭，未遇到 `200` 全量流；首页 Most Recent 第 1–3 条的 `720p` / `480p` 均落裸域，第 4 条 `720p` 落 `d*`。页面抓取阶段遇到 1 次代理连接超时（第 2 条详情页），有限重试后成功；耗时含当前代理链路延迟，绝对值偏高。

## 结论

1. 常规 `d*` 720p 在真机 Media3 下可正常起播与 Seek：首段及 1 MiB 偏移 Range 均返回 `206`、`video/mp4`，首段含 `ftyp`，Seek 仍走 `d*.fpvcdn.com`。
2. 裸域 `fpvcdn.com` 在当前真机代理（IPv4 出口）下走通：Media3 自动跟随 `fpvcdn.com → ip*.ahcdn.com`，首段与 Seek 均 `206` 且首段含 `ftyp`，未出现 `403 'Wrong IP'`。
3. `DefaultHttpDataSource` 跨域跟随 302 无异常，请求头转发正常；`HostAllowlist` 不参与 Media3 内部重定向，但后续若由 WebView 抓流、缓存、下载或校验直接接触最终地址，则需放行裸域 `fpvcdn.com` 与 `*.ahcdn.com`（仅 `*.fpvcdn.com` 不覆盖这两类域名）。

## 清理确认

- 临时探针 APK 已卸载，临时工程与测试文件已删除。
- 本次未修改业务代码与既有文档、未提交 git；仓库仅新增本报告文件。
