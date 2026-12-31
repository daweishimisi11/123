# v3.0.0-glass 液态玻璃分批修复计划

- **依据报告**：[液态玻璃掉帧与视觉一致性排查报告（已对照 v3.0.0-glass 修正）](../../audits/v2.4.5-glass-liquid-glass-audit/glass-performance-and-visual-audit.md)
- **基线版本**：`release/v2.4.5-glass` @ `e7375e95`（tag `v3.0.0-glass`）
- **目标**：在不未经确认削弱 `ULTRA` 档光学观感的前提下，分 6 批完成「真实帧率基线复测 → 真实 Bug / 缓存修复 → 高频重组治理 → 源内动画隔离 → 视觉与圆角/阴影统一 → 高阶实验与组件层收口」。
- **操作入口**：极简复制版提示词见 [PROMPTS.md](./PROMPTS.md)。

---

## 0. 全局硬性约束与已拍板决策（所有批次必读）

1. **前置规范**：涉及 Haze / 玻璃改动前，先阅读 [haze-glass-guide](../../../.agents/skills/haze-glass-guide/SKILL.md) 与 [AGENTS.md](../../../AGENTS.md)。
2. **观感红线**：未经用户明确确认，**严禁削弱 `ULTRA` 档光学参数**（`refractionDetailIntensity`、`refractionFoldStrength`、`ambientResponse`、`chromaMultiplier`、模糊半径等）。
3. **安全与弹窗红线**：
   - 保持 `texture_view`，禁止改回 `SurfaceView`；
   - 业务弹窗/菜单/抽屉统一走 `AppModalOverlays.kt`（禁止裸调原生 `AlertDialog` / `ModalBottomSheet` / `DropdownMenu` / `Dialog` / `Popup`，仅 `ui/lock/AppLockGate.kt` 与 `AppModalOverlays.kt` 例外）；
   - 改动弹窗后运行：`git grep -n -E "(^|[^A-Za-z0-9_])(AlertDialog|ModalBottomSheet|DropdownMenu|ExposedDropdownMenu|TooltipBox|Dialog|Popup)\s*\(" app/src/main/java`。
4. **已拍板的产品/视觉决策（无人值守直接执行，无需再次询问）**：
   - **`bannerStyle`（Batch 2）**：**接入 `AppSnackbar.kt`**，将底部提示条升级为液态玻璃胶囊（需传入 `hazeState` / `LocalOverlayHazeState` 并对齐文字与图标配色——因 `bannerStyle` 当前用 `inverseSurface` 底，需配 `onInverseSurface` 或调整为 `surfaceContainerHigh` 语义底；`NONE` 档回退实色）。
   - **阴影真源（Batch 5）**：**统一使用外层 `Modifier.shadow`**，将仍非透明的 `GlassStyle.edgeShadow` 清零（对齐 `AppDropdownMenu` 在 `78b24bf3` 的先例），消除剩余双重阴影。
   - **统计页 `StatsScopeSwitcher`（Batch 5）**：**移除列表内大号拟态分段条**；`ProfileComponents.kt:447` 点击某个空间的「今日观看」默认进入**该空间自身**统计，同时在 `StatsScreen` 的 `FloatingGlassHeader` `actions` 槽位新增一个**紧凑小玻璃胶囊**（复用 `WorkspaceSwitcherChip` 风格与 `AppDropdownMenu`）用于在「各空间 / 全部合并」之间切换（单独的合并统计总览入口与摘要卡片留待后续产品需求再评估，不借机大改个人页布局）。
   - **大文件拆分边界**：由执行 agent 按 `AGENTS.md` 多因素标准**自行评估，仅做最必要的局部拆分**（不硬拆；拆分与改行为严格分两笔 commit）。
   - **Batch 6（P3）边界**：无人值守阶段**仅产出 `GlassSurfaces.kt` 收口草案与单变量 benchmark 对比数据**，不自动合入破坏性架构重构。
   - **本地校验与推送/CI**：`.github/workflows/ci.yml` 已配置为同时触发 `main` 与 `release/**`；因此**本地按 `android-ci-release` 分级表只跑必要最小校验**（UI 改动跑 `compileDebugKotlin lintDebug`，纯文档跳过 Gradle），每批校验通过并提交后允许**自动 push 到 `origin/release/v2.4.5-glass`**（严禁 `--force`）。
