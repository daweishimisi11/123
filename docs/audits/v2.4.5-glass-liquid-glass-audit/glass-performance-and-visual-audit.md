# 液态玻璃掉帧与视觉一致性排查报告（v2.4.5-glass）

- **排查基线**：`release/v2.4.5-glass` @ `7e6af07`（玻璃/UI 代码与 `main` @ `3045912` 同源；本报告及支线 benchmark 隔离改动已迁移至 glass 分支）
- **排查方式**：只读静态走查（`git grep` / 文件阅读）＋ 仓库内性能与验证文档交叉核对；本次排查本身未改业务代码
- **排查范围**：Haze 2.3.0 液态玻璃接入（`GlassStyles.kt`、`FloatingGlassHeader.kt`、`AppModalOverlays.kt`、`InWindowOverlayHost.kt`、各页面 `hazeSource` / `hazeGlass` / `hazeBlur` 用法）、构建类型与基准配置、既有 `gfxinfo` 实测记录
- **关联文档**：
  - [液态玻璃性能后续优化待办](../../plans/liquid-glass-performance-followup/README.md)
  - [液态玻璃探索与验证记录](../../plans/v2.4.0-liquid-glass-explore/VERIFY.md)
  - [v1.9.0 代码库全面审查报告](../v1.9.0-review/code-review-report.md)

---

## 0. 结论摘要

| 类别 | 确认存在 | 部分存在 | 不存在 / 已排除 |
| --- | --- | --- | --- |
| 掉帧卡顿 | Debug 包测帧率且 release/benchmark 未复测；`hazeSource` 子树含持续动画 | 相邻玻璃未合并；Style 构造未完全缓存 | 手动开启 `HazePerformanceMode.Quality`、全色散；列表卡片逐个挂 `hazeGlass`；组合期直接读滚动状态 |
| 显示 Bug 风险 | 无 | 外部 `clip` / `border` / `background` 叠在玻璃上 | 源容器无背景；父子递归采样；跨 Window / 未共享 `HazeState`；压在 `SurfaceView` 上；多层 `zIndex` 错乱 |
| 视觉统一 | 三种材质混用 | Regular / Clear 参数未收口；普通圆角与光学轮廓不一致 | — |
| 收口方案 | `ui/theme/GlassSurfaces.kt` 与 `AppGlassBar` / `AppGlassPill` / `AppGlassSheet` 尚未落地 | 仅有 `ui/theme/GlassStyles.kt` 八个样式工厂 | — |

**总体判断**：现有掉帧数据全部来自 debug 包，且文档已记录“首页 ULTRA Janky 11.76% / p95 44ms、STANDARD 8.38% / 42ms、NONE 6.1% / 27ms”，release / benchmark 复测是当前最优先且成本最低的确认项；Haze 相关真实问题集中在“动画留在采样源子树”“相邻玻璃未合并”“样式参数分散”，而常见的透明源、递归采样、跨窗口、SurfaceView 等显示 Bug 在本仓库已规避。

---

## 1. 掉帧卡顿逐项核对

### 1.1 仍在使用 Debug 包测帧率（确认存在，最高优先级）

- `docs/plans/liquid-glass-performance-followup/README.md` 第 1 节明确记录：**所有数据均为 debug 包**（`com.av123.video.debug`）真机测量；§5.4 与 `VERIFY.md` 的“未覆盖 / 阻塞”均写明 release 包 `gfxinfo` 尚未补测。
- 实测中位数（debug，120Hz 真机，首页脚本）：

| 档位 | 优化后自测 | 独立复核 |
| --- | --- | --- |
| ULTRA | 488 帧 / 52（10.66%）/ p50 16 / p95 44 | 493 帧 / 58（11.76%）/ p50 16 / p95 44 |
| STANDARD | 507 帧 / 40（8.64%）/ p50 17 / p95 48 | 501 帧 / 42（8.38%）/ p50 17 / p95 42 |
| NONE | 535 帧 / 33（6.17%）/ p50 11 / p95 30 | 541 帧 / 33（6.1%）/ p95 27 |

- 关键旁证：**完全关闭玻璃的 NONE 档仍有约 6% Janky**；文档另记录长滑场景存在 `measureAndLayout` 尖峰（优化前单帧达 49ms）与 debug JIT 编译（trace 中 564 次 `Compiling baseline`、JIT code cache 锁竞争）。因此不能把掉帧全部归因于玻璃，必须先用 release / benchmark 包剥离 debug JIT 成本。
- 构建与基准现状：
  - `app/build.gradle.kts` 已有 `benchmark` buildType（`initWith(release)`、debug 签名、`isDebuggable = false`）；支线已补充独立包名 `com.av123.video.glass.benchmark`、版本后缀 `-benchmark` 与 `BENCHMARK_BUILD` 开关，可与正式包、调试包同机共存。
  - `benchmark/` 模块仅有 `StartupBenchmark`（`StartupTimingMetric` + `COLD` + `pressHome`，3 轮 + `CompilationMode.None`），**只测冷启动，不测滚动/动画帧耗时**；且 `CompilationMode.None()` 放大了冷启动耗时，不代表真实安装后的 ART 编译态；`PACKAGE_NAME` 已改为 `com.av123.video.glass.benchmark`。
  - 全仓库无 `baseline-prof.txt` 或 Baseline Profile 生成配置，且 `gradle/libs.versions.toml` 亦无 `androidx.profileinstaller`（即使后续补齐 Profile，非 Play 分发安装也需依赖 `profileinstaller` 自动安装）；CI 的 `release.yml` / `ci.yml` 不跑 benchmark，`device-tests.yml` 仅手动触发且在模拟器运行。
  - 原本地 `gfxinfo` 采集脚本已不在 `.workbuddy-ai/`，当前仓库内没有现成的帧率采集脚本。

