# v3.0.0-glass 液态玻璃 Benchmark 帧率基线报告

- **测量日期**：2026-12-30
- **代码基线**：`release/v2.4.5-glass` @ `1ea9776`（基于 tag `v3.0.0-glass` / `e7375e95`，未修改任何业务 UI 或 Haze 光学参数）
- **被测包**：`com.av123.video.glass.benchmark`（`versionName = 1.2.0-benchmark`，`versionCode = 2`，`isDebuggable = false`，R8 混淆与资源压缩开启，APK 大小 `9,584,586 B` ≈ `9.14 MiB`，默认关闭防截屏）
- **采集脚本**：[scripts/glass-gfx-bench.ps1](../../../scripts/glass-gfx-bench.ps1)（已纳入仓库供 Batch 3–6 复用）

---

## 1. 测试环境与实验控制

| 项目 | 记录值 |
| --- | --- |
| 设备型号 | OnePlus `PKG110`（`OP5D2BL1`，`SM8650` / `pineapple`） |
| 系统版本 | Android 15（SDK 35） |
| 屏幕与刷新率 | `1264×2780`，`560 dpi`，`120.0 Hz`（`mActiveSfDisplayMode` 120Hz，cmd panel） |
| 主题与动效 | 深色模式（`uimode night yes`）、选项卡动画 `SLIDE`、默认站点 `123` |
| 电量与温度 | `verify` 组：`42%` / `25.8–27.4°C`；`speed` 组：`42–43%` / `27.3–28.3°C`（全程充电插线） |
| 常驻状态 | 结束时已恢复浅色模式（`Night mode: no`）与 `ULTRA` 档；`logcat -b crash` 无崩溃记录 |
| 采样与聚合 | 每组编译态跑 **3 轮**，轮换三档顺序以抵消温升/时序偏差（R1 `U→S→N`，R2 `N→S→U`，R3 `S→U→N`），共 **72 次有效采样**（0 缺失、0 剔除）；下表取 **各轮指标中位数** 并附 `min–max` 波动范围（非合并帧池分位数） |

> 口径说明：`dumpsys gfxinfo` 的 `Janky frames` 为 FrameTimeline 统计（非 legacy），`p50/p90/p95/p99` 为 UI+RenderThread 帧完成耗时，GPU 着色耗时另列 `gpu50/gpu95`。本次 `combined` 脚本包含「3 次首页长滑 + 搜索页开合 + 首页↔我的往返」，与历史 debug 脚本（「弹窗开合 + 3 次长滑 + 首页↔我的往返」）存在小幅负载差异，跨版本对比仅用于剥离 debug JIT 干扰并判断量级变化。

---

## 2. 三档实测结果（Non-debuggable Benchmark 包）

### 2.1 `status=verify`（`adb install` 初始未编译态，模拟无 Profile 预编译的首次侧载）

| 场景 | 档位 | 总帧数 | Janky%（min–max） | p50 | p90 | p95 | p99 | gpu50 / gpu95 | SlowUI / SlowDraw | Missed Vsync |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `home_scroll`（首页长滑） | ULTRA | 273 | **1.81%**（1.48–1.83%） | 13 ms | 16 ms | 18 ms | 22 ms | 7 / 9 ms | 1 / 5 | 0 |
| `home_scroll`（首页长滑） | STANDARD | 273 | **2.56%**（2.17–2.99%） | 16 ms | 17 ms | 20 ms | 27 ms | 9 / 12 ms | 2 / 7 | 0 |
| `home_scroll`（首页长滑） | NONE | 279 | **1.08%**（1.07–1.43%） | 9 ms | 13 ms | 13 ms | 15 ms | 4 / 10 ms | 2 / 3 | 0 |
| `site_swipe`（横向切站） | ULTRA | 255 | **5.26%**（2.34–5.49%） | 14 ms | 20 ms | 30 ms | 48 ms | 7 / 11 ms | 10 / 13 | 0 |
| `site_swipe`（横向切站） | STANDARD | 253 | **5.18%**（5.14–5.47%） | 14 ms | 19 ms | 27 ms | 48 ms | 7 / 10 ms | 12 / 13 | 0 |
| `site_swipe`（横向切站） | NONE | 253 | **4.38%**（3.95–5.47%） | 10 ms | 13 ms | 20 ms | 57 ms | 3 / 7 ms | 10 / 11 | 0 |
| `chrome_interact`（顶/底栏+切 Tab+搜索/频道） | ULTRA | 478 | **6.69%**（6.44–6.92%） | 15 ms | 31 ms | 40 ms | 57 ms | 7 / 15 ms | 26 / 32 | 11 |
| `chrome_interact`（顶/底栏+切 Tab+搜索/频道） | STANDARD | 476 | **6.42%**（6.30–7.35%） | 15 ms | 31 ms | 42 ms | 61 ms | 8 / 13 ms | 26 / 31 | 11 |
| `chrome_interact`（顶/底栏+切 Tab+搜索/频道） | NONE | 501 | **4.19%**（3.59–4.43%） | 12 ms | 19 ms | 26 ms | 53 ms | 6 / 9 ms | 16 / 18 | 4 |
| `combined`（综合脚本） | ULTRA | 547 | **3.66%**（3.46–4.24%） | 13 ms | 23 ms | 29 ms | 48 ms | 7 / 11 ms | 13 / 19 | 4 |
| `combined`（综合脚本） | STANDARD | 550 | **3.45%**（3.27–3.47%） | 15 ms | 21 ms | 29 ms | 42 ms | 8 / 11 ms | 10 / 18 | 2 |
| `combined`（综合脚本） | NONE | 552 | **2.89%**（2.72–3.26%） | 10 ms | 17 ms | 18 ms | 27 ms | 5 / 9 ms | 14 / 12 | 1 |

