# FlClash 风格液态玻璃与动效升级实施计划

> [!IMPORTANT]
> 本计划基于本地环境核实、Maven Central AAR/POM 元数据查询、仓库源码审计、`concord-net/FlClash` + `prism_ui` 源码及 Android 15（API 35 / 120Hz）真机实测编制。**已确认全部核心决策，准备按阶段 1–6 实施。**

---

## 0. 环境与关键依赖实测核查

### 0.1 本地 Android SDK 与 Haze AAR/POM 元数据（已实测）

| 项目 | 实测结果 | 影响说明 |
|---|---|---|
| 本地已安装 `platforms/` | `android-35`、`android-37.0`、`android-37.1`（已安装就绪） | 可直接编译 `compileSdk 37.1` |
| `dev.chrisbanes.haze:*-android:2.3.0` | `minCompileSdk=37`, `minCompileMinorSdk=1`（全模块：`haze`、`haze-blur`、`haze-glass`、`haze-glass-material3`） | 使用 AGP 9.4 次版本语法：`compileSdk { version = release(37) { minorApiLevel = 1 } }` |
| `haze-android:2.3.0` POM 传递依赖 | `kotlin-stdlib:2.4.21`、`org.jetbrains.compose.ui/animation-core/material3-android:1.13.0` | 仓库当前 `kotlin = "2.3.20"`、`ksp = "2.3.12"`、`composeBom = "2026.09.00"`；阶段 1 需重点验证并按需同步升级 |
| `.github/workflows/device-tests.yml` | 仅声明模拟器 `api-level: 35` | 若升 `37.1`，需确认 GitHub Actions `ci.yml` / `release.yml` 可拉取 `platforms;android-37.1` |

> [!NOTE]
> `compileSdk 37.1` 仅控制编译期 API 存根，运行期兼容由 `minSdk = 33`、`targetSdk = 36` 决定，Android 13–16（含 Android 15 / API 35 真机）均可正常运行。

### 0.2 仓库影响面盘点（已 `git grep` 确认）

- **Haze 1.x 调用点（共 4 个文件）**：
  1. [VideoHubNavigation.kt](../../../app/src/main/java/com/av123/video/ui/navigation/VideoHubNavigation.kt)（20,648 B / 447 L）
  2. [AppBottomBar.kt](../../../app/src/main/java/com/av123/video/ui/navigation/AppBottomBar.kt)（17,072 B / 355 L）
  3. [ProfileScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/profile/ProfileScreen.kt)（17,178 B / 375 L）
  4. [ProfileComponents.kt](../../../app/src/main/java/com/av123/video/ui/screens/profile/ProfileComponents.kt)（44,736 B / 1061 L，含 2 处内部 `hazeSource` + 3 处 `hazeEffect`）
- **浮层组件（`AppModalOverlays.kt`）**：共 **32 个文件、69 处调用**（`AppDialog` / `AppAlertDialog` / `AppModalBottomSheet` / `AppDropdownMenu` / `AppPopup`）。保持公开签名 100% 兼容即可几乎零改动业务调用方。
- **独立预览模糊 workaround（`LocalPreviewOpen`）**：仅出现在 `LocalBottomBarInset.kt`、`VideoHubNavigation.kt`、`ChannelScreen.kt`、`HomeScreen.kt`，改为主 Window 内嵌浮层后可整体清理。
- **分段控制器（`SiteSwitcherPill`）**：调用方为 `HomeScreen.kt`、`ChannelsScreen.kt`、`SearchScreen.kt`（另在 `SiteSwipeGesture.kt` 有联动）。
- **`AppLockGate.kt`**：46,272 B / 1090 L。本方案将 `InWindowOverlayHost` 挂载在 `AppLockGate { ... }` **内部**，无需改造锁屏门禁本体，回归风险最低。

---

## 1. 目标架构总览

```mermaid
flowchart TD
    Main["MainActivity (edgeToEdge + FLAG_SECURE)"] --> Theme["VideoHubTheme (M3 + 动态取色 + 液态玻璃档位)"]
    Theme --> Lock["AppLockGate (系统级 AppLockDialog 始终最顶层)"]
    Lock --> Host["InWindowOverlayHost (统一主窗口浮层栈 + 有限 zIndex)"]
    Host --> Base["VideoHubApp [hazeSource(rootHazeState, zIndex=0f)]"]
    Base --> Shell["CompactShell / ExpandedShell"]
    Shell --> Tabs["TopLevelTabHost (常驻一级 Tab + 快照 Slide/Fade)"]
    Shell --> Nav["NavHost (二级页，保持 Navigation Compose 2.9.8 预测性返回)"]
    Shell --> Dock["FloatingGlassDock (hazeGlass + 透镜物理 + 双层裁剪)"]
    Tabs --> Header["FloatingGlassHeader (8阶渐变透明 + hazeGlassContainer 按钮组)"]
    Host --> Stack["活跃浮层栈 Overlay Entry 1..N (Dialog/Alert/Sheet/Menu/Popup/Preview)"]
```

