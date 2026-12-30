# v3.0.0-glass Batch 6：Batch 5 vs Batch 1 复测与 Haze 2.3 单变量实验报告

- **测量日期**：2026-12-30
- **代码基线**：`release/v2.4.5-glass` @ `d7bdccc`（对比 Batch 1 基线 `1ea9776`）
- **被测包**：`com.av123.video.glass.benchmark`（`1.2.0-benchmark`，`isDebuggable = false`，R8 混淆与资源压缩开启）
  - APK 体积：Batch 1 `9,584,586 B`（`9.14 MiB`）→ Batch 5 **`9,518,986 B`（`9.08 MiB`，`-64.1 KiB`）**
- **采集脚本**：[scripts/glass-gfx-bench.ps1](../../../scripts/glass-gfx-bench.ps1)
- **组件收口草案**：[GlassSurfaces.kt 收口草案](../../designs/v3.0.0-glass-batch6/glass-surfaces-consolidation.md)

> **实验边界声明**：本批所有 Haze 2.3 单变量 A/B 改动及 `STANDARD` 排查改动均仅在本地临时编译 `benchmark` 包实测，**每次测量后已立即 `git checkout -- <file>` 回滚**；本报告提交时仓库**零业务代码改动**。

---

## 1. 测试环境与可比性说明

| 项目 | Batch 1 基线（`1ea9776`） | Batch 5 复测与实验（`d7bdccc`） |
| --- | --- | --- |
| 设备与系统 | OnePlus `PKG110`（`SM8650`），Android 15（SDK 35） | 同左 |
| 屏幕与刷新率 | `1264×2780`，`560 dpi`，`120.0 Hz` | 同左 |
| 主题与站点 | 深色模式（`uimode night yes`）、`SLIDE`、默认 `123` | 同左 |
| 电量与温度 | `42–43%` / `25.8–28.3°C` | `51–53%` / **`30.3–33.0°C`**（偏高约 `4.5–5.0°C`） |
| 采样口径 | `verify` 与 `speed` 各 3 轮轮换顺序，取各轮中位数 | 同左（`verify` R3 补采 `ULTRA`/`NONE` 合并，剔除 R1 1 次异常 0 帧的 `NONE home_scroll`） |

- **冷启动（`am start -W`，`TotalTime`）**：
  - `speed` AOT（3 次）：`241 / 240 / 238 ms`，中位数 **`240 ms`**（对比 Batch 1 `313 ms`，**`-73 ms` / `-23.3%`**）。
  - `verify`（2 次复启）：`222 / 218 ms`（注：Batch 1 的 `950 ms` 为首次全新安装无文件缓存冷启，本次为覆盖安装热缓存复启，不做直接百分比换算）。

---

## 2. Batch 1 vs Batch 5 同口径三档对比

### 2.1 `status=speed`（全量 AOT，3 轮中位数）