5. **原子提交**：不同目的改动拆分为多笔独立简体中文 Conventional Commits，严禁 `git add -A` / `git add .`。
6. **进度同步**：每批完成后，同步在本文件「状态总览」中标记完成状态、commit 哈希、验证结果与真机结论（如有）。

---

## 1. 批次规划与状态总览

| 批次 | 优先级 | 建议会话方式 | 是否需真机 | 当前状态 |
| --- | --- | --- | --- | --- |
| **Batch 1** | P0-A | 独立对话 | **必须**（release/benchmark 测帧） | 已完成（脚本 `31afa6c` + [基线报告](../../baselines/v3.0.0-glass/benchmark-gfxinfo-baseline.md)：`combined` ULTRA 3.66%→3.30% / p95 29→27ms；`home_scroll` 1.8% / 0 miss；`chrome_interact` 为最大热点；`profileinstaller:1.4.0` 已传递打入，自有 Baseline Profile 建议 Batch 5 后补） |
| **Batch 2** | P0-B | 独立对话 | 可选（深浅色抽检联想面板/菜单） | 已完成（`1d29b58`/`24806d3`/`86d5667`/`dba678d`/`49e3a28` + Round 1 `99a643b`/`82ebbd1` + Round 2 `3eec537`；用户确认已通过独立子 agent 真机验收；后续补齐 `b618bbe` 全局 `AppSnackbarHost` 兄弟 `hazeState` 与 `3d70f9d` 深色提示条底色可读性；`compileDebugKotlin`/`lintDebug` 通过） |
| **Batch 3** | P1-A | 独立对话 | **建议**（切站跟手与弹窗列表复测） | 已完成（`08fc82c`/`0602652`/`54f9810`：`SiteSwitcherPill` 后移读取阶段与 `graphicsLayer` 透镜、`HomeScreen` 轮播指示点下沉 `Canvas`、`InWindowOverlayHost` 单层重组隔离与 `key(entry.id)`；`FloatingGlassDock` 评估保留 `.layout` 避免非等比缩放破坏 `ULTRA` 圆角与折射；用户确认已通过独立子 agent 真机验收；后续补齐 `866bbf0` `NONE` 档切站选中图标对比度；`compileDebugKotlin`/`lintDebug`/单测与裸调用扫描通过） |
| **Batch 4** | P1-B | 独立对话 | **建议**（切 Tab / 频道搜索 / 底栏切换） | 已完成（`1ab6399`/`12dbd2d`/`4ea2f67`/`130e358`：`ChannelScreen` 单顶栏化、`AppBottomBar` 形变平滑淡出、`shimmerPlaceholder` 随 `LocalTabActive` 暂停（覆盖 `Stats`/`History`/`FollowedSplitContent`）且隐藏 Tab 跳过后台 `measure`、`ProfileScreen` 视差进度经 `derivedStateOf` 钳位收敛重绘；`InWindowOverlayHost` 根源保留顶/底栏以保证菜单折射连续性，`DownloadsScreen` 进度条实为确定性 lambda 暂缓改动；用户确认已通过独立子 agent 真机验收；`compileDebugKotlin`/`lintDebug` 与裸调用扫描通过） |
| **Batch 5** | P2 | 独立对话 | **必须**（深浅色阴影/圆角/材质核验） | 已完成（`a33d13e`/`ee545bb`/`db71f06`/`d0fe671`/`84622ed`：清零全部非透明 `edgeShadow` 统一外层阴影真源；菜单 0.16f 浅色底并入 `menuStyle`、筛选激活态改用 `tintedGlassStyle`、顶栏模糊移除重复实色 `backgroundColor` 并补强深色频道副文投影、修复 `ProfileComponents` `NONE` 档跳过 `hazeBlur`；`AppModalOverlays`/手写圆角收口至 `AppShapes`（新增 `Badge`/`SheetTop`）；`StatsScreen` 移除列表分段条、默认进入当前空间自身统计并在顶栏新增 `StatsScopeChip` 玻璃胶囊切换各空间/全部合并；移除 `GlassButtonGroup` 单成员 `hazeGlassContainer`；用户确认已通过独立子 agent 深浅色真机验收；后续补齐 `ea17c76` `NONE` 档残留收口、`6043037` 胶囊中性玻璃统一及 `0e466ac` 顶栏 16 阶 smootherstep 纯渐变遮罩；`compileDebugKotlin`/`lintDebug`/弹窗与 `edgeShadow` 扫描通过） |
| **Batch 6** | P3 | 按需独立对话 | **必须**（仅基准对比实验项） | **Step 1 + Step 2 已落地**（`6ccf765` / `88303a9` / `af115b6`，后续 `2e730f5` 将 `GlassSurfaces.kt` 迁至 `ui/components/`、`61ef1de` 显式补齐 `STANDARD` 档 `chromaMultiplier`；[收口文档](../../designs/v3.0.0-glass-batch6/glass-surfaces-consolidation.md) + [复测与 Haze 2.3 实验报告](../../baselines/v3.0.0-glass/batch6-haze23-experiments.md)：完成 11 个业务文件/16 处 `.hazeGlass` + 2 处 `.hazeBlur` 迁移并修复 `ProfileComponents` 封面角标 `NONE` 档回退；`FloatingGlassDock`/`SiteSwitcherPill`/`SettingsGlassPicker` 按 Step 3 边界保留定制；无障碍/减弱动效按产品决策不做；Perfetto 追踪见文末「后续待办」） |

