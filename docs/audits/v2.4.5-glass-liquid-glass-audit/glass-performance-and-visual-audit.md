# 液态玻璃掉帧与视觉一致性排查报告（已对照 v3.0.0-glass 修正）

- **当前核对基线**：`release/v2.4.5-glass` @ `e7375e95`（tag `v3.0.0-glass`）
- **原报告基线**：`release/v2.4.5-glass` @ `7e6af07`（2026-12-28～12-29 静态走查）
- **排查方式**：`git diff 7e6af07..v3.0.0-glass` 变更对比 + 全仓库 `git grep` / 文件精读核验 + 既有 `gfxinfo` 记录交叉核对（本次仅更新文档，未修改业务代码）
- **排查范围**：Haze 2.3.0 液态玻璃接入（`GlassStyles.kt`、`FloatingGlassHeader.kt`、`AppModalOverlays.kt`、`InWindowOverlayHost.kt`、`WorkspaceSwitcherChip.kt`、`SiteSwitcherPill.kt`、各页面 `hazeSource` / `hazeGlass` / `hazeBlur` 用法）、构建类型与基准配置、既有 `gfxinfo` 实测记录
- **关联文档**：
  - [液态玻璃性能后续优化待办](../../plans/liquid-glass-performance-followup/README.md)
  - [液态玻璃探索与验证记录](../../plans/v2.4.0-liquid-glass-explore/VERIFY.md)
  - [v1.9.0 代码库全面审查报告](../v1.9.0-review/code-review-report.md)

---

## 0. 结论摘要与 v3.0.0 变更核对

### 0.1 总体判断

| 类别 | 确认存在 | 部分存在 | 不存在 / 已排除 |
| --- | --- | --- | --- |
| 掉帧卡顿 | Debug 包测帧率且 release/benchmark 未复测；`hazeSource` 子树含持续动画（`SearchScreen` 已有结果态进度条与 `ChannelScreen` 列表进度条已移出） | 相邻玻璃未合并（v3.0.0 新增 `WorkspaceSwitcherChip`、`FilterResetCircleButton`）；Style 构造未完全缓存；`SiteSwitcherPill` 组合期读 `Animatable` | 手动开启 `HazePerformanceMode.Quality`、全色散；列表卡片逐个挂 `hazeGlass`；`ProfileScreen` 父容器组合期直接读滚动偏移 |
| 显示 Bug 风险 | **搜索页 `hazeSource` 内嵌套调用 `hazeGlass`**（原报告漏报，v3.0.0 范围扩大） | 外部 `clip` / `border` / `background` 叠在玻璃上（v3.0.0 新增浅色菜单 `0.16f` 底色与联想面板 `0.72f/0.82f` 高不透明度底色） | 源容器无背景；跨 Window / 未共享 `HazeState`；压在 `SurfaceView` 上；多层 `zIndex` 错乱 |
| 视觉统一 | 三种材质混用（新增 `StatsScopeSwitcher` 拟态胶囊） | Regular / Clear 参数与 `buttonStyle` / `menuStyle` 语义未收口；普通圆角与光学轮廓不一致（v3.0.0 新增 `14dp` / `18dp` / `24dp` / `5dp` 手写圆角） | `menuStyle` 与其他静止态 `surfaceProfile` 不一致（v3.0.0 已统一为 `Circle`）；`AppDropdownMenu` 双重阴影（v3.0.0 已清零 `edgeShadow`） |
| 收口方案 | `ui/theme/GlassSurfaces.kt` 与 `AppGlassBar` / `AppGlassPill` / `AppGlassSheet` 尚未落地 | 仅有 `ui/theme/GlassStyles.kt` 八个样式工厂 | — |

**总体判断**：现有掉帧数据仍全部来自 debug 包（且 `NONE` 档仍有约 6% Janky），release / benchmark 复测依然是最优先且成本最低的确认项。对照 `v3.0.0-glass` 后，原报告有 **4 项已解决需剔除**、**6 类事实/统计/行号出入需修正**，同时新引入了 **搜索联想面板源内自采样与重底色、顶栏/筛选行新增未合并玻璃控件、浅色菜单额外底色、以及多处手写圆角/拟态胶囊** 等问题。

### 0.2 对比 v3.0.0-glass 的增删改速查

| 变更类型 | 项目 | 说明 / 提交 |
| --- | --- | --- |
| **已解决（已从问题清单删去）** | `SearchScreen` 已有结果再次搜索的顶部 `LinearProgressIndicator` 在源内 | `52904f7e`：已移至 `hazeSource` 外（`SearchScreen.kt:378-383`） |
| **已解决（已从问题清单删去）** | `ChannelScreen` 列表刷新 `LinearProgressIndicator` 在源内 | `9dad0b76`：已从 `ChannelComponents`/`ChannelVideoComponents` 移至顶栏下悬浮叠加（`ChannelScreen.kt:721-738`），下拉刷新自动让位 |
| **已解决（已从问题清单删去）** | `AppDropdownMenu` 双重阴影（`shadow` + `edgeShadow`） | `78b24bf3`：`menuStyle` 的 `edgeShadow` 已设为 `Color.Transparent`（`GlassStyles.kt:546/584`） |
| **已解决（已从问题清单删去）** | `menuStyle` `surfaceProfile` 与其他静止态玻璃不一致 + 长菜单 `padding`/`verticalScroll` 顺序 | `78b24bf3`：已由 `Squircle` 统一为 `Circle`（`GlassStyles.kt:538/576`）；`AppModalOverlays.kt:844-845` 已调整顺序 |
| **有出入（已修正）** | “父子递归采样：未发现” | `SearchScreen.kt:252` 源内一直包着 `SearchResults` 的 `SiteSwitcherPill`（`:889`），v3.0.0 又新增两处 |
| **有出入（已修正）** | `ChannelFilterComponents` / `FollowedScreen` 外部 `.border(...)` 叠在玻璃上 | 两文件实测 `.border(` 为 **0 处**；实际为 `.background(activeTint)`，外部 `.border` 在 `FollowedSplitContent` / `ProfileComponents` |
| **有出入（已修正）** | `HazeInput.Sources(` 数量 | 原 `19 处` → v3.0.0 实测 **`22 处`** |
| **有出入（已修正）** | `ChannelComponents` / `StatsScreen` 的 `Surface`/`Card` 统计 | `ChannelComponents` 实为 `Surface` 6 / `Card` 0；`StatsScreen` 实为 `Card` 1 / `ElevatedCard` 5（共 6）/ `Surface` 0 |
| **有出入（已修正）** | 双重阴影清单与全篇行号、`AppLockGate.kt` 路径 | 已按 `v3.0.0-glass` 全量刷新，并修正为 `ui/lock/AppLockGate.kt` |
| **新引入（已补充）** | `SearchSuggestionsPanel`（`SearchScreen.kt:589/629`）与 `SearchIdlePageContent` 源内 `SiteSwitcherPill`（`:579`） | 源内调用 `hazeGlass` + 源内进度条、错用 `buttonStyle`、`0.72f/0.82f` 高不透明度底色叠加、双重阴影 |
| **新引入（已补充）** | `WorkspaceSwitcherChip`（`WorkspaceSwitcherChip.kt:52`） | 新增 `hazeGlass` 双重阴影、与 `GlassIconButton` 并排未入容器、`AppDropdownMenu` 未传 `shape` |
| **新引入（已补充）** | `FilterResetCircleButton`（`ChannelFilterComponents.kt:141`） | 新增独立玻璃按钮未入容器、双重阴影、`hazeGlass` 后叠 `activeTint`；新增 `SORT_MENU_CORNER_RADIUS = 18.dp` |
| **新引入（已补充）** | `AppDropdownMenu` 浅色模式叠 `.background(..., 0.16f)`（`AppModalOverlays.kt:866`） | `7d1922bf` 引入 `0.42f`，`78b24bf3` 调至 `0.16f`；仍在 `hazeGlass` 后二次调色 |
| **新引入（已补充）** | 新页面/重设计手写圆角、拟态胶囊与未指定菜单圆角 | `DownloadsScreen`（10/14/5dp）、`DetailOfflineSheet`（10/5dp + 未传 `shape` 的 `AppDropdownMenu`）、`StatsScopeSwitcher`（手写拟态胶囊）、`StorageScreen`（24dp） |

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
  - `app/build.gradle.kts` 已有 `benchmark` buildType（`initWith(release)`、debug 签名、`isDebuggable = false`），已配置独立包名 `com.av123.video.glass.benchmark`、版本后缀 `-benchmark` 与 `BENCHMARK_BUILD = true`，可与正式包、调试包同机共存。
  - `benchmark/src/main/java/com/av123/video/benchmark/StartupBenchmark.kt` 仅有 `StartupBenchmark`（`StartupTimingMetric` + `COLD` + `pressHome`，3 轮 + `CompilationMode.None`），`PACKAGE_NAME = "com.av123.video.glass.benchmark"`，**只测冷启动，不测滚动/动画帧耗时**；且 `CompilationMode.None()` 放大了冷启动耗时，不代表真实安装后的 ART 编译态。
  - 全仓库无 `baseline-prof.txt` 或 Baseline Profile 生成配置，且 `gradle/libs.versions.toml` 无 `androidx.profileinstaller`（即使后续补齐 Profile，非 Play 分发安装也需依赖 `profileinstaller` 自动安装）；CI 的 `release.yml` / `ci.yml` 不跑 benchmark，`device-tests.yml` 仅手动触发且在模拟器运行。
  - 原本地 `gfxinfo` 采集脚本已不在 `.workbuddy-ai/`，当前仓库内没有现成的帧率采集脚本。

