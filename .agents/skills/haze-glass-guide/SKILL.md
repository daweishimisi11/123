---
name: haze-glass-guide
description: >-
  Project-specific guide for Haze 2.3.0 liquid glass UI in this Android Jetpack
  Compose repo. Use when adding, modifying, reviewing, or debugging hazeGlass,
  hazeBlur, hazeSource, hazeGlassContainer, GlassStyle, GlassStyles,
  FloatingGlassHeader, FloatingGlassDock, SiteSwitcherPill, AppModalOverlays,
  InWindowOverlayHost, glass shapes/shadows/tints, dark-mode OLED artifacts, or
  liquid-glass frame drops. Do not use for non-UI data/network/parser tasks or
  ordinary Compose layouts without Haze surfaces.
---

# Haze 2.3.0 液态玻璃开发与评审规范

本规范提炼自 [AGENTS.md](../../../AGENTS.md) 与 [液态玻璃排查报告](../../../docs/audits/v2.4.5-glass-liquid-glass-audit/glass-performance-and-visual-audit.md)，旨在改动 Haze 相关 UI 前统一写法、避免重复返工。

## 1. 环境基线与硬性边界

- **依赖版本**：Haze `2.3.0`（`haze` / `haze-blur` / `haze-glass` / `haze-glass-material3`），最低要求 `compileSdk 37.1`（已在 `app/build.gradle.kts` 配置）。
- **档位语义**：通过 `LocalLiquidGlassMode` 读取 `ULTRA` / `STANDARD` / `NONE`；`NONE` 必须回退到纯实色无折射/无模糊兜底样式（`solidFallbackStyle`）。**未经用户确认，不得默认削弱 `ULTRA` 档光学观感参数**。
- **渲染与弹窗安全边界**：
  - 播放器与预览弹窗保持 `texture_view`，禁止改回带 `zOrderOnTop` 的 `SurfaceView`。
  - 业务浮层统一走 `AppModalOverlays.kt`（`AppDialog` / `AppAlertDialog` / `AppModalBottomSheet` / `AppDropdownMenu` / `AppPopup`）与 `InWindowOverlayHost` 同窗口共享 `LocalOverlayHazeState`；禁止裸调 Material/Compose 原生弹窗（`AppLockGate.kt` 锁屏窗口除外）。
  - 独立媒体组件须联动 `LocalAppLockState`。

## 2. 样式单一真源与 API 契约

- **统一走 `ui/theme/GlassStyles.kt`**：优先复用现有样式工厂，禁止在业务页面散落手写 `HazeBlurStyle(...)`、`GlassStyle.clear`、`blurRadius` 或随意写 0.14–0.92 透明度魔数：
  - `pillStyle` / `switcherPillStyle`（Regular：底栏胶囊 / 选站胶囊）
  - `buttonStyle` / `tintedGlassStyle`（Regular：顶栏按钮 / 染色玻璃控件）
  - `lensStyle` / `lensContentStyle`（Clear：抬起液态透镜；仅透镜使用 Clear）
  - `menuStyle` / `alertStyle` / `bannerStyle`（Regular：菜单 / 弹窗与抽屉 / 横幅提示）
  - 新增/调整常量集中放入 `GlassStyleTokens`（注意避免 `buttonStyle` 绕开 `BUTTON_BLUR_*` 硬编码数值，也避免新增无人调用的死样式如当前零调用的 `bannerStyle`）。
- **Style 缓存与 identity 比较**：
  - Haze 的 `GlassStyle` 与 `HazeBlurStyle` 均按 **identity** 比较；每次组合新建会触发表面替换，**必须 `remember` 或提升**。
  - 若在 `remember` 外调用 `@Composable` 扩展 `GlassStyle.regular/clear.material3(...)` 并作为 key，需先确认 `2.3.0` 字节码内部已缓存；高风险热点可直接用 `remember { GlassStyle { ... } }`。