> 原则：不需要把 14 个小项拆成 14 个对话，但也不要全塞进一个对话；按上表 **5 个主批次 + 1 个可选批次** 各自开全新对话，每批内按职责拆成多笔原子提交，既避免上下文稀释，又保持每批可独立审阅与回滚。

---

## 2. 各批次详细任务与验收标准

### Batch 1 — Release / Benchmark 帧率基线复测（P0-A）

- **范围**：
  - `benchmark/src/main/java/com/av123/video/benchmark/`（包名已隔离为 `com.av123.video.glass.benchmark`，默认关闭防截屏）
  - 必要时补充可复用的本地 `gfxinfo` / Macrobenchmark 帧耗时采集脚本或报告记录（落盘到 `docs/baselines/` 对应版本目录）
  - 评估引入 `androidx.profileinstaller` 与基础 Baseline Profile（仅出评估结论与方案，未获确认前不强改正式构建）
- **核心任务**：
  1. 在 `isDebuggable = false` 的 `benchmark` 包上实测 `ULTRA` / `STANDARD` / `NONE` 三档：首页长滑、横向切站、顶/底栏交互的帧数、Janky%、p50、p95；
  2. 记录与原 debug 数据（`ULTRA` 11.76% / p95 44ms、`STANDARD` 8.38% / 42ms、`NONE` 6.1% / 27ms）的差异，剥离 debug JIT 干扰；
  3. 基于实测结论判断后续 Batch 3 / 4 的重点优化顺序（尤其是 `NONE` 档自身耗时与 `ULTRA - NONE` 净差值）。
- **禁止事项**：本批**不修改**任何业务 UI / Haze 光学渲染代码。
- **验收与提交**：
  - 若新增 Macrobenchmark 用例，跑通 `:benchmark:compileDebugKotlin` 或对应编译任务；
  - 将三档实测表与环境信息写入 `docs/baselines/`，单独提交。

---

### Batch 2 — 真实自采样、缓存核验与低成本 Bug 修复（P0-B）

