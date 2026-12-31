# 项目既有设计约束与已知例外清单

> 用途：作为本次代码审查的基线。凡符合下列刻意设计的实现，**不得误报为缺陷**。
> 来源：`AGENTS.md`、`.agents/skills/haze-glass-guide/SKILL.md`、`.agents/skills/android-ci-release/SKILL.md`、`app/compose_compiler_config.conf`。

## 一、架构、应用锁与弹窗

1. 单 Activity 架构：业务界面统一承载在 `MainActivity` 根部 `AppLockGate` 内；不得新增绕开 `AppLockGate` 的独立业务 Activity。
2. 业务弹窗/浮层统一走 `ui/components/AppModalOverlays.kt`（`AppDialog`/`AppAlertDialog`/`AppModalBottomSheet`/`AppDropdownMenu`/`AppPopup`），并与 `InWindowOverlayHost` 同窗口共享 `LocalOverlayHazeState`；仅 `AppLockGate.kt` 与 `AppModalOverlays.kt` 允许原生弹窗调用，其余处出现裸调用才算缺陷。
3. 播放器与预览弹窗固定使用 `texture_view`，禁止改回带 `zOrderOnTop` 的 `SurfaceView`，以保证应用锁窗口与 `FLAG_SECURE` 覆盖。
4. 组件内部若持有独立 `ExoPlayer` 或画中画准入判断，必须读取 `LocalAppLockState.current`：锁定/待重锁时暂停播放并禁止进入画中画，解锁后按需恢复。
5. 所有构建包默认 `DEFAULT_SECURE_SCREEN_ENABLED = false`、`DEFAULT_APP_LOCK_ENABLED = false`，由用户在「设置 → 隐私与安全」开启；这是调试/自动化冒烟需要，**不得**报为安全缺陷。锁定/待重锁期间临时启用 `FLAG_SECURE`。
6. 设备若持久化过 `secure_screen = true`，需在设置中关闭或清数据才生效，属已记录行为。

## 二、Haze 2.3.0 玻璃与 Compose 渲染

7. 档位经 `LocalLiquidGlassMode` 读取 `ULTRA`/`STANDARD`/`NONE`；`NONE` 回退 `solidFallbackStyle` 纯实色兜底。未经用户确认不得削弱 `ULTRA` 光学观感参数。
8. 样式单一真源为 `ui/theme/GlassStyles.kt` 与 `GlassStyleTokens`；业务页复用 `pillStyle`/`buttonStyle`/`tintedGlassStyle`/`lensStyle`/`menuStyle`/`alertStyle` 等工厂，不把集中管理的常量本身报为魔数。
9. `GlassStyle` / `HazeBlurStyle` 按 identity 比较，必须 `remember` 或提升；`HazeSourceSelection` 的 `where` lambda 亦须 hoist/`remember`。
10. `GlassStyleScope` 参数范围：`whitePoint`/`contrast` 为 `-1f..1f` 有符号偏移；`edgeOutline.topAndBottomStrength` 为 `0f..1f`；`HazeProgressive.verticalGradient` 在 2.3.0 已无 `preferPerformance` 参数。
11. 深色 OLED 静止态玻璃显式清零 `edgeOutline`/`rimHighlight`/`specularIntensity` 并使用 `SurfaceProfile.Circle`，是为消除圆形按钮 12/3/6/9 点切点白线伪影的刻意写法。
12. `SurfaceProfile` 控制边缘垂直剖面而非 2D 圆角；平面圆角统一取 `ui/theme/Shapes.kt` 的 `AppShapes`。
13. 已有 `edgeShadow(...)` 的玻璃节点不应再叠外层 `Modifier.shadow(...)`；外部 `clip()` 应与 `GlassStyle.shape()` 对齐，仅子内容需裁剪时优先只裁子内容。
14. 玻璃节点与 `hazeSource` 必须为兄弟关系或通过 `HazeSourceSelection.Behind` + `zIndex` 排除自身；避免页面级源、`rootHazeState` 与卡片级源 3–4 层无节制叠放。
15. 持续动画（shimmer、进度指示器、`Crossfade`/`AnimatedContent`、下拉刷新指示器、每帧重绘 Canvas）应移出或隔离于 `hazeSource` 子树。
16. `HazeInput.Backdrop` 在 Android 上默认关闭且属实验特性；未开启平台 backdrop 时改写为 `Backdrop` 无性能收益且丢失 `where`/`retention`，属无效优化。
17. `HazeInput.Sources` 默认 `KeepLastFrame`；涉及应用锁/隐私内容时才需评估 `ClearWhenUnavailable`。`HazeInputSharing.Auto/Always` 每活跃全屏源约 25–33 MiB 额外 GPU 内存，启用需真机基准。
18. `hazeGlassContainer` 仅用于真正相邻且共享 input/selection/optics/surfaceProfile/性能模式的 2–4 个 `hazeGlass` 成员（Regular 与 Clear 不合并）；单个节点套容器、在 Lazy 布局未加 `clipToBounds()`/`scrollState` 才是问题。
19. 禁止组合期直接读 `pagerState.currentPageOffsetFraction`、`firstVisibleItemScrollOffset`、按压/拖拽/切站 `Animatable.value`，禁止把每帧浮点值作为 `LaunchedEffect` key；位移/缩放优先 `graphicsLayer`/`offset`。
20. 常驻 Tab 切换：不在组合体修改普通 `mutableListOf`；隐藏 Tab 暂停无限动画；避免 `Crossfade` 同时挂起两套含 `hazeBlur` 顶栏；含 `hazeSource`/`hazeGlass` 页面切换禁止手写 `layer.record` 跳过 `drawContent()`，退场页保持 `alpha = 1f` 在底层、进场页 `0f → 1f` 渐显。
21. `NavHost` 的 `composable {}` 仅执行一次，变化状态须用 `rememberUpdatedState` 传 `State<T>` 并在闭包内读 `.value`。
22. `AppDropdownMenu`/`AppPopup` 依赖 `parentLayoutCoordinates?.boundsInRoot()`，调用处须把触发按钮与菜单包在同一 `Box` 内，禁止裸放 `Row`/`TopAppBar.actions`。
23. `FloatingGlassHeader` + `PullToRefreshBox` 须给 `PullToRefreshDefaults.Indicator` 加 `.padding(top = headerBarHeight)`。
24. `AppBottomBar` 贴底 ↔ 悬浮切换仅在 `morph >= 0.98f` 突切 `FloatingGlassDock` 会产生材质跳变，属已知待规避点。
25. 性能结论必须基于 `release`/`benchmark` 包；debug 包 `gfxinfo` 含 JIT 与锁竞争噪声，不得据此归因 Haze。基准包为 `com.av123.video.glass.benchmark`（默认关闭防截屏）。
26. 修改 Haze UI 后的最低校验为 `.\gradlew.bat compileDebugKotlin lintDebug --console=plain`；纯文档/Skill/规则改动跳过 Gradle。