### 1.2 `hazeSource` 子树内含持续动画（确认存在）

| 位置 | 源子树内的持续动画 |
| --- | --- |
| `ui/screens/home/HomeScreen.kt:195` | `hazeSource` 包住整页 `SiteHorizontalPager`：骨架 shimmer（`VideoCards.kt:77` `rememberInfiniteTransition`）、`Crossfade` 切换、下拉刷新指示器、卡片按压缩放（`VideoCards.kt:241`） |
| `ui/screens/search/SearchScreen.kt:181` | 源内直接含 `CircularProgressIndicator` 与顶部 `LinearProgressIndicator`（已有结果时再次搜索） |
| `ui/screens/channels/ChannelScreen.kt:284`、`ChannelsScreen.kt:182` | 源内包住 `LoadingState` 骨架 shimmer |
| `ui/screens/diagnostics/DiagnosticsScreen.kt:127` | 源内 `CircularProgressIndicator` |
| `ui/screens/profile/ProfileScreen.kt:212` | 源为整页 `LazyColumn`，含卡片内 shimmer 与进度动画 |
| `ui/components/InWindowOverlayHost.kt:278` | 根 `hazeSource` 包住整个应用内容（播放器、底栏透镜、切页过渡、页面级玻璃节点均在源内）；有浮层打开时，背后任何动画都会触发整屏重录，且重录内容包含页面级玻璃输出 |

已做对的部分：`ProfileComponents.kt:288` 的 `cardHazeState` 源仅为自绘光晕 `Canvas`，无动画子节点；`ProfileComponents.kt:976` 收藏封面源仅包图片，角标 `hazeBlur` 与源为兄弟节点。

### 1.3 玻璃数量、面积与容器合并（部分存在）

- **列表卡片**：`VideoCards.kt` 未使用 `hazeGlass`，未发现列表项逐个挂玻璃；列表内玻璃仅关注页吸顶条（`FollowedSplitContent.kt:753` 全部更新横条、`:863` 单创作者吸顶条），同时可见数量少。
- **相邻玻璃未合并**：
  - 频道页筛选行 `VideoFilterRow`（`ChannelFilterComponents.kt:251`）每个 `FilterDropdown` 各自 `hazeGlass`，最多 3 个以上并排，未套 `hazeGlassContainer`；
  - 顶栏 `SiteSwitcherPill`（`hazeGlass`）与紧邻的 `GlassButtonGroup`（`hazeGlassContainer`）是兄弟节点但不在同一容器；
  - 关注页 `FollowedSitePreferenceToggle`（`hazeGlass`）与 `GlassButtonGroup` 同理；
  - 仅按钮组内部使用了 `hazeGlassContainer(mergeDistance = ...)`（`FloatingGlassHeader.kt:383`）。

### 1.4 性能模式与重特效（不存在所述 Quality / 全色散）

- 全项目未配置 `HazePerformanceMode`，走默认 Balanced；
- 色散全部为 `ChromaticAberrationMode.Simple`（`GlassStyles.kt` 八处、`SiteSwitcherPill.kt:169`），无 Full 色散；
- Progressive Blur 仅 `FloatingGlassHeader.kt:207` 顶栏一处，属设计所需；
- 但 ULTRA 档光学参数本身偏重（`refractionDetailIntensity`、`refractionFoldStrength`、`ambientResponse`、`chromaMultiplier`，弹窗 `ALERT_BLUR_ULTRA = 22.dp`），属于“观感本体”，按性能文档红线不得默认削弱。

### 1.5 Style 构造与重组（部分存在）

- `GlassStyles.kt` 八个工厂均在 `remember` 内构建最终样式，但每个工厂都在 `remember` 外先调用 `GlassStyle.regular.material3(...)` / `GlassStyle.clear.material3(...)` 生成 `base` 并作为 key（`:119`、`:204`、`:294`、`:383`、`:467`、`:516`、`:603`、`:684`）；`SiteSwitcherPill.kt:150` 同样在 `remember` 外构造 `liftedLensBase`。Haze 2.3 文档明确“Style 按 identity 比较，每次组合都新建 Style 会导致每个表面都被替换”。**修正说明**：`material3()` 是 `@Composable` 扩展函数（`haze-glass-material3` 的 `GlassMaterial3.kt`），不能放进普通 `remember { }` 块内；因本机默认 Gradle 缓存仅存有 `haze 1.7.3`，尚未直接反编译核验 `2.3.0` 字节码中 `material3()` 内部是否已做 `remember` 缓存，故此处暂标为**待验证风险**（需通过 `===` 日志或 AAR 字节码确认；若确未缓存，应绕开 `material3()` 直接用 `remember { GlassStyle { ... } }`）。
- `ProfileComponents.kt:1044` 收藏角标 `HazeBlurStyle` 直接内联在组合中，未 `remember`，每次重组新建。
- 滚动状态读取：`ProfileScreen.kt:197-198` 的 `firstVisibleItemScrollOffset` 仅在 lambda 内读取、由绘制阶段调用，未在父容器组合阶段直接读取；`TopLevelTabHost` 切页重组已在此前优化中收敛。

---

## 2. 常见显示 Bug 高发原因核对

