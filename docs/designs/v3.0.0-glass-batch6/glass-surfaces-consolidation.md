# GlassSurfaces.kt 组件层收口草案与架构演进备忘（Batch 6）

- **状态**：设计草案（**未合入业务代码**，按 Batch 6 硬性边界仅落盘方案与评估）
- **代码基线**：`release/v2.4.5-glass` @ `d7bdccc`
- **关联计划**：[v3.0.0-glass 分批修复计划](../../plans/v3.0.0-glass-remediation/README.md)
- **基准对比**：[Batch 5 vs Batch 1 帧率复测与 Haze 2.3 实验报告](../../baselines/v3.0.0-glass/batch6-haze23-experiments.md)

---

## 1. 现状盘点（HEAD `d7bdccc`）

经 `git grep` 核验，全仓共有 **23 处 `.hazeGlass(`**、**4 处 `.hazeBlur(`**、**24 处 `HazeInput.Sources(`**、**25 处 `.hazeSource(`**、**0 处 `hazeGlassContainer(`** 调用（`GlassButtonGroup` 单成员容器已在 Batch 5 移除）。

### 1.1 `.hazeGlass` 业务调用分布（23 处）

| 归类 | 文件与行号 | 用途 | 重复模板特征 |
| --- | --- | --- | --- |
| **浮层/弹窗**（4） | `AppModalOverlays.kt:468` / `:676` / `:869`、`VideoPreviewDialog.kt:416` | AlertDialog / BottomSheet / DropdownMenu / 预览卡 | `shadow → clip → hazeGlass(overlayHazeInput) → border` + `NONE` 回退 `Surface` |
| **提示横幅**（1） | `AppSnackbar.kt:194` | 底部液态玻璃胶囊提示条 | `shadow → clip → hazeGlass(bannerStyle)` + `NONE` 回退 `Surface` |
| **顶栏与按钮组**（2） | `FloatingGlassHeader.kt:327` / `:390` | 圆形玻璃按钮 / 融合按钮组 | `shadow → clip → hazeGlass(buttonStyle)` + `NONE` 回退 `Surface` |
| **可点击下拉/范围胶囊**（3） | `WorkspaceSwitcherChip.kt:140`、`StatsScreen.kt:343`、`FollowedScreen.kt:737` | 空间切换 / 统计范围 / 关注站点偏好胶囊 | 几乎逐字重复的 `elasticPress → shadow → clip → hazeGlass` + `NONE` 回退 `Surface` |
| **筛选/分组/输入胶囊**（6） | `ChannelFilterComponents.kt:184` / `:377`、`FollowedSplitContent.kt:753` / `:863`、`SearchScreen.kt:408` / `:748` | 重置圆按钮、筛选下拉胶囊、右侧悬浮分组头、搜索框、联想面板 | `shadow → clip → hazeGlass` + `NONE` 回退 `background` |
| **底栏与切换透镜**（5） | `FloatingGlassDock.kt:441` / `:539` / `:631`、`SiteSwitcherPill.kt:492` / `:534` | 悬浮底栏胶囊、抬起透镜外层与内容层、切站胶囊与透镜 | 高定制物理拖拽/果冻形变/两段裁剪，不宜强行抽象掉内部几何 |
| **设置预览缩略图**（2） | `SettingsGlassPicker.kt:323` / `:354` | 档位预览小按钮与微缩底栏 | 纯演示缩略图，无点击/无浮层层级 |

### 1.2 `.hazeBlur` 调用分布（4 处）

| 文件与行号 | 用途 | 备注 |
| --- | --- | --- |
| `FloatingGlassHeader.kt:226` | 顶栏渐进模糊遮罩 | 已有 `glassMode != NONE && hazeState != null` 保护 |
| `ProfileComponents.kt:442` | 个人页「今日观看」内嵌毛玻璃入口 | Batch 5 已补齐 `useInnerBlur`（`NONE` 跳过模糊） |
| `ProfileComponents.kt:502` | 个人页 1×4 光学毛玻璃数据托盘 | Batch 5 已补齐 `useInnerBlur` |
| `ProfileComponents.kt:1068` | 封面角标计数徽章 | **遗留小缺口**：当前未受 `LocalLiquidGlassMode.current != NONE` 门控（建议后续顺手补齐） |