- **范围**：
  - `ui/screens/search/SearchScreen.kt`
  - `ui/screens/profile/ProfileComponents.kt`
  - `ui/components/InWindowOverlayHost.kt`
  - `ui/theme/GlassStyles.kt`、`ui/components/AppSnackbar.kt`（先核对 `bannerStyle` 取舍）
  - `ui/components/SiteSwitcherPill.kt`（仅 `liftedLensBase` 缓存核验）
  - `ui/navigation/TopLevelTabHost.kt`（仅 `mountedRoutes` 副作用修正）
  - `ui/components/AppModalOverlays.kt`（仅下拉菜单液滴展开 `startScaleX/Y` 起点修正）
- **核心任务（建议按 4–5 笔原子 commit 拆分）**：
  1. **`SearchScreen` 源内自采样与联想面板**：
     - 将 `SearchIdlePageContent` 内的 `SiteSwitcherPill`（`:579`）、`SearchSuggestionsPanel`（`:589`）以及 `SearchResults` 内的 `SiteSwitcherPill`（`:889`）移出 `pageHazeState` 的 `hazeSource`（`:252`），保证玻璃节点与采样源为兄弟关系（不破坏搜索结果滚动体验）；
     - `SearchSuggestionsPanel`（`:629`）改用 `GlassStyles.menuStyle`（而非 `buttonStyle`），移除 `hazeGlass` 后的 `0.72f/0.82f` 高不透明度 `.background`（改为在样式或受控 tint 内表达），将面板内 `LinearProgressIndicator`（`:675`）与玻璃背景分离。
  2. **Style 与 `HazeSourceSelection` 缓存**：
     - 验证 `GlassStyle.regular/clear.material3(...)` 在 Haze `2.3.0` 中的对象引用稳定性（通过 `===` 日志或 AAR 字节码确认）；若确未内部 `remember`，改为 `remember { GlassStyle { ... } }` 消除每帧替换；
     - 将 `ProfileComponents.kt:1044` 的内联 `HazeBlurStyle` 提升为 `remember { HazeBlurStyle { ... } }`；
     - 将 `InWindowOverlayHost.kt:225` 的 `overlayHazeInput()` 内 `HazeSourceSelection.Behind.where { ... }` 按 `layerZIndex` 缓存，避免 4 处浮层每次重组新建 lambda。
  3. **死常量与死样式收口**：
     - `GlassStyles.kt:219/250` 改用 `GlassStyleTokens.BUTTON_BLUR_STANDARD/ULTRA`（若 `10/14dp` 与 `8/11dp` 观感有差异，先保留当前实际值并同步更新 token，避免擅自改变观感）；
     - 对零调用的 `bannerStyle`（`:672`）：按第 0 节已拍板决策接入 `AppSnackbar.kt:115`（对齐文字/图标配色及 `NONE` 档实色回退）。
  4. **低成本状态/动效缺陷**：
     - `TopLevelTabHost.kt:241-243` 将 `mountedRoutes.add(activeRoute)` 移出组合体（例如 `mutableStateListOf` + `LaunchedEffect` 或确保无组合期副作用）；
     - `AppModalOverlays.kt:759-783` 修复下拉菜单液滴展开 `startScaleX/Y` 在首次 `contentSize == IntSize.Zero` 时锁死为回退值的问题。
- **验收与提交**：
  - 跑 `.\gradlew.bat compileDebugKotlin lintDebug --console=plain`（若改逻辑补相关单测）；
  - 弹窗裸调用扫描无新增残留；
  - 若连接真机：检查搜索空态/结果态切站胶囊与联想面板深浅色外观无透明异常、无闪烁，长菜单展开自然。

---

### Batch 3 — 高频重组与每帧重绘治理（P1-A）