### 2.2 `status=speed`（`cmd package compile -m speed -f` 全量 AOT 对照组）

| 场景 | 档位 | 总帧数 | Janky%（min–max） | p50 | p90 | p95 | p99 | gpu50 / gpu95 | SlowUI / SlowDraw | Missed Vsync |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `home_scroll`（首页长滑） | ULTRA | 278 | **1.79%**（1.44–1.82%） | 12 ms | 15 ms | 16 ms | 25 ms | 7 / 10 ms | 1 / 5 | 0 |
| `home_scroll`（首页长滑） | STANDARD | 276 | **1.81%**（1.79–2.20%） | 13 ms | 16 ms | 17 ms | 24 ms | 8 / 9 ms | 1 / 5 | 0 |
| `home_scroll`（首页长滑） | NONE | 279 | **1.43%**（1.43–1.44%） | 8 ms | 13 ms | 13 ms | 14 ms | 4 / 10 ms | 1 / 4 | 0 |
| `site_swipe`（横向切站） | ULTRA | 256 | **5.47%**（5.43–5.51%） | 12 ms | 18 ms | 29 ms | 48 ms | 7 / 12 ms | 11 / 14 | 0 |
| `site_swipe`（横向切站） | STANDARD | 256 | **5.41%**（4.84–5.47%） | 13 ms | 17 ms | 26 ms | 44 ms | 7 / 11 ms | 11 / 14 | 0 |
| `site_swipe`（横向切站） | NONE | 254 | **3.94%**（3.89–4.35%） | 8 ms | 12 ms | 18 ms | 46 ms | 3 / 8 ms | 10 / 10 | 0 |
| `chrome_interact`（顶/底栏+切 Tab+搜索/频道） | ULTRA | 476 | **6.30%**（5.88–7.14%） | 14 ms | 28 ms | 40 ms | 61 ms | 7 / 15 ms | 24 / 30 | 8 |
| `chrome_interact`（顶/底栏+切 Tab+搜索/频道） | STANDARD | 478 | **6.86%**（5.86–6.99%） | 16 ms | 30 ms | 38 ms | 61 ms | 9 / 14 ms | 27 / 33 | 7 |
| `chrome_interact`（顶/底栏+切 Tab+搜索/频道） | NONE | 486 | **5.79%**（5.71–6.17%） | 12 ms | 18 ms | 21 ms | 48 ms | 7 / 10 ms | 26 / 25 | 2 |
| `combined`（综合脚本） | ULTRA | 546 | **3.30%**（3.28–3.85%） | 13 ms | 20 ms | 27 ms | 48 ms | 7 / 11 ms | 13 / 19 | 4 |
| `combined`（综合脚本） | STANDARD | 546 | **3.32%**（3.09–3.48%） | 15 ms | 21 ms | 27 ms | 42 ms | 8 / 12 ms | 12 / 18 | 5 |
| `combined`（综合脚本） | NONE | 546 | **2.91%**（2.56–4.07%） | 12 ms | 13 ms | 17 ms | 27 ms | 5 / 10 ms | 14 / 11 | 1 |

### 2.3 冷启动对比（`am start -W`，`TotalTime`）