### 核心设计原则（对齐 `AGENTS.md`）
1. **安全与锁屏不退让**：所有浮层全部承载在 `AppLockGate` 内，绝不绕过应用锁，保持单 Activity 与播放器 `texture_view`；改造后跑裸调用自查 `git grep`。
2. **120Hz 渲染克制**：严格控制同时激活的玻璃折射层数；Tab 切换期用离屏位图快照合成；不在滚动卡片列表内挂载 `hazeGlass`。
3. **无非有限 `zIndex`**：`InWindowOverlayHost` 每一层与底页全部显式使用有限浮点数 `zIndex`（底页 `0f`，浮层 `1f, 2f, ...`）。
4. **纯机械拆分与行为变更分笔提交**：对体积偏大且本次改动集中的文件（如 `ProfileComponents.kt` 或 `HomeScreen.kt`）如需拆分，严格拆成独立两笔 commit；完成后同步更新 [大文件拆分最终实施方案](../../audits/v1.8.2-大文件拆分/大文件拆分最终实施方案.md)。

---

## 2. 分阶段实施计划

### 阶段 1：依赖升级、`minSdk 33` 与 Haze 1.x → 2.x 平滑迁移

**目标**：建立编译通过的 Haze 2.3.0 底座，删除所有 API 26–32 降级分支。

1. **[gradle/libs.versions.toml](../../../gradle/libs.versions.toml) & [app/build.gradle.kts](../../../app/build.gradle.kts)**
   - `compileSdk` 改为 AGP 9.4 次版本语法：`compileSdk { version = release(37) { minorApiLevel = 1 } }`。
   - `minSdk` 从 `"26"` 提升至 `"33"`。
   - `navigationCompose` 保持锁定 `"2.9.8"`。
   - Haze 按模块声明（全部严格锁定 **`2.3.0`**）：
     - `dev.chrisbanes.haze:haze`
     - `dev.chrisbanes.haze:haze-blur`
     - `dev.chrisbanes.haze:haze-glass`
     - `dev.chrisbanes.haze:haze-glass-material3`
   - 若 Gradle 报 Kotlin metadata 或 Compose API 冲突，按实际错误同步升级 `kotlin` / `ksp`（目标 2.4.x）与必要时的 `composeBom`。
   - 清理仓库中仅用于 API < 33 模糊/动态取色兼容的冗余分支（如 `Build.VERSION.SDK_INT >= S` 判断）。
2. **迁移现有 4 处 Haze 1.x 调用**
   - `VideoHubNavigation.kt`：`hazeSource` 升级为 2.x API 并显式指定 `zIndex = 0f`。
   - `AppBottomBar.kt`：`hazeEffect` + `HazeStyle` → `hazeBlur` / `hazeGlass` + `HazeInput.Sources(hazeState)`。
   - `ProfileScreen.kt`：暂迁移顶栏为 2.x `hazeBlur`（阶段 5 再统一切换为 `FloatingGlassHeader`）。
   - `ProfileComponents.kt`：迁移 `WorkspaceOverviewCard` 弥散光晕卡片及封面角标的 2 处 `hazeSource` + 3 处 `hazeEffect`（内嵌 `hazeSource` 使用有限 `zIndex`，不与根 `hazeState` 混串）。
3. **验证点**：`:app:compileDebugKotlin :app:compileReleaseKotlin :app:testDebugUnitTest`。

---

### 阶段 2：主题设置项、档位体系与 FlClash 光学 `GlassStyle`

**目标**：保留现有 M3 粉色系与动态取色，建立统一的液态玻璃光学 Token 与档位偏好。