| 风险项 | 结论 | 依据 |
| --- | --- | --- |
| `hazeSource` 根容器无背景色 | **不存在** | `MainActivity.kt:452` 根部 `Surface(color = MaterialTheme.colorScheme.background)` 提供不透明底；`ProfileComponents.kt:288` 卡片源为自绘不透明渐变 Canvas |
| 父子递归采样（玻璃写在源内） | **未发现** | 各页顶栏、吸顶条、浮层均为 `hazeSource` 兄弟节点（Home / Channel / Search / Followed / Profile / FollowedSplit）；`InWindowOverlayHost.kt:225` 用 `HazeSourceSelection.Behind` + `zIndex` 严格排除自身。注意：根源包住了页面级玻璃节点（非递归，但浮层采样会连同玻璃输出一起录制） |
| 跨 Window / 未共享 `HazeState` | **不存在（已收敛）** | 业务弹窗统一走 `AppModalOverlays` + `InWindowOverlayHost` 同窗口，`LocalOverlayHazeState` 为同一实例；全项目仅 `AppLockGate.kt:830` 有原生 `Dialog`（独立全屏锁屏窗口，设计如此、不做玻璃采样） |
| 压在 `SurfaceView` 上方 | **不存在** | 播放器使用 XML `texture_view`（`VideoPlayer.kt:885` 注释与更新日志记录），预览弹窗亦为 TextureView；播放器与详情页无任何 `hazeGlass`（`DetailScreen` 显式传 `hazeState = null`） |
| 多层玻璃 `zIndex` 错乱 | **已处理** | `InWindowOverlayHost.kt:225-231` 按 `meta.zIndex < layerZIndex` 过滤；各浮层显式 `zIndex`，且仅上方仍有浮层时才登记 `hazeSource`（`:306-315`）；页面级单层源 `zIndex = 0f` |
| 圆角外溢 / 描边被盖 | **部分存在** | 项目未用 `GlassStyle` 的 shape，而是外部 `.clip(AppShapes.*)` + `.hazeGlass(...)` + 外部 `.border(...)` 叠加（`FollowedSplitContent.kt:753/863`、`ProfileComponents.kt:436/490`、`ChannelFilterComponents.kt:251`、`FollowedScreen.kt:724`），且 `hazeGlass` 后还叠 `.background(activeTint)`（`ChannelFilterComponents.kt:259`、`SiteSwitcherPill.kt:485`）。`GlassStyles.kt` 已按规范清零 `rimHighlight` / `edgeOutline`，暂未见高光被裁切现象 |

---

## 3. 视觉一致性核对

1. **三种材质混用（存在）**
   - `hazeGlass`：顶栏、底栏、弹窗/抽屉/菜单、选站胶囊、筛选胶囊、吸顶条；
   - `hazeBlur`：`FloatingGlassHeader.kt:226` 顶栏渐进模糊、`ProfileComponents.kt:218/1044` 卡片内托盘与角标；
   - Material `Surface` / `Card`：`ChannelComponents.kt`（`Surface` 6 处、`Card` 6 处）、`StatsScreen.kt`（`Card` 15 处、`Surface` 0 处）、`ActressOverrideSheets.kt`、`DetailOfflineSheet.kt` 等，以及各玻璃组件在 `NONE` 档回退的实色 `Surface`。
2. **Regular / Clear 边界（基本有区分，但未收口）**
   - Regular 用于 `pillStyle` / `switcherPillStyle` / `buttonStyle` / `menuStyle` / `alertStyle` / `bannerStyle`；Clear 仅用于 `lensStyle` / `lensContentStyle` 与选站抬起透镜（`GlassStyles.kt:383/467`、`SiteSwitcherPill.kt:150`），方向正确；
   - 但透明度 / tint 手写分散（0.14–0.92 多档数值）；同为胶囊形态，底栏用 `pillStyle`、筛选行用 `buttonStyle` + 16dp 圆角、顶栏用 `buttonStyle` + `CircleShape`，视觉参数不统一。
3. **圆角体系（部分存在）**
   - 半径已收口到 `ui/theme/Shapes.kt` 的 `AppShapes`（8/10/12/16/20/28/Circle）；
   - 但全部是普通 `RoundedCornerShape`，无 `ContinuousRoundedCornerShape`；`ChannelFilterComponents.kt:233` 仍单独写 `RoundedCornerShape(16.dp)` 未走 `AppShapes`。**修正说明**：`surfaceProfile`（`Circle` / `Squircle` / `Lip` / `Concave`）是边缘法线方向的**垂直截面/斜角剖面**（默认 `Circle`），不是 2D 平面圆角形状；真正与外部裁剪不一致的是全项目未配置 `GlassStyle.shape()`（默认 `GlassDefaults.continuousShape`，16dp 连续圆角）。
4. **收口方案（尚未落地）**
   - 不存在 `ui/theme/GlassSurfaces.kt`，也不存在 `AppGlassBar` / `AppGlassPill` / `AppGlassSheet`；
   - 现有 `ui/theme/GlassStyles.kt` 提供八个样式工厂与 `solidFallbackStyle`，但业务代码仍直接调用 `hazeGlass` / `hazeBlur`、内联 `HazeBlurStyle`（`ProfileComponents.kt:1044`）、直接使用 `GlassStyle.clear`（`SiteSwitcherPill.kt:150`）并手写 blurRadius / tint / border / background。

---

## 4. 方案

> 以上问题的处理方向待结合 Haze 2.3 文档与真机基准结果再评估。

---

## 5. 本次支线 benchmark 隔离改动（已随本报告一并提交）