### 1.2 `hazeSource` 子树内含持续动画（确认存在，部分已清理）

| 位置 | 源子树内的持续动画 |
| --- | --- |
| `ui/screens/home/HomeScreen.kt:175` | `hazeSource` 包住整页 `SiteHorizontalPager`：骨架 shimmer（`VideoCards.kt:83` `rememberInfiniteTransition`）、`Crossfade` 切换、下拉刷新指示器、卡片按压缩放（`VideoCards.kt:341`） |
| `ui/screens/search/SearchScreen.kt:252` | 源内仍含首次加载 `CircularProgressIndicator`（`:274`），以及 **`v3.0.0-glass` 新增**的内嵌 `SearchSuggestionsPanel`（`:589`）内部的 `LinearProgressIndicator`（`:675`）。*（原“已有结果时再次搜索的顶部 `LinearProgressIndicator`”已移出至 `:378-383`，不再位于源内。）* |
| `ui/screens/channels/ChannelScreen.kt:316`、`ChannelsScreen.kt:204` | 源内包住 `LoadingState` 骨架 shimmer（`ChannelScreen.kt:373/463`、`ChannelsScreen.kt:220`）。*（原 `ChannelScreen` 列表刷新 `LinearProgressIndicator` 已在 `9dad0b76` 移出至 `:721-738`。）* |
| `ui/screens/diagnostics/DiagnosticsScreen.kt:127` | 源内 `CircularProgressIndicator`（`:132`） |
| `ui/screens/profile/ProfileScreen.kt:231` | 源为整页 `LazyColumn`，含卡片内 shimmer 与随滚动重绘的光晕 Canvas（见 6.3） |
| `ui/screens/followed/FollowedScreen.kt:295`、`FollowedSplitContent.kt:369/471` | `FollowedScreen` 源包住 `AnimatedContent`（`:291`）与骨架 shimmer；`FollowedSplitContent` 的 `rightPaneHazeState` 源包住 `PullToRefreshBox` 与右侧列表骨架 shimmer（`:1171-1230`） |
| `ui/screens/stats/StatsScreen.kt:124` | 加载态 `StatsSkeleton` 内的 `SkeletonBlock`（`:970`）使用 `shimmerPlaceholder()` 无限动画 |
| `ui/screens/downloads/DownloadsScreen.kt:445` | 源为下载列表，任务卡片内 `LinearProgressIndicator(progress = { task.progress })`（`:1439`）随下载进度持续刷新（另 `:1156` 为已完成视频的静态观看进度条） |
| `ui/screens/history/HistoryScreen.kt:173` | 源为历史列表，封面加载中的 `shimmerPlaceholder()`（`:671`）无限动画位于源内 |
| `ui/screens/favorites/FavoritesScreen.kt:247` | 源包住 `AnimatedContent`（`:235`）与 `Crossfade`（`:346`）页面过渡动画 |
| `ui/navigation/VideoHubNavigation.kt:191` | 悬浮底栏把**整个 `NavHost`** 设为 `hazeSource`（`state = hazeState`），首页轮播自动翻页（每 5 秒）、骨架 shimmer、下拉刷新、页面过渡等任意页面动画都会触发底栏玻璃重采样，即使动画区域不在底栏后方 |
| `ui/components/InWindowOverlayHost.kt:278` | 根 `hazeSource` 包住整个应用内容（播放器、底栏透镜、切页过渡、页面级玻璃节点均在源内）；有浮层打开时，背后任何动画都会触发整屏重录，且重录内容包含页面级玻璃输出 |

已做对 / 无持续动画的源：`ProfileComponents.kt:976` 收藏封面源仅包图片，角标 `hazeBlur` 与源为兄弟节点；`v3.0.0-glass` 新增的 `StorageScreen.kt:189` 与 `StorageDetailScreen.kt:377` 页内无 shimmer / 进度条；`SearchScreen.kt:379` 与 `ChannelScreen.kt:730` 的列表刷新进度条已移出 `hazeSource`。

### 1.3 玻璃数量、面积与容器合并（部分存在，v3.0.0 新增 2 处未合并）