---

## 2. 收口设计：`ui/theme/GlassSurfaces.kt`

### 2.1 设计目标与约束

1. **单一真源**：将「外层 `Modifier.shadow` → `clip(shape)` → `hazeGlass / hazeBlur` → 可选 `border` → `NONE` 档实色回退」收拢到一个文件，禁止业务层重复手写阴影 alpha 与 `NONE` 分支。
2. **不削弱 `ULTRA` 光学参数**：内部继续复用 `GlassStyles.*` 既有工厂，不改任何 `ULTRA` 参数。
3. **安全与层级默认对齐**：浮层类组件默认经由 `overlayHazeInput(overlayHazeState, overlayZIndex)` 采样严格低于自身 `zIndex` 的层；禁止裸调原生弹窗（仅供 `AppModalOverlays.kt` 等内部复用）。
4. **零额外组合层开销**：优先提供 `Modifier` 辅助或薄 `Box` 容器，避免多层嵌套 `Surface` 带来额外的 `measure` / `draw` 开销。
5. **克制抽象**：保留 `FloatingGlassDock` 与 `SiteSwitcherPill` 的果冻透镜与两段裁剪几何逻辑，只收口它们的外层胶囊底座与通用阴影参数。

### 2.2 拟定公开 API 草案

```kotlin
package com.av123.video.ui.theme

/**
 * 统一的液态玻璃表面配置（集中表达阴影真源、圆角、描边与 NONE 兜底底色）。
 * 严禁在此绕开 AppShapes 或重新开启非透明 GlassStyle.edgeShadow。
 */
@Immutable
data class GlassSurfaceElevation(
    val darkElevation: Dp,
    val lightElevation: Dp,
    val darkShadowAlpha: Float,
    val lightShadowAlpha: Float,
)

object GlassSurfacePresets {
    val Pill = GlassSurfaceElevation(5.dp, 4.dp, 0.24f, 0.10f)
    val HeaderButton = GlassSurfaceElevation(5.dp, 4.dp, 0.24f, 0.10f)
    val FilterChip = GlassSurfaceElevation(4.dp, 3.dp, 0.24f, 0.10f)
    val FloatingBar = GlassSurfaceElevation(10.dp, 8.dp, 0.34f, 0.06f)
    val Snackbar = GlassSurfaceElevation(8.dp, 8.dp, 0.34f, 0.12f)
    val Menu = GlassSurfaceElevation(8.dp, 8.dp, 0.50f, 0.14f)
    val SheetOrDialog = GlassSurfaceElevation(16.dp, 16.dp, 0.55f, 0.16f)
}

/** 1. 通用胶囊/按钮/筛选条/悬浮分组头（覆盖约 12 处调用） */
@Composable
fun AppGlassPill(
    hazeState: HazeState?,
    style: GlassStyle,
    modifier: Modifier = Modifier,
    shape: Shape = AppShapes.Pill,
    elevation: GlassSurfaceElevation = GlassSurfacePresets.Pill,
    fallbackColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    fallbackBorder: BorderStroke? = null,
    glassBorder: BorderStroke? = null,
    interactionSource: MutableInteractionSource? = null,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
)

/** 2. 弹窗/底部抽屉/下拉菜单/视频预览卡片（覆盖 4 处浮层调用，内建 overlayHazeInput） */
@Composable
fun AppGlassSheet(
    overlayHazeState: HazeState?,
    overlayZIndex: Float,
    style: GlassStyle,
    shape: Shape,
    modifier: Modifier = Modifier,
    elevation: GlassSurfaceElevation = GlassSurfacePresets.SheetOrDialog,
    fallbackColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    fallbackTonalElevation: Dp = 6.dp,
    border: BorderStroke? = null,
    content: @Composable BoxScope.() -> Unit,
)

/** 3. 顶栏与底栏玻璃底座（FloatingGlassHeader 渐变模糊 / FloatingGlassDock 外层胶囊） */
@Composable
fun AppGlassBar(
    hazeState: HazeState?,
    style: GlassStyle,
    shape: Shape,
    modifier: Modifier = Modifier,
    elevation: GlassSurfaceElevation = GlassSurfacePresets.FloatingBar,
    shadowScale: Float = 1f,
    fallbackColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    content: @Composable BoxScope.() -> Unit,
)

/** 4. 局部背景模糊（顶栏渐进遮罩、个人页卡片内托盘、封面计数角标；强制遵守 NONE 档门控） */
@Composable
fun Modifier.appGlassBackdropBlur(
    hazeState: HazeState?,
    style: HazeBlurStyle,
    enabled: Boolean = true,
    fallbackColor: Color = Color.Transparent,
): Modifier
```