- **范围**：
  - `ui/screens/home/HomeScreen.kt`
  - `ui/screens/channels/ChannelsScreen.kt`
  - `ui/components/SiteSwitcherPill.kt`
  - `ui/navigation/FloatingGlassDock.kt`（仅评估 `.layout` 改 `graphicsLayer`，不削弱光学效果）
  - `ui/components/InWindowOverlayHost.kt`（`OverlayEntry.content` 局部化更新）
- **核心任务（建议按 3 笔原子 commit 拆分）**：
  1. **切站与 `SiteSwitcherPill` 读取阶段后移**：
     - `HomeScreen.kt:295`、`ChannelsScreen.kt:316` 改为向 `SiteSwitcherPill` 传 `selectionFractionProvider: () -> Float`，避免父页面跟手横滑时逐帧重组；
     - `SiteSwitcherPill.kt:370-405` 将 `lift.value`、`lensCenterX.value`、`jellyScaleX/Y.value`、`pillOvershootPx.value` 移出组合体至布局/绘制/图层阶段，透镜 `:466-479` 改用 `graphicsLayer` 替代每帧改 `.width/.height`；
     - `SiteSwitcherPill.kt:240` `LaunchedEffect` 去掉高频 `clampedFraction` key，改用 `snapshotFlow` 监听。
  2. **首页轮播指示点下沉**：
     - `HomeScreen.kt:721-722` 将 `pagerState.currentPage` 与 `animateDpAsState` 下沉到独立子 Composable 或绘制阶段，避免轮播翻页带动整行重组。
  3. **浮层宿主局部更新**：
     - `InWindowOverlayHost.kt:135/425` 优化 `OverlayEntry.content` 订阅范围，使单个活跃浮层更新内容时仅重组自身层，不触发整栈宿主重组。
- **验收与提交**：
  - 跑 `.\gradlew.bat compileDebugKotlin lintDebug --console=plain`（若有 `SiteSwitcherPill` / `Overlay` 单测一并跑通）；
  - 真机重点验证：首页/分栏横滑切站丝滑度、按压拖拽果冻透镜动画无跳变/偏移、多层弹窗叠加（如菜单+对话框）交互与关闭正常、应用锁覆盖无回归。

---

### Batch 4 — 源内动画隔离、双顶栏消除与底栏/常驻 Tab 优化（P1-B）

- **范围**：
  - `ui/screens/channels/ChannelScreen.kt`
  - `ui/navigation/AppBottomBar.kt`
  - `ui/navigation/TopLevelTabHost.kt`
  - `ui/screens/profile/ProfileScreen.kt`、`ProfileComponents.kt`
  - `ui/screens/downloads/DownloadsScreen.kt`、`ui/screens/stats/StatsScreen.kt`、`ui/screens/history/HistoryScreen.kt`、`ui/screens/followed/FollowedScreen.kt`、`FollowedSplitContent.kt`
- **核心任务（建议按 3–4 笔原子 commit 拆分）**：
  1. **`ChannelScreen` 单顶栏化**：消除 `Crossfade`（`:567`）切换普通态/搜索展开态时同时挂起两套含 `hazeBlur` 的完整 `FloatingGlassHeader`（改为单套顶栏容器，仅内部槽位做切换动画）。
  2. **`AppBottomBar` 形变平滑过渡**：消除 `clampedMorph >= 0.98f`（`:165`）由实色 `Surface` 突切到 `FloatingGlassDock` 的材质跳变（按 morph 进度做 alpha/平滑混合）。
  3. **隐藏 Tab 降耗**：配合 `LocalTabActive` 暂停非活跃页的 `shimmerPlaceholder` 等无限动画；评估避免隐藏 Tab 在数据流更新时执行完整 `measure`（`:291`）。
  4. **高开销源内动画评估与隔离**：结合 Batch 1 实测数据，优先处理收益最高的点位（`ProfileComponents` 卡片光晕视差与 `InWindowOverlayHost` 根源是否排除顶/底栏玻璃；`DownloadsScreen` 活跃下载进度条；`StatsScreen` / `HistoryScreen` / `FollowedSplitContent` 骨架 shimmer）。若某项涉及大幅结构改动且实测收益微小，明确记录“暂缓”理由，不强改。