- `app/build.gradle.kts`：`defaultConfig` 新增 `BENCHMARK_BUILD = false`；`benchmark` buildType 新增 `applicationIdSuffix = ".benchmark"`、`versionNameSuffix = "-benchmark"`、`BENCHMARK_BUILD = true`，保持 `initWith(release)` + debug 签名 + `isDebuggable = false`。本分支 `defaultConfig.applicationId` 为 `com.av123.video.glass`，因此 benchmark 包名为 `com.av123.video.glass.benchmark`。
- `data/prefs/SettingsStore.kt`：`DEFAULT_SECURE_SCREEN_ENABLED = !BuildConfig.DEBUG && !BuildConfig.BENCHMARK_BUILD`，release 仍默认开启防截屏，debug 与 benchmark 默认关闭。
- `benchmark/StartupBenchmark.kt`：`PACKAGE_NAME` 改为 `com.av123.video.glass.benchmark`。
- 核对结果：`floatingNavBar=true`、`liquidGlassMode=ULTRA`、`tabAnimationMode=SLIDE`、`videoLayout=GRID` 为默认值，benchmark 全新安装默认与正式版一致；`darkMode=SYSTEM` 跟随系统，测试时设备切深色即可。
- 遗留：本次未跑 Gradle 构建（避免与主线程抢 Daemon）；冷启动用例仍不测滚动/动画帧耗时；本地 `gfxinfo` 脚本已不在 `.workbuddy-ai/`。

---

## 6. 补充发现（2026-12-28 二次复查）

1. **`bannerStyle` 零调用，Snackbar 仍是实色 `Surface`**
   - `GlassStyles.kt:672` 定义了 `bannerStyle`，但全项目无任何 `GlassStyles.bannerStyle(` 调用；`AppSnackbar.kt:115` 直接使用 Material `Surface(color = surfaceContainerHigh, shadowElevation = 8.dp)`，底部提示与玻璃底栏/弹窗材质割裂，同时该玻璃样式成为死代码。
   - 同类问题：`GlassStyleTokens.BUTTON_BLUR_ULTRA/STANDARD`（11dp / 8dp）未被引用，`buttonStyle` 实际硬编码 10dp / 14dp（`GlassStyles.kt:219`、`:250`）；`BANNER_BLUR_*` 仅被未使用的 `bannerStyle` 引用。
2. **根部 `hazeSource` 把页面级玻璃也录进了采样源，且个人页存在 4 层嵌套 `hazeSource`**
   - `InWindowOverlayHost.kt:278` 的根 `hazeSource` 包住整个 `VideoHubApp()`，其中包含各页顶栏、底栏、吸顶条等 `hazeGlass` 节点。任意弹窗/抽屉/菜单打开时，浮层采样根源会先把页面玻璃的输出纹理录一遍，再做浮层玻璃的模糊/折射，形成“玻璃套玻璃”的双重采样；若浮层背后正在播放视频（`DetailScreen` 的 TextureView），每帧还会连带重录视频画面。与“父子递归采样”不同，`HazeSourceSelection.Behind` 已避免自采样，但根源包含玻璃输出是另一类重复成本。
   - **补充**：在 `ProfileScreen` 上，从外到内实际嵌套了 4 层独立 `hazeSource` 域：`rootHazeState`（`InWindowOverlayHost.kt:278`）→ `hazeState`（`VideoHubNavigation.kt:191`）→ `pageHazeState`（`ProfileScreen.kt:212`）→ `cardHazeState` / `coverHazeState`（`ProfileComponents.kt:288` / `:976`）。
3. **个人页卡片 `hazeSource` 随滚动每帧重绘（对第 1 节结论的修正）**
   - `ProfileComponents.kt:288` 的 `cardHazeState` 源是自绘光晕 `Canvas`，确实没有动画子节点，但绘制阶段读取 `scrollProgressProvider()`（`ProfileComponents.kt:297`），该函数读取 `listState.firstVisibleItemScrollOffset`（`ProfileScreen.kt:195-199`）。滚动时源每帧失效重绘，卡片内两处 `hazeBlur`（`:436`、`:490`）每帧重采样；再叠加 `pageHazeState` 的顶栏玻璃，滚动期间同时存在页级与卡片级两套 Haze。
4. **底栏抬起时外层胶囊与透镜各自 `hazeGlass` 且重叠（ULTRA 档实为 3 层）**
   - `FloatingGlassDock.kt:439` 外层胶囊常驻 `hazeGlass`，`:537` 抬起/滑动期再叠一层透镜 `hazeGlass`，**ULTRA 档在 `ClipOp.Intersect` 裁剪内还额外叠了第 3 层 `lensContentGlassStyle`（`:629`）**，三者采样同一个 `hazeState` 并在透镜区域完全重叠；拖拽切 Tab、按压期间重叠区做多份模糊与折射。属观感本体，可作为“相邻玻璃合并/降载”候选项。
5. **频道页顶栏存在“渐进模糊 + N 个独立胶囊玻璃”叠层，切换态同时挂两套顶栏**
   - `ChannelScreen.kt` 通过 `FloatingGlassHeader.bottomContent` 把筛选行放进顶栏；顶栏本身已有 `hazeBlur` 渐进模糊（`FloatingGlassHeader.kt:226`），筛选行每个 `FilterDropdown` 又各自 `hazeGlass` 采样 `pageHazeState`（`ChannelFilterComponents.kt:251`），同一区域同时存在 header 模糊与多个胶囊玻璃。
   - `ChannelScreen.kt:533` 用 `Crossfade` 切换普通态与搜索展开态，过渡期同时组合两套 `FloatingGlassHeader`（各含 `hazeBlur` 与多个玻璃按钮/胶囊），瞬时玻璃数量翻倍。
6. **顶栏“Haze 回退底色/染色层 + 外部渐变遮罩”双重叠加**
   - `FloatingGlassHeader.kt:195-214` 的 `HazeBlurStyle` 设置了不透明 `backgroundColor(tintColor)`（作为 Blur 的背景/回退底色，alpha = 1f）与 `HazeColorEffect.tint(...)`（0.12/0.14 染色层），同一节点 `:225-237` 又叠加 `.background(fadeBrush)`（8 阶渐变，顶部 alpha 最高 0.58–0.94）。外部 `fadeBrush` 叠加其上使顶栏实际不透明度明显高于其它玻璃层，是“顶栏更实、与底栏不统一”的直接原因之一。