- **列表卡片**：`VideoCards.kt` 未使用 `hazeGlass`，未发现列表项逐个挂玻璃；列表内玻璃仅关注页吸顶条（`FollowedSplitContent.kt:753` 全部更新横条、`:863` 单创作者吸顶条），同时可见数量少。
- **相邻玻璃未合并**：
  - 频道页筛选行 `VideoFilterRow`（`ChannelFilterComponents.kt:120`）每个 `FilterDropdown`（`:357`）各自 `hazeGlass`，最多 3 个以上并排，**且 `v3.0.0-glass` 在右侧新增了独立圆形 `FilterResetCircleButton`（`:141/174`）**，均未套 `hazeGlassContainer`；
  - 顶栏 `SiteSwitcherPill`（`hazeGlass`）与紧邻的 `GlassButtonGroup`（`hazeGlassContainer`）是兄弟节点但不在同一容器；
  - 关注页 `FollowedSitePreferenceToggle`（`FollowedScreen.kt:736`）、**`WorkspaceSwitcherChip`（`FollowedScreen.kt:492`、`ProfileScreen.kt:345`）**与相邻 `GlassIconButton` / `GlassButtonGroup` 均不在同一容器；
  - 仅按钮组内部使用了 `hazeGlassContainer(mergeDistance = ...)`（`FloatingGlassHeader.kt:383`）。

### 1.4 性能模式与重特效（不存在所述 Quality / 全色散）

- 全项目未配置 `HazePerformanceMode`，走默认 Balanced；
- 色散全部为 `ChromaticAberrationMode.Simple`（`GlassStyles.kt` 八处、`SiteSwitcherPill.kt:169`），无 Full 色散；
- Progressive Blur 仅 `FloatingGlassHeader.kt:207` 顶栏一处，属设计所需；
- 但 ULTRA 档光学参数本身偏重（`refractionDetailIntensity`、`refractionFoldStrength`、`ambientResponse`、`chromaMultiplier`，弹窗 `ALERT_BLUR_ULTRA = 22.dp`），属于“观感本体”，按性能文档红线**未经确认不得默认削弱**。

### 1.5 Style 构造与重组（部分存在）

- `GlassStyles.kt` 八个工厂均在 `remember` 内构建最终样式，但每个工厂都在 `remember` 外先调用 `GlassStyle.regular.material3(...)` / `GlassStyle.clear.material3(...)` 生成 `base` 并作为 key（`:119`、`:204`、`:294`、`:383`、`:467`、`:516`、`:603`、`:684`）；`SiteSwitcherPill.kt:151` 同样在 `remember` 外构造 `liftedLensBase`。Haze 2.3 文档明确“Style 按 identity 比较，每次组合都新建 Style 会导致每个表面都被替换”。因 `material3()` 是 `@Composable` 扩展函数且本机 Gradle 缓存未检出 `haze-glass-material3` `2.3.0` AAR 字节码，其内部是否已做 `remember` 缓存仍标为**待验证风险**（可通过 `===` 日志或 AAR 字节码确认；若确未缓存，应绕开 `material3()` 直接用 `remember { GlassStyle { ... } }`）。
- `ProfileComponents.kt:1044` 收藏角标 `HazeBlurStyle` 直接内联在组合中，未 `remember`，每次重组新建。
- 滚动状态读取：`ProfileScreen.kt:217` 的 `firstVisibleItemScrollOffset` 仅在 lambda 内读取、由绘制阶段调用，未在父容器组合阶段直接读取；`TopLevelTabHost` 切页重组已在此前优化中收敛。

---

## 2. 常见显示 Bug 高发原因核对

| 风险项 | 结论 | 依据 |
| --- | --- | --- |
| `hazeSource` 根容器无背景色 | **不存在** | `MainActivity.kt:444` 根部 `Surface(color = MaterialTheme.colorScheme.background)` 提供不透明底；`ProfileComponents.kt:288` 卡片源为自绘不透明渐变 Canvas |
| 父子递归采样（玻璃写在源内） | **存在（修正原结论）** | `SearchScreen.kt:252` 的 `hazeSource(state = pageHazeState, zIndex = 0f)` 包住整页 `Crossfade`，其中 `SearchResults` 的 `SiteSwitcherPill`（`:889`，旧版已存在）、以及 `v3.0.0-glass` 新增的 `SearchIdlePageContent` 内 `SiteSwitcherPill`（`:579`）和 `SearchSuggestionsPanel`（`:589`）均在源内调用 `hazeGlass(HazeInput.Sources(pageHazeState))`（无显式 `HazeSourceSelection.Behind` 排除）。其余页面顶栏、吸顶条、浮层均为 `hazeSource` 兄弟节点；`InWindowOverlayHost.kt:225` 用 `Behind` + `zIndex` 排除自身 |
| 跨 Window / 未共享 `HazeState` | **不存在（已收敛）** | 业务弹窗统一走 `AppModalOverlays` + `InWindowOverlayHost` 同窗口，`LocalOverlayHazeState` 为同一实例；全项目仅 `ui/lock/AppLockGate.kt:830` 有原生 `Dialog`（独立全屏锁屏窗口，设计如此、不做玻璃采样） |
| 压在 `SurfaceView` 上方 | **不存在** | 播放器使用 XML `texture_view`（`VideoPlayer.kt:888` 注释与更新日志记录），预览弹窗亦为 TextureView；播放器与详情页无任何 `hazeGlass`（`DetailScreen` 显式传 `hazeState = null`） |
| 多层玻璃 `zIndex` 错乱 | **已处理** | `InWindowOverlayHost.kt:225-231` 按 `meta.zIndex < layerZIndex` 过滤；各浮层显式 `zIndex`，且仅上方仍有浮层时才登记 `hazeSource`（`:309`）；页面级单层源 `zIndex = 0f` |
| 圆角外溢 / 描边与底色叠加 | **部分存在（修正范围）** | 项目未用 `GlassStyle` 的 `shape()`，而是靠外部 `.clip(...)` + `.hazeGlass(...)`；外部 `.border(...)` 叠在玻璃上位于 `FollowedSplitContent.kt:763/873`、`ProfileComponents.kt:440/494/1053`（**修正：`ChannelFilterComponents.kt` 与 `FollowedScreen.kt` 实测无 `.border(`**）；`hazeGlass` 后叠 `.background(...)` 位于 `ChannelFilterComponents.kt:178/361`、`SiteSwitcherPill.kt:485`、以及 `v3.0.0-glass` 新增的 `SearchScreen.kt:658`（联想面板 `0.72f/0.82f`）和 `AppModalOverlays.kt:866`（浅色下拉菜单 `0.16f`）。`GlassStyles.kt` 已清零 `rimHighlight` / `edgeOutline`，暂未见高光被裁切 |

---

## 3. 视觉一致性核对

1. **三种材质混用（存在，v3.0.0 仍延续）**
   - `hazeGlass`：顶栏、底栏、弹窗/抽屉/菜单、选站胶囊、空间切换胶囊、筛选胶囊/重置圆钮、搜索联想面板、吸顶条；
   - `hazeBlur`：`FloatingGlassHeader.kt:226` 顶栏渐进模糊、`ProfileComponents.kt:436/490/1042` 卡片内托盘与角标；
   - Material `Surface` / `Card` / 自绘拟态：`ChannelComponents.kt`（`Surface` **6 处**、`Card`/`ElevatedCard` **0 处**——修正原报告）、`StatsScreen.kt`（`Card` **1 处**、`ElevatedCard` **5 处**、共 **6 处**、`Surface` **0 处**——修正原报告，且新增 `StatsScopeSwitcher` 手写渐变描边拟态胶囊）、`ActressOverrideSheets.kt`、`DetailOfflineSheet.kt` 等，以及各玻璃组件在 `NONE` 档回退的实色 `Surface`。