| 场景 | 档位 | Batch 1 Janky% / p50 / p95 / gpu50-95 | Batch 5 Janky% / p50 / p95 / gpu50-95 | SlowUI / SlowDraw | Missed Vsync | 变化解读 |
| --- | --- | ---: | ---: | ---: | ---: | --- |
| `home_scroll` | ULTRA | 1.79% / 12 / 16 / 7-10 ms | **1.43%** / 13 / 17 / **6-9 ms** | 1/5 → **1/4** | 0 → 0 | Janky **-0.36 pp**，GPU 降 1 ms |
| `home_scroll` | STANDARD | 1.81% / 13 / 17 / 8-9 ms | 1.83% / 15 / 18 / 8-10 ms | 1/5 → 2/5 | 0 → 0 | 持平（仍 `gpu50=8 > ULTRA 6`） |
| `home_scroll` | NONE | 1.43% / 8 / 13 / 4-10 ms | 1.43% / 9 / 13 / 4-10 ms | 1/4 → 1/4 | 0 → 0 | 持平 |
| `site_swipe` | ULTRA | 5.47% / 12 / **29** / 7-12 ms | **2.96%** / 14 / **18** / 7-**9** ms | **11/14 → 3/11** | 0 → 0 | **Batch 3 最大收益**：p95 **-11 ms**、SlowUI **-73%**（帧数 256→369 亦增大分母） |
| `site_swipe` | STANDARD | 5.41% / 13 / **26** / 7-11 ms | **2.97%** / 14 / **18** / 7-**9** ms | **11/14 → 3/11** | 0 → 0 | 同步显著改善 |
| `site_swipe` | NONE | 3.94% / 8 / **18** / 3-8 ms | **1.86%** / 8 / **12** / 4-7 ms | **10/10 → 3/7** | 0 → 0 | UI 线程底噪大幅下降 |
| `chrome_interact` | ULTRA | 6.30% / 14 / 40 / 7-15 ms | 7.95% / 14 / 44 / **6-14 ms** | 24/30 → 28/37 | 8 → 13 | **GPU 降 1 ms**，但 UI/Draw 波动上扬（温升 +5°C 及交互重排需继续观察） |
| `chrome_interact` | STANDARD | 6.86% / 16 / 38 / 9-14 ms | **6.02%** / **15** / 44 / **8-13 ms** | 27/33 → **23/28** | 7 → 11 | Janky **-0.84 pp**，GPU 降 1 ms |
| `chrome_interact` | NONE | 5.79% / 12 / 21 / 7-10 ms | **4.25%** / 12 / 28 / **6-9 ms** | **26/25 → 18/16** | 2 → 4 | 非玻璃底噪明显下降（-1.54 pp） |
| `combined` | ULTRA | 3.30% / 13 / 27 / 7-11 ms | 4.08% / 13 / 32 / **6**-12 ms | 13/19 → 15/22 | 4 → 5 | 稳态 `p50=13 ms`/`gpu50=6 ms` 优异，长尾受温升及 `chrome_interact` 带动略升 |
| `combined` | STANDARD | 3.32% / 15 / 27 / 8-12 ms | 4.22% / 15 / 31 / 9-12 ms | 12/18 → 15/22 | 5 → 3 | 与 ULTRA 趋势一致 |
| `combined` | NONE | 2.91% / 12 / 17 / 5-10 ms | **2.17%** / **9** / 17 / **4-8 ms** | **14/11 → 9/11** | 1 → 1 | **综合底噪下降 -0.74 pp / p50 -3 ms** |

### 2.2 `status=verify`（未预编译态，3 轮中位数）

| 场景 | 档位 | Batch 1 Janky% / p50 / p95 / gpu50-95 | Batch 5 Janky% / p50 / p95 / gpu50-95 | 备注 |
| --- | --- | ---: | ---: | --- |
| `home_scroll` | ULTRA | 1.81% / 13 / 18 / 7-9 ms | **1.44%** / 13 / **17** / **6-9 ms** | 优于基线 |
| `home_scroll` | STANDARD | 2.56% / 16 / 20 / 9-12 ms | **1.82%** / **15** / **17** / **8-11 ms** | 优于基线 |
| `home_scroll` | NONE | 1.08% / 9 / 13 / 4-10 ms | 1.81% / 8 / 12.5 / 4-7.5 ms | `n=2`（剔除 R1 异常 0 帧） |
| `site_swipe` | ULTRA | 5.26% / 14 / 30 / 7-11 ms | **2.18%** / **13** / **24** / **6-10 ms** | SlowUI `10 → 7` |
| `site_swipe` | STANDARD | 5.18% / 14 / 27 / 7-10 ms | **4.74%** / 14 / 27 / **6-10 ms** | 略优 |
| `site_swipe` | NONE | 4.38% / 10 / 20 / 3-7 ms | **3.49%** / **9** / **18** / 3-8 ms | 略优 |
| `chrome_interact` | ULTRA | 6.69% / 15 / 40 / 7-15 ms | 6.85% / 15 / 42 / 7-15 ms | 基本持平 |
| `chrome_interact` | STANDARD | 6.42% / 15 / 42 / 8-13 ms | **6.03%** / 15 / **40** / 8-13 ms | 略优 |
| `chrome_interact` | NONE | 4.19% / 12 / 26 / 6-9 ms | **3.54%** / 12 / 26 / 6-9 ms | 略优 |
| `combined` | ULTRA | 3.66% / 13 / 29 / 7-11 ms | 4.04% / 13 / 34 / **6-11 ms** | `gpu50` 优 1 ms，p95 受温升影响 |
| `combined` | STANDARD | 3.45% / 15 / 29 / 8-11 ms | 3.58% / 15 / 29 / 9-12 ms | 持平 |
| `combined` | NONE | 2.89% / 10 / 18 / 5-9 ms | 3.24% / 10 / 18 / **4-8 ms** | 持平 |