7. **设置页玻璃预览内部也有动画源（低优先级）**
   - `SettingsGlassPicker.kt:214-272` 的交互预览使用 `Animatable` 做 Tab 切换过渡，动画位于 `previewHaze` 的 `hazeSource` 子树内，且预览内有 `buttonStyle`、`pillStyle` 两处玻璃；切换预览 Tab 时源每帧重录，影响仅限设置页局部，记录备查。

---

## 7. 第二轮系统排查（切站重组、浮层宿主、常驻 Tab 与形变切换）

按“全部 Haze 调用点 → 状态读取阶段 → 浮层/宿主 → 常驻页面 → 动画切换”逐层复查后，补充以下问题：

1. **切站期间在组合期读取 Pager 状态，选站胶囊也在组合期读 `Animatable`（高优先级）**
   - `HomeScreen.kt:306` 与 `ChannelsScreen.kt:293` 在组合中直接调用 `sitePagerSelectionFraction(pagerState, sites.size)`，该函数读取 `pagerState.currentPage + pagerState.currentPageOffsetFraction`（`SiteSwipeGesture.kt:143`）；横向切站跟手滑动时每帧触发调用方重组。
   - `SiteSwitcherPill.kt:369-404` 在组合体直接读取 `lift.value`、`lensCenterX.value`、`jellyScaleX.value`、`jellyScaleY.value`、`pillOvershootPx.value`，且 `lensPath`（`:389`）以这些动画值为 `remember` key 每帧重建；与 `FloatingGlassDock.kt:242` 已改为布局/绘制/图层阶段读取的做法不一致。按压、拖拽、切站动画期间整个胶囊（含两个 `hazeGlass` 节点）逐帧重组。
   - `SiteSwitcherPill.kt:247` 的 `LaunchedEffect(selectedIndex, clampedFraction, isDragging, layout.widthPx)` 在跟随 Pager 时因 `clampedFraction` 每帧变化反复重启。
   - **补充**：`SiteSwitcherPill.kt:462-479` 的透镜在抬起/拖拽/切站动画期间每帧通过 `.width(lensWidthDp).height(lensHeightDp)` 改动布局尺寸并叠加 `offset { }`，会持续触发 measure/layout；`FloatingGlassDock.kt:492-502` 虽通过 `.layout { }` 将读取延后出了组合期，但每帧仍会重测/重排透镜子项（纯缩放优先用 `graphicsLayer`）。

2. **顶栏“自身渐进模糊 + 内部多个独立玻璃控件”叠层是普遍结构，不限于频道筛选行**
   - `FloatingGlassHeader.kt:225-237` 的 `hazeBlur` 覆盖整条顶栏（含标题与操作区），而 `SiteSwitcherPill`（`:439/:478`）、`GlassButtonGroup`（`:391`）、`GlassIconButton`（`:327`）、**`SearchScreen.kt:333` 搜索输入胶囊**与 **`FollowedScreen.kt:724` 站点偏好胶囊**又各自 `hazeGlass` 采样同一个 `hazeState`；同一区域同时存在顶栏渐进模糊与控件级折射/模糊。首页、频道、搜索、关注、历史、收藏、我的等所有接入顶栏的页面都存在该结构，第 6 节第 5 条仅列了频道页特例。

3. **浮层内容 lambda 作为宿主级 state，更新会带动整个浮层栈重组**
   - `InWindowOverlayHost.kt:139` 将 `OverlayEntry.content` 声明为 `mutableStateOf`；`RegisterInWindowOverlay`（`:459`）在每次调用方重组时通过 `SideEffect` 写入新的内容 lambda。宿主在 `entries.forEachIndexed` 中读取 `entry.content`，因此单个浮层的内容更新会触发宿主整体重组并重新调用所有活跃浮层的内容；多层浮层叠加或浮层内高频状态更新（输入、拖拽、滚动、弹窗内列表）时成本被放大。

4. **常驻一级 Tab 的隐藏页仍保留组合与数据订阅，且 `mountedRoutes` 在组合期被修改**
   - `TopLevelTabHost.kt:239-243` 在组合体内直接 `mountedRoutes.add(activeRoute)`（普通 `mutableListOf`，非 Snapshot state），属于组合期副作用；当前依赖 `activeRoute` 变化触发重组才能稳定工作。
   - 隐藏页仅通过 0 尺寸 `layout { measurable, constraints -> measurable.measure(constraints); layout(0, 0) {} }` 不放置/不绘制（`:283-290`），不仅组合树与数据流订阅仍在，**数据变化时隐藏页整棵子树仍会完整执行 `measure`**；`LocalTabActive` 目前仅 `HomeScreen.kt:789` 的轮播读取，其他页面若处于加载骨架 shimmer（`shimmerPlaceholder` 无限动画）或下拉刷新状态，切走后动画与重组仍会继续调度，消耗 CPU/电量。

5. **底栏“贴底 ↔ 悬浮”形变在 `morph >= 0.98` 处由实色 `Surface` 突切到玻璃 Dock**
   - `AppBottomBar.kt:165` 在 `clampedMorph >= 0.98f` 时才切换到 `FloatingGlassDock`，此前一直用 `Surface(color = surfaceContainerHigh)` 形变。切换「悬浮底栏」设置时，morph 动画前 98% 是实色胶囊，最后 2% 突然换成玻璃材质（反向关闭时玻璃在 0.98 处突然消失），存在可见的材质跳变。