2. **Regular / Clear 边界与样式语义（部分未收口）**
   - Regular 用于 `pillStyle` / `switcherPillStyle` / `buttonStyle` / `menuStyle` / `alertStyle` / `bannerStyle`；Clear 仅用于 `lensStyle` / `lensContentStyle` 与选站抬起透镜（`GlassStyles.kt:383/467`、`SiteSwitcherPill.kt:151`），方向正确；
   - 但透明度 / tint 手写分散（0.14–0.92 多档数值）；同为胶囊形态，底栏用 `pillStyle`、筛选行用 `buttonStyle` + 16dp 圆角、顶栏用 `buttonStyle` + `CircleShape`；**v3.0.0 新增**的 `SearchSuggestionsPanel`（`:640`）作为浮层面板也错用了 `buttonStyle`（并叠高不透明度 `.background`）。
3. **圆角体系（部分存在，v3.0.0 新增手写圆角）**
   - 半径已收口到 `ui/theme/Shapes.kt` 的 `AppShapes`（8/10/12/16/20/28/Circle），全部是普通 `RoundedCornerShape`，无 `ContinuousRoundedCornerShape`；
   - 既有手写圆角：`ChannelFilterComponents.kt:338`（`RoundedCornerShape(16.dp)`）、`FollowedSplitContent.kt:134`（`RAIL_HEADER_SHAPE = RoundedCornerShape(14.dp)`）、`FloatingGlassHeader.kt:376`（`RoundedCornerShape(height / 2)`）、`SiteSwitcherPill.kt:411`（`RoundedCornerShape(50)`）；
   - **`v3.0.0-glass` 新增手写圆角**：`ChannelFilterComponents.kt:74`（`SORT_MENU_CORNER_RADIUS = 18.dp`）、`DownloadsScreen.kt:882-883/906/932`（`10.dp` / `14.dp` / `5.dp`）、`DetailOfflineSheet.kt:381/422`（`10.dp` / `5.dp`）、`StatsScreen.kt:251`（`RoundedCornerShape(50)`）、`StorageScreen.kt:261`（`RoundedCornerShape(24.dp)`）；
   - `surfaceProfile`（`Circle` / `Squircle` / `Lip` / `Concave`）仅控制边缘法线方向的**垂直截面/斜角剖面**，不是 2D 平面圆角形状；真正与外部裁剪不一致的是全项目未配置 `GlassStyle.shape()`（默认 `GlassDefaults.continuousShape`，16dp 连续圆角）。
4. **收口方案（尚未落地）**
   - 不存在 `ui/theme/GlassSurfaces.kt`，也不存在 `AppGlassBar` / `AppGlassPill` / `AppGlassSheet`；
   - 现有 `ui/theme/GlassStyles.kt` 提供八个样式工厂与 `solidFallbackStyle`，但业务代码仍直接调用 `hazeGlass` / `hazeBlur`、内联 `HazeBlurStyle`（`ProfileComponents.kt:1044`）、直接使用 `GlassStyle.clear`（`SiteSwitcherPill.kt:151`）并手写 blurRadius / tint / border / background。

---

## 4. 修复方案（按优先级分批落地）

> 遵循 `haze-glass-guide` 与仓库规范：**未经确认不削弱 `ULTRA` 档光学观感参数**；每批改动独立提交、保持可编译与可回滚；涉及 UI 改动后执行 `.\gradlew.bat compileDebugKotlin lintDebug --console=plain` 并做深浅色真机对比。

### P0：先剥离噪声、消除真实自采样与低成本 Bug

1. **Release / Benchmark 帧率复测（零业务代码风险）**
   - 基于已隔离的 `com.av123.video.glass.benchmark` 包，补充滚动/切页/按压切站 Macrobenchmark（或恢复标准化 `gfxinfo` 采集脚本），先测 `ULTRA` / `STANDARD` / `NONE` 三档在 `isDebuggable = false` 下的真实 p50/p95 与 Janky%。
   - 同步评估引入 `androidx.profileinstaller` 与基础 Baseline Profile（覆盖冷启动与首页滚动路径）。
2. **修复 `SearchScreen` 源内自采样与联想面板问题**
   - 将 `SiteSwitcherPill`（`SearchScreen.kt:579/889`）与 `SearchSuggestionsPanel`（`:589`）移出 `pageHazeState` 的 `hazeSource`（`:252`），使其成为兄弟节点；或仅对真正需要被玻璃采样的滚动内容挂 `hazeSource`。
   - `SearchSuggestionsPanel`（`:629`）改用 `GlassStyles.menuStyle`，移除 `hazeGlass` 后的 `0.72f/0.82f` 重底色叠加（改为在 `menuStyle` 或受控 tint 中表达），并将面板内 `LinearProgressIndicator`（`:675`）与玻璃背景分离。
3. **验证 `GlassStyle.regular/clear.material3(...)` identity 缓存与消除内联 `HazeBlurStyle`**
   - 通过对象引用日志或反编译 `haze-glass-material3:2.3.0` AAR 确认 `material3()` 内部是否已 `remember`；若未缓存，改用 `remember { GlassStyle { ... } }` 避免每次重组更换表面。
   - 将 `ProfileComponents.kt:1044` 的内联 `HazeBlurStyle` 提升为 `remember { HazeBlurStyle { ... } }`。
   - 将 `InWindowOverlayHost.kt:225` 的 `overlayHazeInput` 内 `HazeSourceSelection.Behind.where { ... }` 按 `layerZIndex` 做 `remember` / 缓存，避免 4 处浮层每次重组重建 lambda。
4. **修复零成本小缺陷**
   - `GlassStyles.kt:219/250` 改用 `GlassStyleTokens.BUTTON_BLUR_STANDARD` / `BUTTON_BLUR_ULTRA`（消除死常量与硬编码偏差；需确认 `10/14dp` 与 `8/11dp` 的观感差异后统一取值）；决定 `bannerStyle`（`:672`）是接入 `AppSnackbar.kt:115` 还是移除死代码。
   - `TopLevelTabHost.kt:243` 将 `mountedRoutes` 改为非组合期副作用维护（或 `mutableStateListOf` + `LaunchedEffect(activeRoute)`）。
   - `AppModalOverlays.kt:759-783` 修正下拉菜单液滴展开的 `startScaleX/Y`（在 `contentSize` 就绪后再启动展开动画，或使用 `Animatable` 显式 `snapTo`）。

### P1：降低高频重组与每帧重绘成本

5. **消除切站与浮层宿主的组合期高频读取**
   - `HomeScreen.kt:295`、`ChannelsScreen.kt:316` 改为向 `SiteSwitcherPill` 传递 lambda provider（`() -> Float`），不在父级组合期直接读取 `sitePagerSelectionFraction`。
   - `SiteSwitcherPill.kt:370-405` 参考 `FloatingGlassDock` 将 `lift.value`、`lensCenterX.value`、`jellyScaleX/Y.value`、`pillOvershootPx.value` 移出组合体，改为布局/绘制/图层阶段读取；将 `:466-479` 透镜每帧改 `.width/.height` 改为 `graphicsLayer { scaleX; scaleY; translationX }`；去除 `LaunchedEffect`（`:240`）中对 `clampedFraction` 的高频重启依赖（改用 `snapshotFlow`）。
   - `InWindowOverlayHost.kt:135/425` 优化 `OverlayEntry.content` 的更新范围，将读取下沉到单层浮层子 Composable 中，避免单个浮层更新触发整栈宿主重组。