**Batch 1 → Batch 5 阶段结论**：
- **`site_swipe`（Batch 3）收益最突出**：`speed` 下 `SlowUI` 从 `11` 骤降至 `3`（`-73%`），`ULTRA` p95 `29 → 18 ms`；
- **`NONE` 底噪全面下降**：`combined` `2.91% → 2.17%`、`chrome_interact` `5.79% → 4.25%`、`site_swipe` `3.94% → 1.86%`；
- **GPU 稳态中位耗时普遍降 1 ms**（`ULTRA` `home_scroll`、`chrome_interact`、`combined` `gpu50` 全部 `7 → 6 ms`）；
- **`chrome_interact` 仍是唯一主要热点**：`ULTRA` p95 `40–44 ms`、`Missed Vsync` `11–13`，主因仍是切 Tab + 搜索/频道页转场与浮层同帧录制，后续若要深挖建议抓 Perfetto 帧轨迹（而非削弱 `ULTRA` 参数）。

---

## 3. `STANDARD` `p50` 高于 `ULTRA` 现象核查

### 3.1 现象确认为纯 GPU 稳态差异
无论 Batch 1 还是 Batch 5、无论 `verify` 还是 `speed`、`STANDARD` 的 `gpu50` **稳定比 `ULTRA` 高 `+2~3 ms`**（例如 Batch 5 `speed` 三轮 `combined` **全部**为 `ULTRA 6 / 6 / 6 ms` vs `STANDARD 9 / 9 / 9 ms`，零波动；轮换顺序排除了温升偏差）。

### 3.2 字节码与单变量 A/B 排查

1. **字节码排查**：
   - `BlurInputScalePolicyKt.resolveBlurInputScale` 仅取决于 `HazePerformanceMode`，与档位无关；
   - `SemanticBlurPlan.NATIVE_BLUR_RADIUS_THRESHOLD_PX = 4.0f px`，故 `10.dp` 与 `14.dp` 均走原生宽模糊路径；
   - 发现 `GlassStyles.kt` 的 `STANDARD` 分支未显式覆盖 `GlassStyle.regular` 基座中的 `chromaMultiplier`（继承 `1.5f`，`ULTRA` 显式设为 `1.06f`）与 `ambientResponse`（继承 `0.15f`，`ULTRA` 为 `0.28f`），且 `STANDARD` 使用 `backgroundColor.alpha = 0.58f`（`ULTRA` 为 `0.42f`）、`FloatingGlassHeader` 使用 `blurRadius = 7.dp`（`ULTRA` 为 `10.dp`）。
2. **单变量 A/B 实测（`speed`，2 轮中位数，测完即回滚）**：

| 实验 | 唯一改动 | `home_scroll` `p50` / `gpu50` / Janky | `combined` `p50` / `gpu50` / Janky | 结论 |
| --- | --- | ---: | ---: | --- |
| 基线 `ULTRA` | 无 | `13 ms` / `6 ms` / 1.43% | `13 ms` / `6 ms` / 4.08% | — |
| 基线 `STANDARD` | 无 | `15 ms` / `8 ms` / 1.83% | `15 ms` / `9 ms` / 4.22% | `gpu50` **+2~3 ms** |
| **Exp S1** | `STANDARD` `PILL/BUTTON_BLUR` `10.dp → 14.dp` | `14.5 ms` / `8 ms` / 2.20% | `15 ms` / **`8 ms`** / **3.02%** | 仅 `combined` 降 1 ms，**未消除主差值** |
| **Exp S2** | `STANDARD` `pillStyle` `contentNormalBlend` `0f → 0.28f` | `15 ms` / `8 ms` / 1.99% | `15 ms` / `8.5 ms` / 4.08% | **完全无变化，排除** |