6. **关注页的 `hazeSource` 子树同样包含骨架 shimmer 与下拉刷新指示器（补齐第 1 节清单）**
   - `FollowedSplitContent.kt:369/471` 的 `rightPaneHazeState` 源包住 `PullToRefreshBox` 与右侧列表，列表加载骨架 `CompactRowSkeleton` / `LargeCardSkeleton`（`:1171-1230`）使用 `shimmerPlaceholder()` 无限动画；`FollowedScreen.kt:290` 的 `AnimatedContent` 源还包含页面切换动画与骨架 shimmer。此前第 1 节只列了 Home / Search / Channels / Channel / Diagnostics / Profile / InWindowOverlayHost，这里补齐关注页。

7. **首页轮播指示点在组合期读取 `pagerState.currentPage` 与 `animateDpAsState`（低优先级）**
   - `HomeScreen.kt:857-860` 的 `val selected = i == pagerState.currentPage % featured.size` 与 `val dotWidth by animateDpAsState(...)` 均在组合期读取，自动轮播或手动翻页时每帧/每次动画都会重组指示点行；影响范围仅限轮播指示点行，记录备查。轮播自动播放本身已通过 `LocalTabActive` 与 `overlayController.hasOverlays` 做了暂停保护（`:789-803`）。

---

## 8. 第三轮系统排查（光学轮廓与形状映射、采样源动画补全、菜单细节）

按“样式工厂 → 实际裁剪形状 → 采样源动画 → 浮层组件默认值”再次逐项核对后，补充以下问题：

1. **`GlassStyle.shape()` 与实际裁剪形状不统一，且仍有手写圆角与 Material 默认形状（已修正 `SurfaceProfile` 口径）**
   - **修正说明**：`SurfaceProfile`（`Circle` / `Squircle`）在 Haze 2.3 中仅表示边缘法线方向的**垂直截面/斜角剖面**，默认 `Circle`，并不代表 2D 平面圆角形状；因此 `ChannelFilterComponents.kt:232-233` 使用 `buttonStyle(SurfaceProfile.Circle)` 搭配 `RoundedCornerShape(16.dp)` 本身不算光学轮廓错误，真正的问题是 `16.dp` 未走 `AppShapes.Large`，且全项目均未调用 `GlassStyle.shape()`（默认 `GlassDefaults.continuousShape`）。
   - `FollowedSplitContent.kt:134` 自定义 `RAIL_HEADER_SHAPE = RoundedCornerShape(14.dp)`（14dp 未进入 `AppShapes` 档位）；`FloatingGlassHeader.kt:376` 的 `RoundedCornerShape(height / 2)`、`SiteSwitcherPill.kt:410` 的 `RoundedCornerShape(50)` 也为手写圆角。
   - `AppDropdownMenu` 默认 `shape = MenuDefaults.shape`、`AppAlertDialog` 默认 `AlertDialogDefaults.shape`、`AppModalBottomSheet` 默认 `BottomSheetDefaults.ExpandedShape`（`AppModalOverlays.kt:325/503/712`）。其中 `ChannelVideoComponents.kt:418`、`DetailScreen.kt:815`、`FollowedScreen.kt:741` 的菜单未显式传 `shape`，沿用 Material 默认圆角，与 `AppShapes` 档位及 `GlassStyle` 默认连续圆角不统一。

2. **采样源内动画清单补全（第二轮之后新发现的具体位置）**
   - `StatsScreen.kt:98-102`：加载态 `StatsSkeleton` 内的 `SkeletonBlock`（`:761`）使用 `shimmerPlaceholder()` 无限动画，位于 `hazeSource` 子树。
   - `DownloadsScreen.kt:397`：源为下载列表，`:1006` 每个任务以 `LinearProgressIndicator(progress = { task.progress })` 随下载进度刷新，位于 `hazeSource` 子树，下载进行中会持续驱动源重绘。
   - `HistoryScreen.kt:168`：源为历史列表，`:663` 封面加载中的 `shimmerPlaceholder()` 无限动画位于源内。
   - `FavoritesScreen.kt:243`：源包住 `AnimatedContent`（`:231`）与 `Crossfade`（`:342`）页面过渡动画。
   - `VideoHubNavigation.kt:191`：悬浮底栏把**整个 `NavHost`** 设为 `hazeSource`（`state = hazeState`），首页轮播自动翻页（每 5 秒）、骨架 shimmer、下拉刷新、页面过渡等任意页面动画都会触发底栏玻璃重采样，即使动画区域并不在底栏后方。

3. **下拉菜单液滴展开的“锚点比例起点”实际不生效（低优先级视觉）**
   - `AppModalOverlays.kt:759-783` 的 `startScaleX` / `startScaleY` 依赖 `contentSize` 与 `anchorBoundsInRoot` 计算，但 `animateFloatAsState` 在首次组合时 `contentSize == IntSize.Zero`，初始值被固定为回退值 `0.72f / 0.56f`；`onSizeChanged { contentSize = it }`（`:815`）触发重组时 `appeared` 已为 `true`、目标值已是 `1f`，`animateFloatAsState` 不会重新取起点。实际展开起点恒为回退值，与注释“以锚点实际宽高比为起点”不符。

---

## 9. 对照 Haze 2.3 文档核查的不规范用法

依据 Haze 2.3.0 官方文档（`docs/core-concepts.md`、`docs/effects/glass/index.md`、`docs/effects/glass/containers.md`、`docs/blur/usage.md`、`docs/performance.md`）逐项核对，补充以下与文档约定不一致或未接入的用法：