6. **隔离持续动画与多层 `hazeSource` 嵌套**
   - `DownloadsScreen.kt:445/1439`、`StatsScreen.kt:124/970`、`ChannelScreen.kt:316` 等页面：按需把加载骨架/动态进度区域与玻璃 `hazeSource` 解耦（或至少在 `NONE` / 非滚动态下避免无意义重采样）。
   - `ProfileScreen.kt:231` / `ProfileComponents.kt:288`：评估将卡片级光晕 `cardHazeState` 视差从 `hazeSource` 内部移出或仅在可见且滚动变化显著时更新；同时评估是否让 `InWindowOverlayHost` 根源排除顶栏/底栏玻璃（避免“玻璃套玻璃”双重采样）。
   - `ChannelScreen.kt:567`：避免 `Crossfade` 过渡期同时挂起两套含 `hazeBlur` 的完整 `FloatingGlassHeader`（改为单套顶栏容器，仅在标题/操作槽位内部做切换动画）。
7. **底栏与常驻 Tab 优化**
   - `AppBottomBar.kt:165`：将 `morph >= 0.98f` 实色突切玻璃改为在形变过程中通过 alpha/渐变平滑过渡，消除材质跳变。
   - `TopLevelTabHost.kt:291`：隐藏 Tab 仅暂停轮播之外，补充暂停 `shimmerPlaceholder` 等无限动画；评估避免隐藏页在数据变化时执行完整 `measure`。
   - `HomeScreen.kt:721-722`：轮播指示点下沉到独立子 Composable 或绘制阶段读取 `pagerState.currentPage`。

### P2：视觉统一、消除双重阴影与容器收口

8. **统一阴影方案（消除剩余双重阴影）**
   - 在保留预期投影深度的前提下，明确“**单一阴影真源**”（推荐统一用 `edgeShadow` 或统一用外层 `Modifier.shadow`，二选一）：处理 `FloatingGlassDock.kt:429`、`FloatingGlassHeader.kt:307/384`、`SiteSwitcherPill.kt:433/468`、`WorkspaceSwitcherChip.kt:131`、`ChannelFilterComponents.kt:164/347`、`SearchScreen.kt:409/644`、`AppModalOverlays.kt:460/668`、`VideoPreviewDialog.kt:409`、`FollowedScreen.kt:727`、`FollowedSplitContent.kt:744/854`。
   - *（注：`AppDropdownMenu` `:853` 在 `menuStyle` 清零 `edgeShadow` 后已无双重阴影。）*
9. **统一底色叠加与顶栏遮罩**
   - `AppModalOverlays.kt:866`：评估将浅色下拉菜单的 `.background(surfaceContainerLowest.copy(alpha = 0.16f))` 并入 `GlassStyles.menuStyle`（避免 `hazeGlass` 后二次叠底色）。
   - `FloatingGlassHeader.kt:195-234`：评估去掉与 `fadeBrush` 重复的高不透明度 `backgroundColor`，并对比 Haze `mask` 替代 progressive blur 的视觉与性能差异（真机核验深浅色）。
   - `ChannelFilterComponents.kt:178/361`：将激活态 `activeTint` 并入 `tintedGlassStyle` 或统一胶囊高亮规范，避免在 `hazeGlass` 后裸叠 `.background`。
10. **统一圆角、`GlassStyle.shape()` 与 `AppDropdownMenu` 默认形状**
    - 在 `AppModalOverlays.kt:325/503/712` 将默认形状与 `AppShapes` 档位对齐（并补齐 `WorkspaceSwitcherChip.kt:157`、`ChannelVideoComponents.kt:431`、`DetailOfflineSheet.kt:324`、`DetailScreen.kt:914`、`FollowedScreen.kt:753` 的形状一致性）。
    - 收口手写圆角：`ChannelFilterComponents.kt:74/338`（18dp / 16dp）、`FollowedSplitContent.kt:134`（14dp）、`DownloadsScreen.kt:882-883/906/932`（10/14/5dp）、`DetailOfflineSheet.kt:381/422`（10/5dp）、`StorageScreen.kt:261`（24dp）、`StatsScreen.kt:251`（`StatsScopeSwitcher`）。
    - 在 `GlassStyles` 支持传入显式 `shape` 并与外部 `Modifier.clip` 对齐，仅在需要裁剪子内容时保留外层 `clip`。
11. **评估 `hazeGlassContainer` 合理化**
    - 移除 `FloatingGlassHeader.kt:383` 单成员 `Row` 上的无效 `hazeGlassContainer`（或将按钮组内子项拆为独立成员再合并）；
    - 若 benchmark 实测有收益，将真正相邻、同 `hazeState` 与同光学参数的玻璃控件并入容器（如 `VideoFilterRow` 多个 `FilterDropdown` + `FilterResetCircleButton`、或 `WorkspaceSwitcherChip`/`FollowedSitePreferenceToggle` 与相邻 `GlassIconButton`）。

### P3：中长期架构与实验特性评估

12. **组件层收口**：逐步落地 `ui/theme/GlassSurfaces.kt`（或 `AppGlassBar` / `AppGlassPill` / `AppGlassSheet`），将业务页面散落的 `.hazeGlass` / `.hazeBlur` / 透明度魔数收拢为单一真源；决定 `StatsScopeSwitcher` 是否接入统一玻璃或保持 Material 实色分段器。
13. **Haze 2.3 高阶能力实验对比**（须先有 benchmark 基线）：
    - `HazeSourceRetention.ClearWhenUnavailable`（应用锁 / 隐私页面评估）；
    - `HazeInputSharing.Auto`（重点关注每个活跃全屏共享源约 25–33 MiB GPU 内存增量）；
    - `HazeFeatureFlags.isPlatformBackdropEnabled` + `HazeInput.Backdrop`（实验特性，须实测 Android 零尺寸层与缺失 `where` 过滤的影响）；
    - `GlassStyle` 交互态 `pressed` / `hovered` / `focused` 与 `interactionSource` 路径；
    - `GlassAccessibilitySettings`（映射应用内 `LiquidGlassMode.NONE` 与系统高对比度偏好）。
14. **依赖演进**：中长期结合大重构评估迁移 `Navigation 3`（替代锁定在 `2.9.8` 的 `navigation-compose`）；“减弱动效”（`ANIMATOR_DURATION_SCALE`）暂维持低优先级备忘。

---

## 5. Benchmark 隔离与当前环境状态