- **验收与提交**：
  - 跑 `.\gradlew.bat compileDebugKotlin lintDebug --console=plain`；
  - 真机验证：频道页搜索展开/收起顶栏无重影、设置中开关「悬浮底栏」过渡顺滑、切 Tab 返回保留滚动位置、个人页滚动视差正常且无闪烁。

---

### Batch 5 — 视觉统一：去双重阴影、去额外底色、圆角与容器收口（P2）

- **范围**：
  - `ui/theme/GlassStyles.kt`、`ui/theme/Shapes.kt`
  - `ui/components/FloatingGlassHeader.kt`、`SiteSwitcherPill.kt`、`WorkspaceSwitcherChip.kt`、`AppModalOverlays.kt`、`VideoPreviewDialog.kt`
  - `ui/navigation/FloatingGlassDock.kt`
  - `ui/screens/channels/ChannelFilterComponents.kt`、`ChannelVideoComponents.kt`
  - `ui/screens/followed/FollowedScreen.kt`、`FollowedSplitContent.kt`
  - `ui/screens/search/SearchScreen.kt`
  - `ui/screens/downloads/DownloadsScreen.kt`、`ui/screens/detail/DetailOfflineSheet.kt`、`DetailScreen.kt`
  - `ui/screens/stats/StatsScreen.kt`、`ui/screens/storage/StorageScreen.kt`
- **核心任务（建议按 4 笔原子 commit 拆分）**：
  1. **统一单一阴影真源（消除剩余双重阴影）**：按第 0 节已拍板决策统一保留外层 `Modifier.shadow`，将 `GlassStyle` 剩余非透明 `edgeShadow` 清零，处理：`FloatingGlassDock:429`、`FloatingGlassHeader:307/384`、`SiteSwitcherPill:433/468`、`WorkspaceSwitcherChip:131`、`ChannelFilterComponents:164/347`、`SearchScreen:409/644`、`AppModalOverlays:460/668`、`VideoPreviewDialog:409`、`FollowedScreen:727`、`FollowedSplitContent:744/854`。
  2. **统一底色叠加与顶栏遮罩**：
     - 将 `AppModalOverlays.kt:866` 浅色菜单 `0.16f` 底色并入 `GlassStyles.menuStyle`；
     - 将 `ChannelFilterComponents.kt:178/361` 激活态 `activeTint` 并入 `tintedGlassStyle` 或统一胶囊高亮；
     - 评估 `FloatingGlassHeader.kt:195-234` 去掉与 `fadeBrush` 重复的 `backgroundColor`，并真机对比 `mask` 替代 progressive blur 的通透感（不满意则保留 progressive）。
  3. **圆角体系与默认菜单形状统一**：
     - 对齐 `AppModalOverlays.kt:325/503/712` 默认形状与 `AppShapes`，并检查 `WorkspaceSwitcherChip:157`、`ChannelVideoComponents:431`、`DetailOfflineSheet:324`、`DetailScreen:914`、`FollowedScreen:753`；
     - 收口手写圆角：`ChannelFilterComponents:74/338`（18dp/16dp）、`FollowedSplitContent:134`（14dp）、`DownloadsScreen:882-883/906/932`（10/14/5dp）、`DetailOfflineSheet:381/422`（10/5dp）、`StorageScreen:261`（24dp）；
     - 按第 0 节已拍板决策重构 `StatsScreen.kt:245-315`：移除列表内 `StatsScopeSwitcher` 拟态分段条，从 `ProfileComponents.kt:447`「今日观看」默认进入**当前空间**统计，并在 `StatsScreen` 的 `FloatingGlassHeader` `actions` 槽位新增紧凑小玻璃胶囊（复用 `WorkspaceSwitcherChip` 风格与 `AppDropdownMenu`）用于切换各空间 / 全部合并；
     - 评估在 `GlassStyles` 传显式 `shape` 对齐外部 `clip`。
  4. **`hazeGlassContainer` 合理化**：清理 `FloatingGlassHeader.kt:383` 单成员容器（或拆为多成员合并）；基于 Batch 1 基准决定是否把 `VideoFilterRow`（筛选胶囊 + `FilterResetCircleButton`）及顶栏相邻胶囊并入同一容器。