- **参数取值与深色 OLED 防伪影**：
  - `whitePoint` 与 `contrast` 均为 **`-1f..1f`** 有符号偏移（`0f` 为中性）；`edgeOutline.topAndBottomStrength` 为 **`0f..1f`**。
  - `HazeProgressive.verticalGradient` 在 `2.3.0` 已无 `preferPerformance` 参数。
  - 深色 OLED 下，静止态玻璃样式必须显式清零 `edgeOutline(Color.Transparent, 0.dp, 0f)`、`rimHighlight(0f, 0.dp, 0f)`、`specularIntensity(0f)`，并使用 `SurfaceProfile.Circle`，防止圆形按钮 12/3/6/9 点切点出现四段断开白线。
- **2D 圆角、剖面与阴影区分**：
  - `SurfaceProfile`（`Circle` / `Squircle` 等）控制边缘法线方向的**垂直截面/斜角弧度**，**不是** 2D 平面圆角形状。
  - 平面圆角统一取自 `ui/theme/Shapes.kt` 的 `AppShapes`（禁止零散手写 `RoundedCornerShape(14.dp)` / `16.dp` / `50` 等）。调用 `AppDropdownMenu` / `AppAlertDialog` / `AppModalBottomSheet` 时留意默认形状与项目档位是否一致。
  - 外部 `Modifier.clip()` 应与 `GlassStyle.shape()` 对齐；若仅子内容需要裁剪，优先只裁子内容，避免无意义外层 `clip` / `background` 叠在玻璃上。
  - **禁止重复阴影**：已有 `edgeShadow(...)` 的玻璃节点，不要再无意识叠加外层 `Modifier.shadow(...)`（避免双份阴影绘制与双边缘光晕）。

## 3. 采样源（`hazeSource`）与输入选择红线

- **禁止父子递归采样**：玻璃节点与对应 `hazeSource` 必须是兄弟关系（或通过 `HazeSourceSelection.Behind` + `zIndex` 严格排除自身）。
- **警惕“玻璃套玻璃”与多层嵌套源**：不要让页面级 `hazeSource`、`rootHazeState`（`InWindowOverlayHost`）和卡片级 `hazeSource` 无节制叠放 3–4 层；修改浮层或个人页卡片时优先评估是否会连带重录页面玻璃或视频纹理。
- **避免把持续动画留在 `hazeSource` 子树内**：骨架 `shimmerPlaceholder`（`rememberInfiniteTransition`）、`CircularProgressIndicator` / `LinearProgressIndicator`、`Crossfade` / `AnimatedContent`、下拉刷新指示器、随滚动每帧重绘的 `Canvas` 尽量移出或与源隔离。
- **精化 `HazeSourceSelection` 必须 hoist / `remember`**：两个函数体相同的 `where { }` lambda 并不相等，在组合/函数内每次新建会破坏比较与容器合并。
- **输入模式与隐私保留策略**：
  - 在 Android 上原生 `HazeInput.Backdrop` **默认关闭且属实验特性**（需在挂载前设置 `HazeFeatureFlags.isPlatformBackdropEnabled = true`）；未开启时改写为 `Backdrop` 不会带来性能收益，还会丢失 `where` 过滤与 `retention` 控制。
  - `HazeInput.Sources` 默认 `KeepLastFrame`，涉及应用锁/隐私内容时评估 `HazeSourceRetention.ClearWhenUnavailable`。
  - `HazeInputSharing.Auto/Always` 有额外 GPU 内存开销（每个活跃全屏共享源约 25–33 MiB），启用前须做真机对比基准。
- **避免无意义的 `hazeBlur` + 重遮罩叠加**：`HazeProgressive` 仅用于模糊强度本身需要渐变的场景（Android 13+ 每侧最多采样 150px）；若只是淡出不透明度，优先评估 `mask` 或收敛单一渐变层，避免 `backgroundColor` + `tint` + 外部 `fadeBrush` 多重叠加导致顶栏发实、与底栏割裂。

## 4. 容器合并与动画/状态读取阶段

- **`hazeGlassContainer` 使用条件**：
  - 仅用于真正相邻、共享相同 input / selection / optics / `surfaceProfile` / performance mode / `expandLayerBounds` 的 **2–4 个 `hazeGlass` 成员**（Regular 与 Clear 永不合并）。
  - **禁止给单个 `hazeGlass` 节点套 `hazeGlassContainer`**（0 合并却多一层容器开销）。
  - 在 Lazy 布局中使用时，容器前加 `clipToBounds()` 并传入 `scrollState`。