- `app/build.gradle.kts`：`defaultConfig` 已配置 `BENCHMARK_BUILD = false`；`benchmark` buildType 配置 `applicationIdSuffix = ".benchmark"`、`versionNameSuffix = "-benchmark"`、`BENCHMARK_BUILD = true`，保持 `initWith(release)` + debug 签名 + `isDebuggable = false`，包名为 `com.av123.video.glass.benchmark`。
- `data/prefs/SettingsStore.kt:343-344`：`DEFAULT_SECURE_SCREEN_ENABLED = !BuildConfig.DEBUG && !BuildConfig.BENCHMARK_BUILD`，release 仍默认开启防截屏，debug 与 benchmark 默认关闭。
- `benchmark/src/main/java/com/av123/video/benchmark/StartupBenchmark.kt:45`：`PACKAGE_NAME = "com.av123.video.glass.benchmark"`。
- `app/build.gradle.kts:49-53`：已配置 `compileSdk { version = release(37) { minorApiLevel = 1 } }`，满足 Haze `2.3.0` 最低 `compileSdk 37.1` 要求。
- 默认开关核对：`floatingNavBar=true`、`liquidGlassMode=ULTRA`、`tabAnimationMode=SLIDE`、`videoLayout=GRID` 为默认值，benchmark 全新安装与正式版一致；`darkMode=SYSTEM` 跟随系统。
- 遗留：冷启动用例仍不测滚动/动画帧耗时；本地 `gfxinfo` 脚本已不在 `.workbuddy-ai/`；本报告修正未执行 Gradle 构建与真机重测。

---

## 6. 补充发现（架构级重复采样与叠层）

1. **`bannerStyle` 零调用，Snackbar 仍是实色 `Surface`**
   - `GlassStyles.kt:672` 定义了 `bannerStyle`，但全项目无任何 `GlassStyles.bannerStyle(` 调用；`AppSnackbar.kt:115` 直接使用 Material `Surface(color = surfaceContainerHigh, shadowElevation = 8.dp)`，底部提示与玻璃底栏/弹窗材质割裂。
   - 同类问题：`GlassStyleTokens.BUTTON_BLUR_ULTRA/STANDARD`（`11.dp / 8.dp`，`:38-39`）未被引用，`buttonStyle` 实际硬编码 `10.dp / 14.dp`（`:219`、`:250`）；`BANNER_BLUR_*` 仅被未使用的 `bannerStyle` 引用。
2. **根部 `hazeSource` 把页面级玻璃也录进了采样源，且个人页存在 4 层嵌套 `hazeSource`**
   - `InWindowOverlayHost.kt:278` 的根 `hazeSource` 包住整个 `VideoHubApp()`，其中包含各页顶栏、底栏、吸顶条等 `hazeGlass` 节点。任意弹窗/抽屉/菜单打开时，浮层采样根源会先把页面玻璃的输出纹理录一遍，再做浮层玻璃的模糊/折射，形成“玻璃套玻璃”的双重采样；若浮层背后正在播放视频（`DetailScreen` 的 TextureView），每帧还会连带重录视频画面。
   - 在 `ProfileScreen` 上，从外到内实际嵌套了 4 层独立 `hazeSource` 域：`rootHazeState`（`InWindowOverlayHost.kt:278`）→ `hazeState`（`VideoHubNavigation.kt:191`）→ `pageHazeState`（`ProfileScreen.kt:231`）→ `cardHazeState` / `coverHazeState`（`ProfileComponents.kt:288` / `:976`）。
3. **个人页卡片 `hazeSource` 随滚动每帧重绘**
   - `ProfileComponents.kt:288` 的 `cardHazeState` 源是自绘光晕 `Canvas`，绘制阶段读取 `scrollProgressProvider()`（`:297`），该函数读取 `listState.firstVisibleItemScrollOffset`（`ProfileScreen.kt:217`）。滚动时源每帧失效重绘，卡片内两处 `hazeBlur`（`:436`、`:490`）每帧重采样；再叠加 `pageHazeState` 的顶栏玻璃，滚动期间同时存在页级与卡片级两套 Haze。
4. **底栏抬起时外层胶囊与透镜各自 `hazeGlass` 且重叠（ULTRA 档实为 3 层）**
   - `FloatingGlassDock.kt:439` 外层胶囊常驻 `hazeGlass`，`:537` 抬起/滑动期再叠一层透镜 `hazeGlass`，**ULTRA 档在 `ClipOp.Intersect` 裁剪内还额外叠了第 3 层 `lensContentGlassStyle`（`:629`）**，三者采样同一个 `hazeState` 并在透镜区域完全重叠。属观感本体，可作为 P1/P2 基准对比后的降载候选项。
5. **频道页顶栏存在“渐进模糊 + N 个独立胶囊玻璃”叠层，切换态同时挂两套顶栏**
   - `ChannelScreen.kt` 通过 `FloatingGlassHeader.bottomContent` 把筛选行放进顶栏；顶栏本身已有 `hazeBlur` 渐进模糊（`FloatingGlassHeader.kt:226`），筛选行每个 `FilterDropdown`（`ChannelFilterComponents.kt:357`）及右侧新增 `FilterResetCircleButton`（`:174`）又各自 `hazeGlass` 采样 `pageHazeState`。
   - `ChannelScreen.kt:567` 用 `Crossfade` 切换普通态与搜索展开态，过渡期同时组合两套 `FloatingGlassHeader`（`:574` 与 `:602`），瞬时玻璃数量翻倍。
6. **顶栏“Haze 回退底色/染色层 + 外部渐变遮罩”双重叠加**
   - `FloatingGlassHeader.kt:195-214` 的 `HazeBlurStyle` 设置了不透明 `backgroundColor(tintColor)` 与 `HazeColorEffect.tint(...)`（0.12/0.14 染色层），同一节点 `:225-234` 又叠加 `.background(fadeBrush)`（8 阶渐变）。外部 `fadeBrush` 使顶栏实际不透明度明显高于其它玻璃层，是“顶栏更实、与底栏不统一”的直接原因之一。
7. **设置页玻璃预览内部也有动画源（低优先级）**
   - `SettingsGlassPicker.kt:214-261` 的交互预览使用 `Animatable` 做 Tab 切换过渡，动画位于 `previewHaze` 的 `hazeSource`（`:261`）子树内，且预览内有 `buttonStyle`、`pillStyle` 两处玻璃（`:323/354`）；影响仅限设置页局部，记录备查。

---

## 7. 交互重组、浮层宿主、常驻 Tab 与形变切换

1. **切站期间在组合期读取 Pager 状态，选站胶囊也在组合期读 `Animatable`（高优先级）**
   - `HomeScreen.kt:295` 与 `ChannelsScreen.kt:316` 在组合中直接调用 `sitePagerSelectionFraction(pagerState, sites.size)`，该函数读取 `pagerState.currentPage + pagerState.currentPageOffsetFraction`（`SiteSwipeGesture.kt:137`）；横向切站跟手滑动时每帧触发调用方重组。（`v3.0.0-glass` 已在 `52904f7e` 移除 `SearchScreen` 的整页横滑 `SiteHorizontalPager`，切站仅保留胶囊滑动。）
   - `SiteSwitcherPill.kt:370-405` 在组合体直接读取 `lift.value`、`lensCenterX.value`、`jellyScaleX.value`、`jellyScaleY.value`、`pillOvershootPx.value`，且 `lensPath`（`:390`）以这些动画值为 `remember` key 每帧重建；与 `FloatingGlassDock` 已改为布局/绘制/图层阶段读取的做法不一致。按压、拖拽、切站动画期间整个胶囊（含两个 `hazeGlass` 节点）逐帧重组。
   - `SiteSwitcherPill.kt:240` 的 `LaunchedEffect(selectedIndex, clampedFraction, isDragging, layout.widthPx)` 在跟随 Pager 时因 `clampedFraction` 每帧变化反复重启。
   - `SiteSwitcherPill.kt:466-479` 的透镜在动画期间每帧通过 `.width(lensWidthDp).height(lensHeightDp)` 改动布局尺寸并叠加 `offset { }`，持续触发 measure/layout；`FloatingGlassDock.kt:492-502` 虽延后至 `.layout { }`，每帧仍重测/重排透镜子项。