1. **新增用户偏好（[SettingsStore.kt](../../../app/src/main/java/com/av123/video/data/prefs/SettingsStore.kt)）**
   - `enum class LiquidGlassMode { NONE, STANDARD, ULTRA }`，**默认 `ULTRA`**。
   - `enum class TabAnimationMode { FADE, SLIDE }`，**默认 `SLIDE`**（300ms `easeOut`；设置页可切 `FADE` 220ms `easeInOut`）。
   - `floatingNavBar` 默认值从 `false` 改为 **`true`**。
   - 新增 DataStore key 与读写方法，补充单元测试覆盖默认值与持久化解析。
2. **新增 `ui/theme/GlassStyles.kt` 与 `LocalLiquidGlassMode`**
   - 使用 **`haze-glass-material3`** 的 `GlassStyle.*.material3()` 桥接 M3 配色 + `.then { ... }` 叠加自定义光学参数，构造不可变、可 `remember` 复用的样式预设：
     - **`pillStyle(mode, colorScheme)`（底栏）**：`ULTRA` 复刻 FlClash 两段式通透感（约 28% 清晰穿透 + 72% `15.6dp` 模糊）+ 边缘折射 + 顶部/底部高光 + 极细暗线 + 自适应对比度染色；`STANDARD` 收敛为单段降采样模糊、关色散；`NONE` 纯实色浮层面。
     - **`buttonStyle(mode, colorScheme)`（顶栏圆按钮 / 胶囊按钮组）**：对应 FlClash `regular`。
     - **`lensStyle(mode, colorScheme)` & `lensContentStyle(mode, colorScheme)`（底栏抬起透镜）**：外扩边缘折射、`ULTRA` 保留色散与边缘微模糊（可按视频封面观感在实机微调）、深色模式亮度提亮（对齐 FlClash `1.33×`）。
     - **`menuStyle(mode, colorScheme)`（下拉菜单 / Popup）**：纯模糊（无 28% 清晰穿透，保可读性）、自适应对比度染色、单层大柔影。
     - **`alertStyle(mode, colorScheme)`（Dialog / AlertDialog / BottomSheet）**：更宽的柔和模糊 + 顶部高光细线 + 深色模式提亮。
     - **`bannerStyle(mode, colorScheme, tint)`（Snackbar）**：轻通透玻璃条。
   - **表面明度层级（已定案）**：
     - 浅色模式保留品牌粉润质感（[Color.kt](../../../app/src/main/java/com/av123/video/ui/theme/Color.kt) 不洗成冷灰）。
     - 深色模式沿用玫瑰/梅色低饱和色调，按 FlClash 思路拉大 `surface` / `surfaceContainer` / `surfaceContainerHigh` / `surfaceContainerHighest` 的明度级差，解决深色卡片与浮层糊在一起的问题。
3. **新增按压弹性修饰符 `ui/components/ElasticPress.kt`**
   - 复刻 FlClash `ElasticPress` 弹簧微膨与轻微拖拽跟手（按下即膨 `k=311, ζ=0.593`），供顶栏玻璃圆按钮、`SiteSwitcherPill`、弹窗按钮等统一复用；仅作用于 `graphicsLayer`，不影响布局与命中热区。

---

### 阶段 3：主 Window 内嵌浮层 `InWindowOverlayHost`（真·实时液态玻璃折射）

**目标**：让 `AppDialog`、`AppAlertDialog`、`AppModalBottomSheet`、`AppDropdownMenu`、`AppPopup`、`VideoPreviewDialog` 全部在主 Window 内采样 `rootHazeState` 实现真实实时折射与玻璃融合。

1. **新增 `ui/components/InWindowOverlayHost.kt`**
   - 在 `MainActivity` 中置于 `AppLockGate { InWindowOverlayHost { VideoHubApp() } }`。
   - 状态模型：`InWindowOverlayController` 维护有序 `entries: SnapshotStateList<OverlayEntry>`（含 `id`、`zIndex`、`type`、`scrimSpec`、`dismissOnBackPress`、`dismissOnClickOutside`、`onDismissRequest`、`content`）。
   - **关键工程约束**：
     - **有限递增 `zIndex`**：底页固定 `0f`，浮层依次 `1f, 2f, ...`（绝不使用 `Float.POSITIVE_INFINITY` / `NaN`）。
     - **多层折射策略**：每层默认仅采样低于自己的层（或仅底层主内容 `zIndex == 0f` + 非玻璃 scrim），由 `HazeInput.Sources` 精确过滤。
     - **触控 / 焦点 / 无障碍隔离**：遮罩层拦截全部下层点击/滑动；屏蔽底层无障碍聚焦，确保 TalkBack 聚焦在最顶层浮层。
     - **BackHandler LIFO 栈**：仅最顶层且未锁屏、允许返回的 entry 激活 `BackHandler`。
     - **系统栏与键盘避让**：各类型自行处理 `statusBarsPadding()` / `navigationBarsPadding()` / `imePadding()`。
     - **应用锁协同**：`LocalAppLockState.current?.unlocked == false` 时暂停重绘并禁止 BackHandler 与点击关闭；解锁后完整保留状态。