1. **未使用 `GlassStyle.shape()`，默认 16dp 连续圆角与外部 `clip` 冲突**
   - 文档：`GlassStyle` 默认形状为 `GlassDefaults.continuousShape`（16dp 连续圆角）；`shape()` 支持 `RoundedCornerShape` / `CircleShape` / `ContinuousRoundedCornerShape`；外层 `Modifier.clip()` 会裁剪 Glass outline，仅在子内容需要裁剪时添加且应使用同一 shape；内置 rim / edge 按 shape 绘制；`GlassDefaults.shape` 已弃用。
   - 项目：全仓库 `shape(` 0 处、`ContinuousRoundedCornerShape` 0 处、`GlassDefaults` 0 处；所有玻璃靠外部 `.clip(AppShapes.*)` / 手写 `RoundedCornerShape` 定义轮廓，`GlassStyles.kt` 将 `rimHighlight` / `edgeOutline` / `specularIntensity` 清零以规避深色白边，再用外部 `.border` 补描边。默认 16dp 连续圆角轮廓与实际裁剪形状（`AppShapes` 8/10/12/16/20/28、`RoundedCornerShape(14.dp)`、`RoundedCornerShape(16.dp)`、`RoundedCornerShape(50)` 等）不一致。**修正说明**：`surfaceProfile` 仅控制边缘垂直截面弧度，与 2D `shape` 并非同一概念（见第 8 节第 1 条）。

2. **Style 按 identity 比较，部分样式未 `remember` / 提升**
   - 文档：`GlassStyle` “Style 按 identity 比较，因此应 `remember` 或提升；每次组合都新建 Style 会导致每个表面都被替换”；`HazeBlurStyle` “Styles you build compare by identity, so `remember` or hoist them; built-in presets compare by value”。
   - 项目：`ProfileComponents.kt:1044` 内联 `HazeBlurStyle` 未 `remember`（已确认）。`GlassStyles.kt` 八个工厂及 `SiteSwitcherPill.kt:150` 在 `remember` 外构造 `GlassStyle.regular/clear.material3(...)` 并作为 key；因 `material3()` 是 `@Composable` 扩展函数且本机缓存缺失 `2.3.0` AAR 字节码，其内部是否已做 `remember` **尚待实锤**（详见 1.5）。

3. **全部使用 `HazeInput.Sources`，未使用 `HazeInput.Backdrop`（需注意 Android 前置条件），且未配置 `retention`**
   - 文档：普通内置 Blur / Glass 表面推荐 `HazeInput.Backdrop(hazeState)`；`HazeInput.Sources` 用于需要精确 source 选择、跨窗口对齐或对实际输入应用保留策略的场景。`HazeInput.Sources` 默认 `HazeSourceRetention.KeepLastFrame`：源消失时继续绘制上次输出，可能短暂显示已移除内容像素，隐私敏感内容建议 `ClearWhenUnavailable`。
   - **Android 关键前提**：在 Android 上，原生窗口 backdrop（`RenderNode.setBackdropRenderEffect()`）**默认关闭且仍为实验特性**，必须先在挂载 Haze 节点前设置 `HazeFeatureFlags.isPlatformBackdropEnabled = true`；否则 `HazeInput.Backdrop` 仍会回退到 `hazeSource`，单独替换 API **零性能收益**，且会丢失 `HazeSourceSelection.Behind.where` 精确过滤与 `HazeSourceRetention` 控制，另外还有零尺寸层失效的已知边界。
   - 项目：`HazeInput.Backdrop` 0 处，`HazeFeatureFlags` 0 处，`HazeInput.Sources(` 19 处，`HazeSourceRetention` 0 处；所有页面顶栏/底栏/浮层/卡片玻璃均为 source-backed，尚未评估 `ClearWhenUnavailable` 在应用锁、防截屏等场景下的残留表现。

4. **未启用或评估 `inputSharing`（默认 `Never`），同源多效果逐效果重放源**
   - 文档：默认每个通过 `HazeInput.Sources` 采样某源的效果在源内容变化时都会重放源内容；实验性的 `HazeInputSharing.Auto` / `Always`（仅 Android 复用渲染）可把源只渲染一次到离屏图层并复用，但需考虑裁剪/outsets、每个活跃全屏共享源约 25–33 MiB 峰值 GPU 内存、`Auto` 每次绘制重新判定等代价。
   - 项目：`inputSharing` / `HazeInputSharing` 0 处；同源多效果普遍存在（如 `pageHazeState` 同时被顶栏 `hazeBlur`、`SiteSwitcherPill`、`GlassButtonGroup` / `GlassIconButton` 采样；`rootHazeState` 被多层浮层采样；`cardHazeState` 被 `ProfileComponents` 两处 `hazeBlur` 采样；`FloatingGlassDock` 外层胶囊与透镜采样同一 `hazeState`），所有源变化都会按消费者数量逐个重放。

5. **精化 `HazeSourceSelection` 每次调用新建，未 hoist / `remember`**
   - 文档：精化 selection 按 base selection 与 predicate 比较，只有同一 lambda 实例或相等的函数引用才相等；两个函数体相同的 `where { }` 字面量并不相等，多个效果共享时应 hoist 或 `remember`；容器成员合并也要求相同 selection。
   - 项目：`InWindowOverlayHost.kt:225-232` 的 `overlayHazeInput()` 每次调用都新建 `HazeSourceSelection.Behind.where { meta -> ... }`，共 4 处调用点（`AppModalOverlays.kt:468/676/861`、`VideoPreviewDialog.kt:417`），未 `remember` / 提升，多个浮层之间也不共享同一 selection 实例。