> 说明：`AppGlassLens`（抬起透镜）仅在 `FloatingGlassDock` 与 `SiteSwitcherPill` 两处使用且高度依赖动态形变与双层裁剪，暂不建议强行抽为独立组件，仅在 `GlassSurfaces.kt` 内保持文档说明即可。

---

## 3. 渐进迁移顺序与收益预估

建议后续单开 PR 分 3 步增量落地（每步严格遵守 `AGENTS.md` 原子提交，不混入光学参数调整）：

1. **Step 1 — 零风险去重（最高 ROI）**
   - 新增 `ui/theme/GlassSurfaces.kt`（纯新增，不影响既有界面）；
   - 迁移 3 处几乎完全重复的下拉胶囊：`WorkspaceSwitcherChip.kt`、`StatsScreen.kt`（`StatsScopeChip`）、`FollowedScreen.kt`（站点偏好胶囊）；
   - 顺手将 `ProfileComponents.kt:1068` 封面计数角标接入 `appGlassBackdropBlur` 以补齐 `NONE` 档门控。
2. **Step 2 — 常规业务胶囊与浮层统一**
   - 迁移 `AppSnackbar.kt`、`FloatingGlassHeader.kt`（按钮与按钮组）、`ChannelFilterComponents.kt`、`FollowedSplitContent.kt`、`SearchScreen.kt`；
   - 迁移 `AppModalOverlays.kt`（3 处）与 `VideoPreviewDialog.kt` 到 `AppGlassSheet`（改动后务必跑原生弹窗裸调用 `git grep` 扫描）。
3. **Step 3 — 保持定制边界**
   - `FloatingGlassDock` / `SiteSwitcherPill` / `SettingsGlassPicker` 维持现状（或仅复用 `GlassSurfacePresets` 阴影常量），避免为了形式统一增加抽象层复杂度。

预期收益：消除约 **300–380 行** 重复的 `shadow / clip / hazeGlass / NONE Surface` 样板代码；后续调整阴影规格、无障碍策略或 `HazeSourceRetention` 时只需改 **1 个文件**。

---

## 4. Haze 2.3 高阶 API 接入评估草案

基于对 Haze `2.3.0` AAR 字节码的核验（实测对比数据见 [基准报告](../../baselines/v3.0.0-glass/batch6-haze23-experiments.md)）：

### 4.1 `GlassStyle` 交互态（`pressed` / `hovered` / `focused` + `interactionSource`）

- **API 核验**：`GlassStyleScope` 提供 `pressed {}` / `hovered {}` / `focused {}`、`interactionLightRadiusFraction(Float)`、`interactionPositionAnimationSpec(...)`；`GlassInteractionScope` 提供 `lightingIntensity`、`refractionMultiplier`、`whitePointDelta`、`scale(x, y)`、`animate(...)`；`hazeGlass(..., interactionSource = ...)` 原生接入 `GlassInteractionController`。
- **接入建议**：
  - **推荐接入点**：`AppGlassPill` / `FloatingGlassHeader` 圆形玻璃按钮 / `ChannelFilterComponents` 筛选胶囊（这类控件当前仅依赖普通 ripple 或静态 `elasticPress()`）。接入时统一用 `MutableInteractionSource` 并把 `pressed { scale(0.96f); lightingIntensity(0.28f) }` 放在 `GlassStyles.buttonStyle` / `tintedGlassStyle` 的可选项中，**注意深色 OLED 下不要把 `whitePointDelta` / `lightingIntensity` 拉得过高**，避免按压边缘过曝。
  - **不推荐接入点**：`SiteSwitcherPill` 与 `FloatingGlassDock`（已拥有自定义拖拽/抬起果冻透镜物理动画，叠加 `GlassInteractionController` 会造成双重缩放与状态竞争）。
  - **与 `elasticPress()` 的互斥原则**：同一按钮启用 `GlassStyle.pressed { scale(...) }` 后应移除外层 `elasticPress()`，避免双倍缩放。