2. **改造 [AppModalOverlays.kt](../../../app/src/main/java/com/av123/video/ui/components/AppModalOverlays.kt)（保持对外 API 签名不变）**
   - `AppDialog`：全屏柔暗遮罩 + 弹性缩放/淡入动画（`1.2 → 1.0` 入场、淡出退场），容器按 `GlassStyle.alert`。
   - `AppAlertDialog`：基于 `AppDialog` 渲染 M3 规范布局与单层柔影。
   - `AppModalBottomSheet`：支持 `SheetState` 展开/半展/拖拽关闭、拖拽手柄、`navigationBarsPadding()` + `imePadding()`、顶部连续大圆角玻璃材质。
   - `AppDropdownMenu` & `AppPopup`：调用处挂载零尺寸锚点测量节点（`onGloballyPositioned` + `boundsInRoot`），宿主内复用 `PopupPositionProvider` 完成定位与边缘翻转避让；动画采用**从锚点出发的弹簧缩放 + 玻璃渐变展开**（替代手写 128 射线 `gooPairOutline` 液滴轮廓）。
   - **清理旧补丁**：移除 `WindowLockGuardState`、`syncDialogWindowForAppLock`、`AppDialogWindowLockEffect`、`AppPopupWindowLockEffect` 及 `VideoPreviewDialog` 依赖的 `LocalPreviewOpen` 整窗 `.blur(24.dp)` workaround（播放器继续保持 `texture_view` 并联动 `LocalAppLockState` 暂停）。
   - **兼容性核查**：逐一检查 32 个调用文件中依赖 `usePlatformDefaultWidth`、`PopupProperties.focusable` 或全屏自定义背景/手势的特殊弹窗（如 `ZoomableCoverDialog`、`ActressCoverCropSheet`）。
3. **验证点**：
   - 裸调用自查：`git grep -n -E "(^|[^A-Za-z0-9_])(AlertDialog|ModalBottomSheet|DropdownMenu|ExposedDropdownMenu|TooltipBox|Dialog|Popup)\s*\(" app/src/main/java`
   - 验证多层嵌套浮层（如底部抽屉上再开确认弹窗、弹窗内开下拉菜单）返回键顺序、遮罩点击及应用锁覆盖。

---

### 阶段 4：悬浮底栏液态玻璃透镜物理（`FloatingGlassDock`）

**目标**：1:1 复刻 FlClash `NavigationDock` 的视觉与手感，兼容现有 3/4 槽位配置与贴底 ↔ 悬浮切换。

1. **增量拆分**
   - `ui/navigation/DockPhysics.kt`（纯 Kotlin + 可单测）：`DockLayout`（3/4 槽位自适应）、`rubberBand(overshoot, limit)`、100ms 速度惯性预测 `projectFlingIndex(...)`、弹簧参数常量（`press k=311/ζ=0.593`、`follow k=1024/ζ=0.9`、`jelly k=100/ζ=0.4`、`lift 250ms`、`travel 400ms/bounce 0.15`）。
   - `ui/navigation/FloatingGlassDock.kt`：悬浮胶囊与双层透镜渲染。
   - [AppBottomBar.kt](../../../app/src/main/java/com/av123/video/ui/navigation/AppBottomBar.kt)：保留贴底模式与 `morph` 切换入口，悬浮态承载 `FloatingGlassDock`。
2. **核心交互与渲染细节**
   - **原始指针直通**：`pointerInput` 监听 `DOWN / MOVE / UP / CANCEL`，按下即膨 + 指尖径向光晕 + 选中项指示器抬升为**透明液态透镜**（四边各外扩 `8dp`、投柔和外阴影）。
   - **拖拽切 Tab & 震动 & 果冻形变**：过 `touchSlop` 后紧跟手指横向移动；跨槽位轻震动（尊重 `hapticsEnabled`）；速度/制动加速度驱动横向拉长（最高 +20%）与纵向压扁；越过两端触发整根胶囊橡皮筋拉伸。
   - **双层裁剪逐像素变色与放大**：`outside` 保持 `onSurfaceVariant` 并排除透镜区域；`inside` 裁剪进透镜胶囊，着 `primary` 色并随 `lift` 放大 `1.16×`；`ULTRA` 档叠加独立 `hazeGlass(lensContentStyle)`，`STANDARD` 仅放大染色，`NONE` 保留位移放大。
   - **回顶语义保留**：轻点已选中项仍递增 `scrollToTopTicks[route]`。