6. **`hazeGlassContainer` 用法与文档不一致：单成员容器，真正相邻的玻璃未入容器**
   - 文档：容器用于把相邻的多个 `hazeGlass` 成员合并为一个形状；成员需共享相同 input / selection / optics / surfaceProfile / performance mode / `expandLayerBounds`（Regular 与 Clear 永不合并），每簇最多 4 个成员；Lazy 布局需在容器前加 `clipToBounds()` 并传 `scrollState`；容器统一使用最大最短边作为光学尺寸，且每个合并簇需额外持有一个屏幕尺寸层（`Haze 2.3.0`）。
   - 项目：仅 `FloatingGlassHeader.kt:383` 一处 `hazeGlassContainer`，挂载在 `Row` 自身且 `Row` 自己只有一个 `hazeGlass`（子项 `GlassGroupIconButton` 无 `hazeGlass`），合并 0 对节点反而多一层容器开销；真正相邻的玻璃（`ChannelFilterComponents` 筛选行多个 `FilterDropdown` 各自 `hazeGlass`、`SiteSwitcherPill` 与 `GlassButtonGroup`、`FollowedScreen` 的 `FollowedSitePreferenceToggle` 与 `GlassButtonGroup`）均未放入容器。

7. **未接入 Glass 无障碍设置（注意 Android 平台边界）**
   - 文档：Haze 不读取平台无障碍设置，需要把 `reduceTransparency` / `increaseContrast` / `showBorders` 映射为 `GlassAccessibilitySettings` 并通过 `LocalGlassAccessibilitySettings` 提供；`reducedTransparencyFallbackColor` 等也需自行配置。
   - 项目：`GlassAccessibilitySettings` / `LocalGlassAccessibilitySettings` 0 处。**补充说明**：Android 无 iOS 那样的统一 `reduceTransparency` 公共 API，落地时需区分平台可读取信号（如高对比度偏好）与应用内已有档位（`LiquidGlassMode.NONE`）。

8. **顶栏 Progressive Blur 未按文档评估 `mask` 替代**
   - 文档：若只是淡出效果不透明度，用 `mask` 代替 progressive blur 通常更省；progressive blur 只用于模糊强度本身需跨表面变化的场景；Android 13+ progressive 每侧最多采样 150px。
   - 项目：`FloatingGlassHeader.kt:207-214` 使用 `HazeProgressive.verticalGradient(startIntensity = 1f, endIntensity = 0f)`，同一节点 `:225-237` 又叠 8 阶 `fadeBrush` 渐变遮罩；全项目 `mask(` 0 处。

9. **未使用 `GlassStyle` 交互响应与 style 块内 Snapshot 状态更新路径**
   - 文档：Glass 交互为 opt-in 视觉响应（`pressed` / `hovered` / `focused` 写在 `GlassStyle` 中，`interactionSource` 传给 `hazeGlass`）；Style 块在表面解析时运行并处于 snapshot 观察下，读取动画值可在下一帧直接更新节点而无需重组 `hazeGlass` 调用点。
   - 项目：`GlassStyles.kt` 无 `pressed` / `hovered` / `focused` 块，所有 `hazeGlass` 调用均未传 `interactionSource`；按压/抬起/切站反馈由 `elasticPress`、`graphicsLayer`、外部 `.background` 和组合期状态读取实现（如第 7 节 `SiteSwitcherPill`），文档提供的无重组更新路径未使用。

---

## 10. 复核补充与版本演进备注（2026-12-29）

1. **Compose 硬件 `shadow(...)` 与 Haze `edgeShadow(...)` 双重阴影叠加（补充遗漏）**
   - `FloatingGlassDock.kt:429`、`FloatingGlassHeader.kt:306/384`、`SiteSwitcherPill.kt:431/466`、`ChannelFilterComponents.kt:239`、`AppModalOverlays.kt:458/666/851`、`VideoPreviewDialog.kt:409` 等玻璃节点同时使用了外层 `Modifier.shadow(...)` 与 `GlassStyle` 内的 `edgeShadow(...)`，导致双份阴影绘制开销及潜在的双边缘光晕。

2. **Haze 2.3.0 环境兼容性核对**
   - Haze 2.3.0 最低要求 `compileSdk 37.1`；`app/build.gradle.kts:49-53` 已配置 `compileSdk { version = release(37) { minorApiLevel = 1 } }`，满足要求。

3. **导航框架演进备注（`navigation-compose` 与 Navigation 3）**
   - `gradle/libs.versions.toml` 当前因预测性返回手势问题将 `navigation-compose` 锁在 `2.9.8`（2.10+ 改用 `navigationevent` 后实机不再跟手）。
   - Google 已于 2026 年正式推出 **Navigation 3**（将返回栈交由开发者通过 `SnapshotStateList` 直接管理，原生支持多栈与手势动画），传统 Navigation 2.x 后续主要以维护稳定为主，不再做架构级重写；因此锁定 `2.9.8` 属于短期止血取舍，中长期可结合大重构节奏评估迁移至 Navigation 3，而非等待 Navigation 2.x 体系内修复。

4. **系统“减弱动效”（`ANIMATOR_DURATION_SCALE == 0f`）备注（暂不介入）**
   - 核查确认全仓库未读取 `Settings.Global.ANIMATOR_DURATION_SCALE` 对 `shimmerPlaceholder`、果冻拉伸、Tab 切换动画等无限/弹性动效做降级。
   - **口径说明**：`ANIMATOR_DURATION_SCALE` 对应的是系统「移除动画 / 减弱动效」无障碍设置（面向前庭敏感/易晕动用户或开发者选项关闭动画场景），**并非色盲/色彩无障碍支持**（色盲支持通常涉及对比度与非纯色语义标识）。当前优先级低，**暂时不介入**，仅作备忘记录。