2. **顶栏“自身渐进模糊 + 内部多个独立玻璃控件”叠层是普遍结构**
   - `FloatingGlassHeader.kt:225-234` 的 `hazeBlur` 覆盖整条顶栏，而 `SiteSwitcherPill`（`:440/:479`）、`GlassButtonGroup`（`:391`）、`GlassIconButton`（`:327`）、`WorkspaceSwitcherChip`（`WorkspaceSwitcherChip.kt:140`，**v3.0.0 新增**）、`SearchScreen.kt:418` 搜索输入胶囊、`FollowedScreen.kt:736` 站点偏好胶囊与 `ChannelFilterComponents.kt:174/357` 筛选控件又各自 `hazeGlass` 采样同一个 `hazeState`。

3. **浮层内容 lambda 作为宿主级 state，更新会带动整个浮层栈重组**
   - `InWindowOverlayHost.kt:135` 将 `OverlayEntry.content` 声明为 `mutableStateOf`；`RegisterInWindowOverlay`（`:425`）在每次调用方重组时通过 `SideEffect` 写入新的内容 lambda。宿主在 `entries.forEachIndexed` 中读取 `entry.content`，单个浮层内容更新会触发宿主整体重组并重新调用所有活跃浮层内容。

4. **常驻一级 Tab 的隐藏页仍保留组合与数据订阅，且 `mountedRoutes` 在组合期被修改**
   - `TopLevelTabHost.kt:241-243` 在组合体内直接 `mountedRoutes.add(activeRoute)`（普通 `mutableListOf`）。
   - 隐藏页仅通过 0 尺寸 `layout { measurable, constraints -> measurable.measure(constraints); layout(0, 0) {} }` 不放置/不绘制（`:291`），组合树、数据流订阅仍在，**数据变化时隐藏页整棵子树仍会完整执行 `measure`**；`LocalTabActive` 目前仅 `HomeScreen.kt:653` 的轮播读取，其他页面加载骨架 shimmer 切走后仍继续调度。

5. **底栏“贴底 ↔ 悬浮”形变在 `morph >= 0.98` 处由实色 `Surface` 突切到玻璃 Dock**
   - `AppBottomBar.kt:165` 在 `clampedMorph >= 0.98f` 时才切换到 `FloatingGlassDock`，此前一直用 `Surface(color = surfaceContainerHigh)` 形变，存在可见材质跳变。

6. **首页轮播指示点在组合期读取 `pagerState.currentPage` 与 `animateDpAsState`（低优先级）**
   - `HomeScreen.kt:721-722` 的 `val selected = i == pagerState.currentPage % featured.size` 与 `val dotWidth by animateDpAsState(...)` 在组合期读取；自动轮播本身已通过 `LocalTabActive`（`:653`）与 `overlayController?.hasOverlays`（`:660`）做了暂停保护。

---

## 8. 光学轮廓与形状映射、菜单细节

1. **`GlassStyle.shape()` 与实际裁剪形状不统一，且仍有手写圆角与 Material 默认形状**
   - `SurfaceProfile`（`Circle` / `Squircle`）仅控制边缘法线方向的**垂直截面/斜角剖面**，不是 2D 平面圆角形状。真正问题是全项目未调用 `GlassStyle.shape()`（默认 `GlassDefaults.continuousShape`）。
   - 既有手写圆角：`ChannelFilterComponents.kt:338`（`RoundedCornerShape(16.dp)`）、`FollowedSplitContent.kt:134`（`RAIL_HEADER_SHAPE = RoundedCornerShape(14.dp)`）、`FloatingGlassHeader.kt:376`（`RoundedCornerShape(height / 2)`）、`SiteSwitcherPill.kt:411`（`RoundedCornerShape(50)`）。
   - `AppDropdownMenu` 默认 `MenuDefaults.shape`、`AppAlertDialog` 默认 `AlertDialogDefaults.shape`、`AppModalBottomSheet` 默认 `BottomSheetDefaults.ExpandedShape`（`AppModalOverlays.kt:325/503/712`）。未显式传 `shape` 的 `AppDropdownMenu` 调用点包括：`ChannelVideoComponents.kt:431`、`DetailScreen.kt:914`、`FollowedScreen.kt:753`，以及 **`v3.0.0-glass` 新增**的 `WorkspaceSwitcherChip.kt:157`、`DetailOfflineSheet.kt:324`。

2. **下拉菜单液滴展开的“锚点比例起点”实际不生效（低优先级视觉）**
   - `AppModalOverlays.kt:759-783` 的 `startScaleX` / `startScaleY` 依赖 `contentSize` 与 `anchorBoundsInRoot` 计算，但 `animateFloatAsState` 在首次组合时 `contentSize == IntSize.Zero`，初始值被固定为回退值 `0.72f / 0.56f`；`onSizeChanged { contentSize = it }`（`:815`）触发重组时 `appeared` 已为 `true`、目标值已是 `1f`，`animateFloatAsState` 不会重新取起点。

---

## 9. 对照 Haze 2.3 文档核查的不规范用法

依据 Haze 2.3.0 官方文档逐项核对：

1. **未使用 `GlassStyle.shape()`，默认 16dp 连续圆角与外部 `clip` 冲突**：全仓库 `shape(`、`ContinuousRoundedCornerShape`、`GlassDefaults` 均为 0 处。
2. **Style 按 identity 比较，部分样式未 `remember` / 提升**：`ProfileComponents.kt:1044` 内联 `HazeBlurStyle` 未 `remember`；`GlassStyles.kt` 八个工厂及 `SiteSwitcherPill.kt:151` 的 `material3()` 待反编译或运行时 `===` 验证。
3. **全部使用 `HazeInput.Sources`（实测 `22 处`，修正原 `19 处`），未使用 `HazeInput.Backdrop`，未配置 `retention`**：Android 上原生 `RenderNode.setBackdropRenderEffect()` 默认关闭且属实验特性（需 `HazeFeatureFlags.isPlatformBackdropEnabled = true`），未开启时改用 `Backdrop` 零性能收益且丢失 `where` 过滤与 `retention` 控制；隐私场景尚未评估 `HazeSourceRetention.ClearWhenUnavailable`。
4. **未启用或评估 `inputSharing`（默认 `Never`）**：同源多效果普遍存在（`pageHazeState`、`rootHazeState`、`cardHazeState`、`FloatingGlassDock` 共享 `hazeState`）；启用 `Auto`/`Always` 需权衡每个活跃全屏共享源约 25–33 MiB GPU 内存。
5. **精化 `HazeSourceSelection` 每次调用新建**：`InWindowOverlayHost.kt:225-232` 的 `overlayHazeInput()` 每次调用都新建 `HazeSourceSelection.Behind.where { ... }`（4 处调用点：`AppModalOverlays.kt:468/676/861`、`VideoPreviewDialog.kt:417`）。
6. **`hazeGlassContainer` 用法与文档不一致**：仅 `FloatingGlassHeader.kt:383` 一处挂载在单个 `hazeGlass` 的 `Row` 上（合并 0 对节点反而多一层容器开销），而筛选行、顶栏与胶囊等真正相邻的玻璃未入容器。
7. **未接入 `GlassAccessibilitySettings`**：全仓库 `GlassAccessibilitySettings` / `LocalGlassAccessibilitySettings` 0 处；Android 无统一 `reduceTransparency` 公共 API，落地时需区分系统高对比度偏好与应用内 `LiquidGlassMode.NONE`。
8. **顶栏 Progressive Blur 未评估 `mask` 替代**：`FloatingGlassHeader.kt:207-214` 使用 `HazeProgressive.verticalGradient` 同时 `:234` 叠加 8 阶 `fadeBrush`；全项目 `mask(` 0 处。
9. **未使用 `GlassStyle` 交互响应与 style 块内 Snapshot 状态更新路径**：`GlassStyles.kt` 无 `pressed` / `hovered` / `focused` 块，所有 `hazeGlass` 未传 `interactionSource`。