### 4.2 `GlassAccessibilitySettings` 与 `LocalGlassAccessibilitySettings`

- **API 与字节码核验（关键避坑）**：
  - `GlassAccessibilityKt.LocalGlassAccessibilitySettings` 提供 `GlassAccessibilitySettings(reduceTransparency, increaseContrast, showBorders, reducedTransparencyFallbackColor)`；
  - 经 `javap` 核验 `GlassRenderParamsKt.withAccessibility(...)`：
    1. `reduceTransparency = true` **并不会跳过模糊或回到纯实色**，而是将 `blurRadiusPx * 1.5f`（钳位至 `[ReducedTransparencyMinimumBlurRadius, 256px]`）并清零折射；
    2. `increaseContrast = true` 或 `showBorders = true` 会强制抬高 **`contrast >= 0.16f`**、**`specularIntensity >= 0.58f`**、**`edgeShadow.alpha >= 0.32f`**！
  - **风险结论**：若直接向 `LocalGlassAccessibilitySettings` 透传系统高对比度偏好，**会在深色 OLED 下重新引入我们已专门清零的 12/3/6/9 点高光白弧（`specularIntensity = 0.58f`）并重新引发双重阴影（`edgeShadow.alpha = 0.32f` + 外层 `Modifier.shadow`）**；且 `reduceTransparency = true` 反而增加 GPU 模糊半径开销。
- **映射草案**：
  - 继续以本仓 `LocalLiquidGlassMode.current == LiquidGlassMode.NONE` 作为「关闭/减弱透明」主真源（真正跳过模糊与折射、回退 `solidFallbackStyle` 实色表面）；
  - 后续若接入系统高对比度（如 Android `AccessibilityManager` / `Settings.Secure` 高对比度文本或用户开关），建议在 `GlassStyles.kt` / `GlassSurfaces.kt` 内**显式增强 `edgeOutline` 宽度与文字对比度并保持 `specularIntensity = 0f`、`edgeShadow = Color.Transparent`**，不要直接把 `increaseContrast = true` 交给 Haze `withAccessibility` 兜底。

---

## 5. `Navigation 3` 迁移与「减弱动效」备忘（低优先级，不改代码）

### 5.1 `Navigation 3` 长期评估

- **当前锁定原因**：`gradle/libs.versions.toml` 将 `navigation-compose` 锁在 **`2.9.8`**（注：2.10+ 的预测性返回改用 `navigationevent`，实机上不再跟手、退回系统缩放动画）。
- **评估结论（暂不迁移）**：
  1. 当前导航拓扑清晰稳定（单 `Activity` + `AppLockGate` + `TopLevelTabHost` 常驻 Tab + `NavHost` 二级页），`2.9.8` 预测性返回体验正常；
  2. 迁移 `Navigation 3` 需重写路由状态栈、`rememberUpdatedState` 闭包传参、Tab 常驻保留与 `hazeSource` 覆盖关系，属于大范围破坏性重构，且与当前液态玻璃性能无直接收益关联；
  3. **触发条件**：仅当 `navigation-compose` 出现阻断升级的安全/兼容问题，或 `Navigation 3` 稳定支持本项目所需的预测性返回跟手与 `hazeSource` 共享过渡时，再立项单开分支评估。

### 5.2 系统「减弱动效」（`ANIMATOR_DURATION_SCALE`）

- **现状**：业务代码未读取 `Settings.Global.ANIMATOR_DURATION_SCALE` 对弹性/无限动画降级；Haze `2.3.0` 的 `hazeGlass(..., reducedMotionPolicy = GlassReducedMotionPolicy.System)` 在字节码中会判定 `animatorDurationScale == 0f` 并自动收敛交互态响应。
- **建议**：维持低优先级备忘。若后续落地 `GlassSurfaces.kt` + 交互态，可顺带暴露 `reducedMotionPolicy = GlassReducedMotionPolicy.System`（零额外代码成本）；业务侧 `shimmer` 与 `Motion.*` 弹簧动画的全局减弱开关暂不介入，以免引入与现有 `SLIDE`/`FADE` Tab 动画设置重叠的产品状态。