**核查结论**：已排除 `blurRadius (10 vs 14dp)`、`contentNormalBlend (0 vs 0.28f)` 及 `BlurInputScalePolicy` / `NATIVE_BLUR_RADIUS_THRESHOLD_PX`。残余 `+2 ms` 的 `gpu50` 差异更可能来自 `GlassStyles.kt` 中 `STANDARD` **未覆盖基座的 `chromaMultiplier = 1.5f` / `ambientResponse = 0.15f`**，或 `Adreno 750` 对不同 alpha/shader 常量组合的着色器特化路径。建议后续若有需求，优先显式补齐 `STANDARD` 的 `chromaMultiplier` 并在真机上做单变量核验（严禁削弱 `ULTRA` 参数）。

---

## 4. Haze 2.3 单变量 A/B 基准实验（`ULTRA` / `speed`）

### 4.1 帧率与兼容性对比表

| 实验项 | 改动范围 | `home_scroll` Janky / p95 / gpu50-95 | `site_swipe` Janky / p95 / gpu50-95 | `chrome_interact` Janky / p95 / gpu50-95 | `combined` Janky / p95 / gpu50-95 | 结论 |
| --- | --- | ---: | ---: | ---: | ---: | --- |
| **Control**（`KeepLastFrame` + `Never` + `Sources`） | 无 | 1.43% / 17 / 6-9 ms | 2.96% / 18 / 7-9 ms | 7.95% / 44 / 6-14 ms | 4.08% / 32 / 6-12 ms | 正式基线 |
| **Exp A** `ClearWhenUnavailable` | `InWindowOverlayHost` + `FloatingGlassHeader` + `FloatingGlassDock` | — | — | **6.73%** / 44 / 7-15 ms | 4.12% / **29.5** / 7-11 ms | 无崩溃/无闪烁，性能中性偏稳，适合锁屏/隐私边界按需采用 |
| **Exp B** `HazeInputSharing.Auto` | `VideoHubNavigation` + `HomeScreen` + `ChannelsScreen` + `InWindowOverlayHost` 根源 | 2.55% / 18.5 / 7-**11** ms | 3.65% / 18.5 / 7-9.5 ms | **6.11%**\* / **40** / 6-14 ms | 4.06% / **30** / 6-13 ms | 滑动略增耗（`gpu95 +2 ms`）；多消费者 `chrome_interact` 似有收益，但样本需复核，暂不默认启用 |
| **Exp C** `isPlatformBackdropEnabled` + `HazeInput.Backdrop` | `MainActivity` + `InWindowOverlayHost` + `FloatingGlassHeader` | — | — | 7.66% / 44 / 7-14 ms | 3.67% / 30.5 / 6-11 ms | Android 15（SDK 35）无 `RenderNode.setBackdropRenderEffect`，无警告无崩溃，**纯回退 `Sources`**，当前无收益 |

> \* `Exp B` `chrome_interact` Run 1 出现点击偏差（仅 304 帧），上表取帧数正常的 Run 2（491 帧）；`Exp A`/`C` 无异常帧，取 2 轮中位数。全部实验 `logcat -b crash` 均为 0 崩溃，`Exp C` 无 Haze/Backdrop 日志报错。

### 4.2 `dumpsys meminfo` 内存对比（`Control` vs `Exp A` vs `Exp B`，单位 KB）