---

## 10. 复核补充与版本演进备注

1. **Compose 硬件 `shadow(...)` 与 Haze `edgeShadow(...)` 双重阴影叠加（已按 v3.0.0 刷新）**
   - **已排除**：`AppDropdownMenu`（`AppModalOverlays.kt:853`）所用的 `menuStyle` 已在 `78b24bf3` 将 `edgeShadow` 清零（`GlassStyles.kt:546/584`），不再双叠。
   - **仍存在（含 v3.0.0 新增）**：`FloatingGlassDock.kt:429`、`FloatingGlassHeader.kt:307/384`、`SiteSwitcherPill.kt:433/468`、`WorkspaceSwitcherChip.kt:131`（新增）、`ChannelFilterComponents.kt:164`（新增）/`:347`、`SearchScreen.kt:409`/`:644`（新增）、`AppModalOverlays.kt:460/668`、`VideoPreviewDialog.kt:409`、`FollowedScreen.kt:727`、`FollowedSplitContent.kt:744/854`。
2. **Haze 2.3.0 环境兼容性核对**
   - `app/build.gradle.kts:49-53` 已配置 `compileSdk { version = release(37) { minorApiLevel = 1 } }`，满足 Haze 2.3.0 最低 `compileSdk 37.1` 要求。
3. **导航框架演进备注（`navigation-compose` 与 Navigation 3）**
   - `gradle/libs.versions.toml:15` 因预测性返回手势问题将 `navigation-compose` 锁在 `2.9.8`；中长期可结合大重构评估迁移至 Navigation 3。
4. **系统“减弱动效”（`ANIMATOR_DURATION_SCALE == 0f`）备注（暂不介入）**
   - 全仓库未读取 `Settings.Global.ANIMATOR_DURATION_SCALE` 对无限/弹性动效做降级；该项对应系统「移除动画 / 减弱动效」无障碍设置（非色盲支持），当前优先级低，暂不介入。

---

## 11. v3.0.0-glass 新引入变更专节汇总

以下为 `7e6af07..e7375e95` 期间新增或改写且涉及液态玻璃/视觉规范的全部改动归档：

1. **搜索联想面板 `SearchSuggestionsPanel`（`SearchScreen.kt:589/362/629`，`92f6b0ea` / `52904f7e`）**
   - 内嵌版（`:589`）连同 `SearchIdlePageContent` 的 `SiteSwitcherPill`（`:579`）位于 `pageHazeState` `hazeSource`（`:252`）内部，形成源内 `hazeGlass` 与源内 `LinearProgressIndicator`（`:675`）；
   - 浮层面板语义错用 `GlassStyles.buttonStyle`（`:640`），且在 `hazeGlass` 后叠 `surfaceContainerHigh.copy(0.72f/0.82f)` 高不透明度底色（`:658`）；
   - 存在外层 `Modifier.shadow`（`:644`）+ `edgeShadow` 双重阴影。
2. **顶栏空间切换胶囊 `WorkspaceSwitcherChip`（`WorkspaceSwitcherChip.kt:52`，`59e47414`）**
   - 接入 `FollowedScreen.kt:492` 与 `ProfileScreen.kt:345` 顶栏，令 `HazeInput.Sources(` 增加 1 处（全局增至 22 处）；
   - 存在 `Modifier.shadow`（`:131`）+ `edgeShadow` 双重阴影、与相邻 `GlassIconButton` 未合并容器、`AppDropdownMenu`（`:157`）未传 `shape`。
3. **筛选行重置按钮 `FilterResetCircleButton` 与排序菜单圆角（`ChannelFilterComponents.kt:74/141`，`1cbffa8c`）**
   - 新增独立圆形玻璃按钮位于顶栏第二行右侧，未与左侧筛选胶囊合并 `hazeGlassContainer`；
   - 存在 `Modifier.shadow`（`:164`）+ `edgeShadow` 双重阴影，以及 `hazeGlass` 后叠 `activeTint`（`:178`）；
   - 新增 `SORT_MENU_CORNER_RADIUS = 18.dp`（未入 `AppShapes` 档位）；另新增 `graphicsLayer { alpha = ... }` 淡出过渡（延后至图层阶段，写法合规）。
4. **`AppDropdownMenu` 浅色模式额外底色（`AppModalOverlays.kt:866`，`7d1922bf` → `78b24bf3`）**
   - 浅色模式下在 `hazeGlass` 后叠 `.background(surfaceContainerLowest.copy(alpha = 0.16f))`（初版 `0.42f` 后调至 `0.16f`），增加二次调色层级。
5. **新页面与重设计中的手写圆角 / 拟态材质**
   - `DownloadsScreen.kt:882-883/906/932`（`5cb852a7` 等）：`RoundedCornerShape(10.dp)`、`14.dp`、`5.dp`（`14.dp` 不在 `AppShapes`）；
   - `DetailOfflineSheet.kt:381/422`（`5cb852a7`）：`RoundedCornerShape(10.dp)`、`5.dp`，`:324` 新增未传 `shape` 的 `AppDropdownMenu`，`:965` 含 `LinearProgressIndicator`；
   - `StatsScreen.kt:245-315`（`a9ca9aac` / `14422c61`）：新增 `StatsScopeSwitcher` 使用 `RoundedCornerShape(50)` + `Brush.verticalGradient` + `.border(...)` 拟态胶囊，未走 `GlassStyles` / `AppShapes`；
   - `StorageScreen.kt:189/261`、`StorageDetailScreen.kt:377`（`5a9bf18b`）：新增两页 `hazeSource`（无源内动画，低风险），`StorageScreen.kt:261` 按钮手写 `RoundedCornerShape(24.dp)`。
6. **切站胶囊矢量图标化（`SiteSwitcherPill.kt:633`，`2980da16` / `de006cfa`）**
   - 仅将文字字标替换为矢量图标并补齐 `contentDescription`，未改变既有 `hazeGlass` 结构与动画阶段读取问题。