## 三、Compose 稳定类型（`app/compose_compiler_config.conf`）

27. 以下包/类被显式标记为 Compose 稳定类型，**不得仅因含 `List`/`Map` 字段就报“不稳定类型/重组”**：`com.av123.video.data.model.*`、`CrossSiteActressMatch`、`TpdbPerformerCandidate`、`JsoupSiteConfig`、`SiteConfigBundle`、`SiteConfigState`，以及 `CategoryPageState`、`SearchState`、`FollowedActress`、`PlaybackSource`、`FavoriteGroup`、`FavoriteGroupItem`、`CacheBreakdown`、`CacheUsage`、`WatchStats`、`DayWatch`、`CategoryStat`、`AppSettings`、`StartupSettings`、`CachedVideoMedia`、`EpisodeCoverageInfo`、`OfflineDownloadTask`、`SegmentCacheState`、`AppError`、`DataSourceProbeResult`、`SiteProbe`、`IpProbe`、`ProbeTimings`、`DiagnosticsMetricsSnapshot`。
28. 上述类为不可变快照；只有当代码确实原地修改其集合/字段并破坏状态观察时，才按真实缺陷报告。

## 四、构建、CI 与发版（已知流程例外）

29. `versionName`/`versionCode` 由 `.github/workflows/release.yml` 自动注入，**不要报 `app/build.gradle.kts` 缺少或需手改版本号**。
30. 发版打 tag 后不轮询 CI：`release.yml` 发布前自动执行 `lintDebug testDebugUnitTest assembleRelease` 并通知 Telegram，属刻意流程。
31. 本地校验按改动分级选择最小任务（文档改动跳过 Gradle、UI 改动 `compileDebugKotlin lintDebug`、Manifest 改动 `processDebugMainManifest processDebugResources lintDebug`、发版全量校验等），不以“未跑全量”作为缺陷。
32. 提交作者固定为 `daweishimisi11 <360553218+daweishimisi11@users.noreply.github.com>`，仅推送 `origin` 且使用 HTTP/1.1；公开文档/提交/Release/Telegram 文案用中性用语（`123`/`LTX`/创作者/编号/主线版/特别版），仅 App 内 `AppChangelog.kt` 例外可自然表述。
33. Windows 下 Gradle 单测退出码 5 / 管道关闭为已知 Gradle Daemon 环境问题，可通过 `--stop` 或 `--no-daemon` 恢复，不是产品缺陷。
34. 大文件拆分仅在“有代码改动需求且多因素判定值得”时经用户确认后实施；**不得输出“文件过长建议拆分”类意见**，也不得把未拆分本身当缺陷。
35. `AppChangelog.kt`、`AppIcons.kt`、`strings.xml` 等纯静态数据文件由 `reviewer-standard` 自动跳过；图标/更新日志/文案资源数量多不属于性能问题。
36. 文档/报告必须按类型归档到 `docs/designs|plans|audits|baselines|release` 子目录，不得散落 `docs/` 根目录；本次审查产物统一放 `.review-output/`，不改 `.gitignore`。
37. 调试默认关闭防截屏与应用锁、release 冒烟同理；`FLAG_SECURE` 仅在锁屏/待重锁期间启用。发现“release 未默认开启防截屏”不作为缺陷。