| 场景阶段 | 指标 | Control (`KeepLastFrame` + `Never`) | Exp A (`ClearWhenUnavailable`) | Exp B (`HazeInputSharing.Auto`) |
| --- | --- | ---: | ---: | ---: |
| 首页稳态 | `Graphics` (`Gfx dev`) | `5,656` | `5,912`（`+256`） | `4,636`（`-1,020`） |
| 首页稳态 | `Native Heap` | `63,432` | `63,544` | `62,372` |
| 首页稳态 | `TOTAL PSS` | `197,798` | `186,997` | `184,585` |
| 个人→首页→搜索后 | `Graphics` (`Gfx dev`) | `8,464` | `8,028`（`-436`） | `6,824`（`-1,640`） |
| 个人→首页→搜索后 | `TOTAL PSS` | `212,744` | `173,930` | `203,116` |
| 退至后台 3s 后 | `Graphics` (`Gfx dev`) | `6,908` | **`6,416`（`-492`）** | `5,264`（`-1,644`） |
| 退至后台 3s 后 | `TOTAL PSS` | `159,163` | `154,045` | `143,291` |

**`HazeInputSharing.Auto` 内存说明（客观披露）**：
- 在 OnePlus `PKG110` 上，`dumpsys meminfo` 的 `Graphics` 项（仅输出 `Gfx dev`，未单独拆分 `EGL mtrack`/`GL mtrack`）**未观测到文档提示的 `+25~33 MiB` 暴涨**；
- 可能原因：① 实际共享缓存分配落在 `Gfx dev` 统计口径之外的 `GraphicBuffer` / `dma-buf` 驱动池；② 首页/搜索当前并存的多个 `hazeSource` 未全部满足 Haze `Auto` 的共享激活阈值（`isActive`: 同源消费者 `>= 2`）。因此**不能仅凭 `Gfx dev` 认定 `Auto` 零内存开销**，后续若考虑开启需补做 Perfetto / `dumpsys gpu` / `dma-buf` 实测。

### 4.3 纯 API 核验项汇总（交互态与无障碍）

详见 [GlassSurfaces.kt 收口草案第 4–5 节](../../designs/v3.0.0-glass-batch6/glass-surfaces-consolidation.md)：
- **`GlassStyle` 交互态（`pressed` / `hovered` / `focused` + `interactionSource`）**：Haze `2.3.0` 已完整实现 `GlassInteractionController`；适合接入 `AppGlassPill` / 顶栏按钮 / 筛选胶囊（注意与 `elasticPress()` 互斥，避免双重缩放），**不适合**叠用于已有自定义果冻透镜物理动画的 `SiteSwitcherPill` 与 `FloatingGlassDock`。
- **`GlassAccessibilitySettings` / `LocalGlassAccessibilitySettings`**：经 `javap` 核验 `GlassRenderParamsKt.withAccessibility`：
  - `reduceTransparency = true` **不会回退实色**，反而将模糊半径 **`× 1.5f`**（上限 `256px`）并清零折射；
  - `increaseContrast` / `showBorders = true` 会强制抬高 **`specularIntensity >= 0.58f`** 与 **`edgeShadow.alpha >= 0.32f`**，**会重新触发深色 OLED 四点高光白弧与双重阴影**！
  - 故继续以 `LocalLiquidGlassMode.NONE` 作为减弱透明真源，不要直接透传系统高对比度给 Haze 默认 `withAccessibility`。
- **`Navigation 3` 与 `ANIMATOR_DURATION_SCALE`**：暂维持锁定 `navigation-compose:2.9.8` 与低优先级备忘（详见草案第 5 节）。

---

## 5. 收尾与环境状态确认

- 真机 `b67bb66c` 已恢复浅色模式（`Night mode: no`）与 `ULTRA` 档，清理 `/sdcard/glass_bench_ui.xml` 与 `/sdcard/debug_b.xml`；
- 独立包 `com.av123.video.glass.benchmark` 末次实验为 `Exp C` 测试包（日常 `com.av123.video` / `com.av123.video.glass` 未受影响）；
- 仓库 `git diff` 确认**零业务代码改动残留**。
- 原始 CSV 与 `gfxinfo` 文本保存于本机会话临时目录（`$env:TEMP\glass-gfx-bench-b6`），未提交至仓库以保持精简。
