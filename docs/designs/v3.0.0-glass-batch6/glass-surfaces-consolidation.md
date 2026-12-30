# GlassSurfaces.kt 组件层收口草案与架构演进备忘（Batch 6）

- **状态**：**Step 1 + Step 2 已落地**（`6ccf765` / `88303a9` / `af115b6`；`Step 3` 定制组件按边界保留不动）
- **代码基线**：`release/v2.4.5-glass` @ `809c58b`（落地前基线）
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

## 2. 收口设计：`ui/components/GlassSurfaces.kt`

### 2.1 设计目标与约束

1. **单一真源**：将「外层 `Modifier.shadow` → `clip(shape)` → `hazeGlass / hazeBlur` → 可选 `border` → `NONE` 档实色回退」收拢到一个文件，禁止业务层重复手写阴影 alpha 与 `NONE` 分支。
2. **不削弱 `ULTRA` 光学参数**：内部继续复用 `GlassStyles.*` 既有工厂，不改任何 `ULTRA` 参数。
3. **安全与层级默认对齐**：浮层类组件默认经由 `overlayHazeInput(overlayHazeState, overlayZIndex)` 采样严格低于自身 `zIndex` 的层；禁止裸调原生弹窗（仅供 `AppModalOverlays.kt` 等内部复用）。
4. **零额外组合层开销**：优先提供 `Modifier` 辅助或薄 `Box` 容器，避免多层嵌套 `Surface` 带来额外的 `measure` / `draw` 开销。
5. **克制抽象**：保留 `FloatingGlassDock` 与 `SiteSwitcherPill` 的果冻透镜与两段裁剪几何逻辑，只收口它们的外层胶囊底座与通用阴影参数。

### 2.2 拟定公开 API 草案

```kotlin
package com.av123.video.ui.components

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

## 3. 迁移落地记录（Step 1 + Step 2 已完成）

已按 `AGENTS.md` 原子提交规范落地（纯结构收口，零光学参数回退，未接入 `GlassStyle.pressed` 或改动 `elasticPress()`）：

1. **Step 1 — 下拉胶囊与基础收口组件（`6ccf765`）**
   - 新增 `ui/components/GlassSurfaces.kt`（269 行，提供 `GlassSurfaceElevation`、`GlassSurfacePresets`、`Modifier.appGlassSurface`、`AppGlassPill`、`AppGlassSheet`、`AppGlassBar`、`Modifier.appGlassBackdropBlur`）；
   - 迁移 3 处下拉胶囊至 `AppGlassPill`：`WorkspaceSwitcherChip.kt`、`StatsScreen.kt`（`StatsScopeChip`）、`FollowedScreen.kt`（`FollowedSitePreferenceToggle`）。
2. **漏判修复 — 封面计数角标 `NONE` 档回退（`88303a9`）**
   - 将 `ProfileComponents.kt` 封面计数角标接入 `appGlassBackdropBlur`（`fallbackColor = Color.Black.copy(alpha = 0.68f)`），补齐 `NONE` 档模糊跳过。
3. **Step 2 — 常规业务胶囊与浮层统一（`af115b6`）**
   - 迁移至 `AppGlassPill` / `appGlassSurface` / `appGlassBackdropBlur`：`AppSnackbar.kt`、`FloatingGlassHeader.kt`（渐进遮罩、圆形按钮与按钮组）、`ChannelFilterComponents.kt`（重置圆钮与筛选下拉胶囊）、`FollowedSplitContent.kt`（2 处右侧悬浮分组头）、`SearchScreen.kt`（搜索输入框与联想面板，完整保留 Batch 2 层级顺序、顶边裁剪、隐藏底侧胶囊与高对比度 `panelStyle`）；
   - 迁移至 `AppGlassSheet`（内建 `overlayHazeInput`）：`AppModalOverlays.kt`（3 处：对话框/底抽屉/下拉菜单）与 `VideoPreviewDialog.kt`。
4. **Step 3 — 保持定制边界（不迁移）**
   - `FloatingGlassDock.kt`、`SiteSwitcherPill.kt`、`SettingsGlassPicker.kt` 维持定制结构不动（`ProfileComponents.kt` 个人页两处内嵌卡 `hazeBlur` 已具备 `useInnerBlur` 门控亦暂保留）。

实际效果：迁出 **16 处 `.hazeGlass` + 2 处 `.hazeBlur`**（共 11 个业务文件，净减约 **275 行**重复样板代码）；后续调整阴影规格或 `HazeSourceRetention` 时只需改 `GlassSurfaces.kt` 单一文件。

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

按产品决策不做无障碍相关功能，也不做评估。

---

## 5. `Navigation 3` 迁移评估备忘（低优先级，不改代码）

### 5.1 `Navigation 3` 长期评估

- **当前锁定原因**：`gradle/libs.versions.toml` 将 `navigation-compose` 锁在 **`2.9.8`**（注：2.10+ 的预测性返回改用 `navigationevent`，实机上不再跟手、退回系统缩放动画）。
- **评估结论（暂不迁移）**：
  1. 当前导航拓扑清晰稳定（单 `Activity` + `AppLockGate` + `TopLevelTabHost` 常驻 Tab + `NavHost` 二级页），`2.9.8` 预测性返回体验正常；
  2. 迁移 `Navigation 3` 需重写路由状态栈、`rememberUpdatedState` 闭包传参、Tab 常驻保留与 `hazeSource` 覆盖关系，属于大范围破坏性重构，且与当前液态玻璃性能无直接收益关联；
  3. **触发条件**：仅当 `navigation-compose` 出现阻断升级的安全/兼容问题，或 `Navigation 3` 稳定支持本项目所需的预测性返回跟手与 `hazeSource` 共享过渡时，再立项单开分支评估。

### 5.2 系统「减弱动效」（`ANIMATOR_DURATION_SCALE`）

按产品决策不做减弱动效相关功能，也不做评估。