3. **验证点**：新增 `DockPhysicsTest.kt` 单元测试。

---

### 阶段 5：顶栏透明化 `FloatingGlassHeader`、`hazeGlassContainer` 与分段控制器

**目标**：统一全部一级页透明悬浮顶栏，融合玻璃按钮组，增强 `SiteSwitcherPill` 物理手感。

1. **新增 `ui/components/FloatingGlassHeader.kt`**
   - **8 阶 `easeInOut` 渐变透明遮罩 + `16dp` 下溢出**：无硬边模糊、无分割线；支持调参 `fadeStart` 优化标题区可读性（改善 FlClash 原版滚动时轻微叠字）。
   - **玻璃操作按钮与容器融合**：`GlassIconButton`（44dp 圆形 + `ElasticPress`）与 `GlassButtonGroup`（底层使用 Haze 原生 **`hazeGlassContainer(mergeDistance = 16.dp)`**）。
2. **全量接入一级页面**
   - [HomeScreen.kt](../../../app/src/main/java/com/av123/video/ui/screens/home/HomeScreen.kt)：内容区铺到顶栏下；协调品牌字标 + `SiteSwitcherPill` + 右上 `hazeGlassContainer` 融合按钮组（搜索 / 分栏）；**分类胶囊 `LazyRow` 右缘增加柔和水平渐隐遮罩**。
   - `FollowedScreen.kt`、`HistoryScreen.kt`、`FavoritesScreen.kt`、`ProfileScreen.kt`：统一接入 `FloatingGlassHeader` + 玻璃圆按钮（`ProfileComponents.kt` 内部光晕磨砂保持运行在 Haze 2.3.0）。
   - 二级页（`SettingsScreen`、`ChannelsScreen`、`SearchScreen` 等）：返回按钮与右侧主操作按需接入圆形玻璃按钮。
3. **增强 [SiteSwitcherPill.kt](../../../app/src/main/java/com/av123/video/ui/components/SiteSwitcherPill.kt)**
   - 保留与 `SiteHorizontalPager` 的 `selectionFraction` 实时双向联动；
   - 增加按压抬起透明玻璃透镜、拖拽切站、速度拉伸/压扁、双层裁剪染色/字重变化；`ULTRA` 使用温和折射参数保小字清晰。

---

### 阶段 6：一级 Tab 切换宿主 `TopLevelTabHost` 与设置页升级

**目标**：实现流畅的 `SLIDE / FADE` 双模式切换、跨页跳过中间页、快照合成，同时不破坏首页横滑切站与二级页预测性返回。

1. **新增 `ui/navigation/TopLevelTabHost.kt`**
   - 在 `CompactShell` 与 `ExpandedShell`（左栏）内，将一级目的地收束为单一 `Routes.TOP_LEVEL_HOST` 路由内的常驻容器：
     - **禁止内容区左右滑手势切底栏**（保留 `SiteHorizontalPager` 左右切站）。
     - **双模式动画**：
       - `TabAnimationMode.SLIDE`（300ms `easeOut`，**默认**）：两页**连同各自的 `FloatingGlassHeader`** 平滑横向滑入/滑出，底部固定 `FloatingGlassDock` 同步实时折射离场页与入场页。
       - `TabAnimationMode.FADE`（220ms `easeInOut`，可选）：原地交叉淡化。
     - **跨页重排**：从 Tab 0 直接切 Tab 3 时，仅并排挂载源页与目标页，跳过中间 Tab。
     - **切换期快照合成**：动画期间用 `rememberGraphicsLayer()` 记录并绘制源/目标页快照，结束后切回实时树。
     - **非活跃页降载**：保持滚动位置与 ViewModel 状态，暂停轮播/非必要动画 tick。
   - **二级页保留在 `NavHost`**：继续享受 Navigation Compose `2.9.8` 预测性返回。
2. **设置页升级（[SettingsAppearanceSection.kt](../../../app/src/main/java/com/av123/video/ui/screens/settings/SettingsAppearanceSection.kt)）**
   - 新增「液态玻璃强度」（`关闭 / 标准 / 极致`）、「选项卡动画」（`滑动 / 淡入淡出`）及精简版实时缩略预览卡片。