| 编译态 | 实测值 | 中位数 |
| --- | --- | ---: |
| `verify`（首次安装未编译，单次） | `950 ms` | **950 ms** |
| `speed`（全量 AOT，3 次） | `330 / 313 / 281 ms` | **313 ms**（约 **-67%**） |

---

## 3. 与原 Debug 数据的对比（剥离 JIT 干扰）

| 档位 | 原 Debug 独立复核 | Benchmark `verify` (`combined`) | Benchmark `speed` (`combined`) | 相对 Debug 变化 |
| --- | --- | --- | --- | --- |
| **ULTRA** | 11.76% / p50 16 ms / p95 44 ms | **3.66%** / p50 13 ms / p95 29 ms | **3.30%** / p50 13 ms / p95 27 ms | Janky **-8.10 ~ -8.46 pp**，p95 **-15 ~ -17 ms** |
| **STANDARD** | 8.38% / p50 17 ms / p95 42 ms | **3.45%** / p50 15 ms / p95 29 ms | **3.32%** / p50 15 ms / p95 27 ms | Janky **-4.93 ~ -5.06 pp**，p95 **-13 ~ -15 ms** |
| **NONE** | 6.1% / p95 27 ms | **2.89%** / p50 10 ms / p95 18 ms | **2.91%** / p50 12 ms / p95 17 ms | Janky **-3.2 pp**，p95 **-9 ~ -10 ms** |

**核心发现**：
1. 此前 debug 包下「`ULTRA` 11.76% Janky / p95 44ms」中，**约 70% 的掉帧与约 15ms 的 p95 耗时来自 `isDebuggable = true` 与 JIT 锁竞争**。在真实 non-debuggable 优化包上，`combined` 综合场景已稳定降至 **3.3–3.7% Janky / p95 27–29 ms**，`home_scroll` 首页长滑更是低至 **1.8% Janky / p95 16–18 ms / 0 Missed Vsync**。
2. **观察到 `STANDARD` 档 `p50` 轻微慢于 `ULTRA` 档**（`verify` 的 `home_scroll`：`STANDARD` 16ms / 2.56% vs `ULTRA` 13ms / 1.81%；`speed` 后 `home_scroll` 基本抹平至 13ms vs 12ms，但 `combined` p50 仍为 15ms vs 13ms，`chrome_interact` p50 仍为 16ms vs 14ms）。该现象在历史 debug 数据中亦曾出现（17ms vs 16ms），建议在 Batch 5/6 对 `contentNormalBlend`（`0f` vs `0.28f`）与 `backgroundColor` alpha 差异做单变量 A/B 核查（严禁削弱 `ULTRA` 参数）。

---

## 4. `NONE` 自身底噪与 `ULTRA - NONE` 净差值分析

| 场景 | `verify`: NONE | `verify`: `ULTRA - NONE` | `speed`: NONE | `speed`: `ULTRA - NONE` | 瓶颈归因 |
| --- | --- | --- | --- | --- | --- |
| `home_scroll` | 1.08% / p95 13 ms | +0.73 pp / **+5 ms p95** / +0 miss | 1.43% / p95 13 ms | +0.36 pp / **+3 ms p95** / +0 miss | 极流畅，无需优先动刀 |
| `site_swipe` | 4.38% / p95 20 ms | +0.88 pp / **+10 ms p95** / +0 miss | 3.94% / p95 18 ms | +1.53 pp / **+11 ms p95** / +0 miss | **UI 线程为主**：三档 `SlowUI` 均约 10–12（含 `NONE`） |
| `chrome_interact` | 4.19% / p95 26 ms | **+2.50 pp / +14 ms p95 / +7 miss** | 5.79% / p95 21 ms | +0.51 pp / **+19 ms p95 / +6 miss** | **最大热点**：非玻璃底噪高且玻璃叠加开销最大（`gpu95` +5–6 ms） |
| `combined` | 2.89% / p95 18 ms | +0.77 pp / +11 ms p95 / +3 miss | 2.91% / p95 17 ms | +0.39 pp / +10 ms p95 / +3 miss | 综合已达标（p95 ≤ 30 ms，Janky ≤ 6%） |

---

## 5. `androidx.profileinstaller` 与 Baseline Profile 评估结论

