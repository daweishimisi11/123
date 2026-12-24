# jdb 只读接入与预览样本（脱敏）说明

本目录样本用于解析器单元测试与离线联调，均**不含登录 token、测试设备 `device_secret`、密码或真实用户资料**。背景与设计见上级目录：

- [jdb-readonly-design.md](../jdb-readonly-design.md)：最终设计定稿（含第 6 节真实账号复测修订、第 7 节范围取舍、第 8 节预览图/剧照增强）。
- [jdb-script-references.md](../jdb-script-references.md)：参考脚本实现对比与实时接口验证记录。

## 文件清单

| 文件 | 来源与脱敏处理 | 用途 |
| --- | --- | --- |
| `v4-movie-detail.json` | 登录后 `GET /api/v4/movies/{hash}?from_rankings=false` 真实响应脱敏版。`title`/`origin_title`/`summary`/`series_name`/`maker_name`/`publisher_name` 已替换为占位文本，`actors[].name` 替换为 `创作者N`，`tags[].name` 替换为 `标签N`；**接口字段结构、`id`（hash id）、`number`（编号）与 `preview_images` 路径原样保留** | 验证外层 `data.movie` 信封解析、`preview_images[{large_url,thumb_url}]` 字段解析、`tp.mllsh.com/...` → `c0.jdbstatic.com` 前缀归一化逻辑 |
| `web-stills-sample.html` | 匿名网页 `https://javdb.com/v/QNE0M` 响应中的 `.tile-images.preview-images` 容器片段（10 个 `a.tile-item`，未保留页面其它文案）。`href` 已是 `https://c0.jdbstatic.com/samples/..._l_0.jpg`，`img src` 为 `_s_` 缩略图；`data-caption`/`alt` 已替换为中性占位文本。容器内首个子节点为非剧照的 `a.preview-video-container`（指向 `/login`），正好用于测试过滤 | 用 Jsoup 离线单测免登录剧照兜底解析器：提取 `a.tile-item[href]`（或校验 `href` 是图片后缀并排除非 `tile-item` 子节点）的大图与 `img[src]` 缩略图，断言 10 张且域名为 `c0` |
| `preview-probe-results.json` | 2026-12-25 三源预览长图与 JavDB 匿名剧照的实测尺寸/字节数/格式/状态码摘要（仅保留 ASCII 图片 URL 与测量结果） | 核对选图优先级、预期尺寸阈值与回归对照 |
| `probe_preview_sources.py` | 三源预览图与 JavDB 匿名剧照探测脚本（Python 3，`requests` + `beautifulsoup4` + `Pillow`，**无凭据**）。运行后在同目录生成 `preview-probe-results.local.json`（本地复测产物，勿提交） | 后续若第三方页面改版，快速重跑核对选择器与图片 Referer/UA 要求 |

## 单元测试提示

- `v4-movie-detail.json` 里 `preview_images[].large_url` 为 `https://tp.mllsh.com/rhe951l4q/samples/qn/...`，归一化规则：截取 `/samples/`（或 `/covers/`、`/avatars/`）起始的子路径拼到 `https://c0.jdbstatic.com/`；若路径含多段前缀目录，从 `/samples/` 截起即可。
- `web-stills-sample.html` 离线解析即可，不要在单元测试中访问外网。
- Coil 加载 `c0.jdbstatic.com` 时 `User-Agent` 必须为非 `okhttp` UA（建议 Android Chrome UA），否则服务端返回 403。