- **把高频动画读取移出组合期**：
  - 禁止在组合体直接读取 `pagerState.currentPageOffsetFraction`、`firstVisibleItemScrollOffset` 或按压/拖拽/切站 `Animatable.value`，也禁止把每帧变化的浮点值放入 `LaunchedEffect` key。
  - 纯位移/缩放优先用 `graphicsLayer { }` 或 `offset { }`（而非每帧改 `.width()` / `.height()` 触发重新 measure/layout）；交互态也可使用 `GlassStyle` 内的 snapshot 状态读取路径。
- **常驻 Tab 与切换过渡**：
  - 禁止在组合体内修改普通 `mutableListOf`（如 `mountedRoutes.add(...)`）。
  - 隐藏 Tab 需暂停轮播、shimmer 等无意义无限动画；避免 `Crossfade` 过渡期同时挂起两套含 `hazeBlur` 的完整顶栏。
  - 含 `hazeSource` / `hazeGlass` 的页面切换禁止手写 `layer.record` 跳过 `drawContent()`；淡入淡出保持退场页 `alpha = 1f` 在底层、进场页覆盖其上 `0f → 1f`。

## 5. 已知高频踩坑备忘

- **顶栏 + 下拉刷新**：使用 `FloatingGlassHeader` 搭配 `PullToRefreshBox` 时，除内容区 `topInset` 外，必须给 `PullToRefreshDefaults.Indicator` 加 `.padding(top = headerBarHeight)`，防止圆圈被顶栏遮挡。
- **导航闭包过期状态**：`NavHost` 的 `composable { ... }` 构建闭包仅执行一次；传入会变化的导航状态须用 `rememberUpdatedState` 并在闭包内读 `.value`。
- **下拉菜单父边界测量**：`AppDropdownMenu` / `AppPopup` 依赖 `parentLayoutCoordinates?.boundsInRoot()`，调用处须将触发按钮与菜单包在同一 `Box` 中（禁止裸放在 `Row` / `TopAppBar.actions` 内）。
- **菜单展开锚点比例**：`animateFloatAsState` 若在首次组合 `contentSize == IntSize.Zero` 时取回退值，后续 `onSizeChanged` 更新时不会重新以锚点比例作起点；涉及液滴展开缩放起点修改时须显式核对。
- **底栏形变边界**：`AppBottomBar` 贴底 ↔ 悬浮切换若只在 `morph >= 0.98f` 突切 `FloatingGlassDock`，会出现可见材质跳变。

## 6. 性能判定与改动后自查清单

- **性能结论必须基于 `release` / `benchmark` 包**：禁止仅凭 debug 包 `gfxinfo`（含 JIT 编译与锁竞争噪声）把掉帧全部归因于 Haze。本项目已有独立包名 `com.av123.video.glass.benchmark`（默认关闭防截屏）。
- **每次修改 Haze UI 后逐项核对**：
  1. 无新增裸原生弹窗调用：`git grep -n -E "(^|[^A-Za-z0-9_])(AlertDialog|ModalBottomSheet|DropdownMenu|ExposedDropdownMenu|TooltipBox|Dialog|Popup)\s*\(" app/src/main/java`（仅 `AppLockGate.kt` / `AppModalOverlays.kt` 允许）。
  2. 新增 `GlassStyle` / `HazeBlurStyle` / 精化 `HazeSourceSelection` 已 `remember` 或提升，无页面私自硬编码模糊/透明度魔数。
  3. 无 `Modifier.shadow(...)` 与 `edgeShadow(...)` 无意识双叠，2D 圆角走 `AppShapes`。
  4. 无组合期高频动画值读取，无把持续 shimmer/进度条塞进新建 `hazeSource`。
  5. 编译验证按 `android-ci-release` 分级表执行（UI 改动至少跑 `.\gradlew.bat compileDebugKotlin lintDebug --console=plain`）。
  6. 若涉及视觉改动，真机切换深浅色（`adb shell cmd uimode night yes` / `no`）核验圆形切点、顶底栏一致性与遮挡；44dp 小按钮边缘伪影可裁切放大检查。