3. **文档与更新日志同步**
   - 同步更新 `app/src/main/java/com/av123/video/ui/screens/about/AppChangelog.kt` 与 `README.md`（注明 `minSdk 33`、Haze 2.3.0 与新外观特性，遵守中性用语规范）。

---

## 3. 验证与验收矩阵

### 3.1 自动化构建与单测
- `./gradlew :app:testDebugUnitTest`（新增 `DockPhysicsTest`、`InWindowOverlayStackTest`、`TopLevelTabOrderTest`、`SettingsGlassPrefsTest`）
- `./gradlew :app:compileDebugKotlin :app:compileReleaseKotlin :app:compileDebugAndroidTestKotlin :app:lintDebug`
- 裸调用自查：`git grep -n -E "(^|[^A-Za-z0-9_])(AlertDialog|ModalBottomSheet|DropdownMenu|ExposedDropdownMenu|TooltipBox|Dialog|Popup)\s*\(" app/src/main/java`

### 3.2 真机验收清单（Android 15 / 120Hz）
- **视觉矩阵**：浅色 / 深色 × 液态玻璃（`关闭 / 标准 / 极致`）× 选项卡动画（`滑动 / 淡入淡出`）× 3 / 4 Tab 底栏。
- **手感验证**：底栏按住抬起、拖拽停在两 Tab 正中观察双层裁剪放大与折射、快速甩动预测、两端橡皮筋拉伸；`SiteSwitcherPill` 按压/拖拽与 `HorizontalPager` 联动。
- **顶栏与融合**：一级页滚动穿过 `FloatingGlassHeader` 无硬边且标题清晰；右上融合按钮组过渡自然。
- **内嵌浮层与应用锁**：`AppAlertDialog`、`AppModalBottomSheet`、`AppDropdownMenu`（边缘翻转）、`VideoPreviewDialog` 均真实折射背后画面；多层嵌套浮层逐层返回；锁定瞬间 `AppLockDialog` 与 `FLAG_SECURE` 完整遮盖所有浮层且视频暂停（`texture_view` 无黑帧/穿透）。
- **性能基线**：`adb shell dumpsys gfxinfo com.av123.video` 抽检首页快速滚动、底栏拖拽与弹窗开关帧耗时。

---

## 4. 风险与应对

| 风险 | 影响 | 应对措施 |
|---|---|---|
| Haze 2.3.0 传递依赖 `kotlin-stdlib:2.4.21` 与 `org.jetbrains.compose 1.13.0` | 仓库当前 `kotlin=2.3.20`、`ksp=2.3.12`、`composeBom=2026.09.00`，可能触发 metadata/API 冲突 | 阶段 1 首步先跑 Gradle 编译验证，按需同步升级 `kotlin` / `ksp` 与 `composeBom`，单独验通后再进阶段 2 |
| `InWindowOverlayHost` 锚点定位或软键盘避让异常 | 下拉菜单错位 / 输入框被遮挡 | 优先验证高密度页面（筛选栏、收藏夹、设置输入框、裁剪页）并补单测 |
| `TopLevelTabHost` 常驻 3–4 页内存略增 | 低概率增加初始内存 | 非活跃页暂停轮播/动画；必要时仅保最近访问页与当前页 |
| `minSdk` 升至 `33` | 不再支持 Android 12 及以下安装 | 在 `README.md` 与发版说明中明确标注 |

---

## 5. 已定案决策清单

1. **SDK 与 Haze 版本**：`compileSdk 37.1`（本地已安装 `platforms;android-37.1`），直接升级 **Haze `2.3.0`**（`haze` / `haze-blur` / `haze-glass` / `haze-glass-material3`）。
2. **最低版本与导航**：`minSdk = 33`，`navigation-compose` 锁定 `2.9.8`。
3. **默认值**：`floatingNavBar = true`、`liquidGlassMode = ULTRA`、`tabAnimation = SLIDE`（设置页可切 `FADE`）。
4. **色彩层级**：浅色保留现有品牌粉润质感；深色沿用玫瑰/梅色低饱和色调并拉大 `surfaceContainer*` 明度级差。
5. **液滴粘连平替**：使用 Haze 原生 `hazeGlassContainer`，弹出菜单采用锚点弹簧缩放 + 玻璃渐变展开。