### 5.1 构建产物事实核查
通过 `:app:dependencyInsight` 与解压 `app-benchmark.apk` 确认：
- 仓库虽未在 `gradle/libs.versions.toml` 显式声明 `androidx.profileinstaller`，但 **`androidx.profileinstaller:1.4.0` 已被传递依赖打入 APK**（来源包括 `androidx.activity:1.13.0`、`androidx.compose.ui:1.13.0`、`androidx.lifecycle:2.11.0`、`androidx.navigation:2.9.8` 等）；
- APK 内已包含由三方库合并生成的 `assets/dexopt/baseline.prof`（`14,502 B`）与 `assets/dexopt/baseline.profm`（`1,717 B`），构建时亦已执行 `:app:mergeBenchmarkArtProfile` / `:app:compileBenchmarkArtProfile`；
- 当前缺失的是 **应用自有关键路径的 `baseline-prof.txt`**（首页、切站、Tab 切换、搜索、频道页热路径）。

### 5.2 收益评估与实施建议（本批不修改正式构建）
- **冷启动收益极高**：`verify` 首次启动 `950 ms` → `speed` AOT 中位数 `313 ms`（缩短约 67%）；
- **稳态帧率收益有限但稳定**：对比 `verify` 与 `speed`，`home_scroll` p95 降 `2–3 ms`、`combined` p95 降 `2 ms`、`chrome_interact` Missed Vsync 降 `3–4` 次，对 `ULTRA - NONE` 光学渲染差值基本无影响；
- **建议**：无需为“引入 `profileinstaller`”单独改动构建；建议在 **Batch 5 完成后（界面层级与导航稳定期）** 再接入 `androidx.baselineprofile` 插件生成应用自有 Baseline Profile，避免后续重构导致 Profile 快速陈旧。

---

## 6. 对 Batch 3 / Batch 4 的优化优先级建议

结合「`NONE` 底噪」与「`ULTRA - NONE` 净差值」，无需削弱 `ULTRA` 光学参数，建议按以下 ROI 顺序推进：

1. **最高优先级（`chrome_interact`，p95 40 ms / `ULTRA - NONE` +14~19 ms / Missed Vsync 8–11）**：
   - **Batch 2**：优先修复 `SearchScreen` 源内自采样与联想面板 `hazeGlass` 叠高不透明度底色、`Style`/`HazeSourceSelection` 缓存（直接影响搜索页开关与浮层成本）；
   - **Batch 4**：`ChannelScreen` 单顶栏化（消除双 `FloatingGlassHeader` 同帧模糊）、`AppBottomBar` 平滑形变、隐藏 Tab 降耗（消除常驻页后台 `measure`/shimmer），以及复核 `InWindowOverlayHost` / `VideoHubNavigation` 源范围。
2. **次高优先级（`site_swipe`，Janky 5.3–5.5% / p95 29–30 ms，`SlowUI` 在 `NONE` 档亦达 10–11）**：
   - **Batch 3**：`HomeScreen` / `ChannelsScreen` 改为 `selectionFractionProvider: () -> Float`，并将 `SiteSwitcherPill` 的 `Animatable` 读取后移到布局/绘制/图层阶段、`LaunchedEffect` 改用 `snapshotFlow`，重点削减 UI 线程开销。
3. **低优先级（`home_scroll`，Janky 1.8% / p95 16–18 ms / 0 Missed Vsync）**：
   - 首页长滑在真实 non-debuggable 包上已接近满分流畅，轮播指示点下沉（Batch 3）作为低成本收尾即可；暂不建议为长滑做激进的列表/卡片重构或任何光学降级。
4. **后续待核查**：Batch 5/6 复测时顺带用单变量 A/B 排查 `STANDARD` 在部分场景 `p50` 高于 `ULTRA` 的原因（`contentNormalBlend = 0f` vs `0.28f` 及 `tint`/`alpha` 差异）。

---

## 7. 复测命令与原始证据说明

```powershell
# 复用本批脚本（可在 Batch 3/4/5 后同条件回归对比）
.\scripts\glass-gfx-bench.ps1 `
    -Serial <device_serial> `
    -Package com.av123.video.glass.benchmark `
    -Modes ULTRA,STANDARD,NONE `
    -Scenarios home_scroll,site_swipe,chrome_interact,combined `
    -Runs 3 `
    -Label <tag> `
    -SwitchToDark `
    -RestoreTheme
```

- 本次 72 组原始 `dumpsys gfxinfo` 文本与 `results_verify.csv` / `results_speed.csv` 生成于会话临时目录，未提交至仓库以保持仓库精简；关键汇总数据已完整固化于本报告第 2–4 节。
- **未覆盖项**：本次仅在深色 `SLIDE` + `123` 站点测量；浅色模式、`FADE` 动画、关注二级页双源嵌套与下载页进度条未纳入本批矩阵，建议在 Batch 4/5 按需用同一脚本扩展场景复测。