- **验收与提交**：
  - 跑 `.\gradlew.bat compileDebugKotlin lintDebug --console=plain` 与原生弹窗裸调用扫描；
  - **必须真机深浅色双模式截图对比**（重点核验圆形按钮 12/3/6/9 点无白线伪影、顶底栏通透度一致、菜单/弹窗投影不过黑不双晕、44dp 小按钮边缘无锯齿）。

---

### Batch 6 — 组件层收口与 Haze 2.3 高阶实验（P3，可选后置）

- **前提**：Batch 1–5 完成且已具备稳定的 benchmark 复测数据。
- **范围与任务**：
  1. 设计并逐步落地 `ui/theme/GlassSurfaces.kt`（或 `AppGlassBar` / `AppGlassPill` / `AppGlassSheet`），将业务侧散落的 `.hazeGlass` / `.hazeBlur` 收拢为单一真源；
  2. 单变量 A/B 基准对比以下 Haze 2.3 能力（每项保留实测数据后再决定去留）：
     - `HazeSourceRetention.ClearWhenUnavailable`（应用锁 / 隐私场景）；
     - `HazeInputSharing.Auto`（重点监测每个活跃全屏共享源 +25–33 MiB GPU 内存）；
     - `HazeFeatureFlags.isPlatformBackdropEnabled` + `HazeInput.Backdrop`（实验特性，核验零尺寸层与 `where` 过滤缺失影响）；
     - `GlassStyle` 交互态 `pressed` / `hovered` / `focused` + `interactionSource`；
     - `GlassAccessibilitySettings`（映射 `LiquidGlassMode.NONE` 与系统高对比度偏好）。
  3. 长期评估迁移 `Navigation 3`（替代锁定在 `2.9.8` 的 `navigation-compose`）；“减弱动效”（`ANIMATOR_DURATION_SCALE`）维持低优先级备忘。

---

## 3. 建议的真机复测与独立验证子 agent 策略

- **Batch 1**：主力本身就是真机测帧，直接在主对话执行，无需额外子 agent。
- **Batch 2**：纯编码 + 编译/lint 扫描为主，若已连真机可按需拉起独立验证子 agent 抽检。
- **Batch 3 / 4**：编码校验并提交后，若已连接真机，由主对话**直接拉起独立验证子 agent**（按 [PROMPTS.md](./PROMPTS.md) 文末提示词）验收切站跟手、多层弹窗、单顶栏切换与底栏形变；未连接真机则标记待验收。
- **Batch 5（必测）**：编码校验并提交后，由主对话**直接拉起独立验证子 agent**做深浅色全量截屏核验（圆形切点白线、顶底栏一致性、双重阴影与 44dp 按钮边缘）。
- **Batch 6**：主对话直接跑单变量 benchmark 对比，收尾如需视觉核验可按需拉起独立验证子 agent。
- **每次重测命令备忘**：
  - 深色 / 浅色：`adb shell cmd uimode night yes` / `no`
  - 截屏：`adb shell screencap -p /sdcard/x.png` 后 `adb pull`（禁止 PowerShell `>` 重定向）
  - 崩溃检查：`adb logcat -b crash -d -t 50`

---

## 4. 后续待办（暂不执行）

- **抓取 Perfetto 帧轨迹定位 `chrome_interact`（`ULTRA` p95 40–44ms）具体 UI 录制或 GPU 渲染耗时**（仅记录，先不做；需区分切 Tab / 搜索页转场 / 浮层同帧录制开销，严禁未经确认削弱 `ULTRA` 档光学参数）。
