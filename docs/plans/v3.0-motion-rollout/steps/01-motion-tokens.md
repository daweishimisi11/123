# 第 01 步（P0）：动效节奏收口与底栏预览条弹簧化

> 前置依赖：无。请先阅读上级 [README.md](../README.md) 的全局硬约束。

## 视觉与手感变化

- **设置 → 底栏设置抽屉 → 顶部微缩预览条**：切换「3 个 / 4 个标签」或「悬浮 / 贴底」时，原来宽窄变化偏机械匀速（tween）；改完后变为轻柔的「先快后缓、稳稳刹停」弹性过渡，与真实悬浮底栏手感统一。
- **一级 Tab 切换 & 设置里液态玻璃预览小卡片**：两处原本各自复制了一份相同的缓动曲线常量，改完后统一引用 `Motion.kt` 真源，节奏完全一致且便于后续统一调校。

## 改动范围

1. `app/src/main/java/com/av123/video/ui/theme/Motion.kt`
   - 保留现有全部预设与默认值不变，避免一次性全仓视觉回归。
   - 新增命名缓动 token：
     - `DecelerateEasing = CubicBezierEasing(0f, 0f, 0.2f, 1f)`（替换两处散落重复常量）
     - `EmphasizedDecelerateEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)`（入场/展开/进度扫入）
     - `EmphasizedAccelerateEasing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)`（退场/收起）
     - `StandardEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)`（原地换内容）
     - `OvershootEasing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)`（仅非弹簧场景备用）
   - 新增弹簧预设：
     - `LayoutSpring`（`dampingRatio = 0.85f, stiffness = 500f`）：邻项让位与尺寸变化
     - `SettleSpring`（`dampingRatio = 0.7f, stiffness = 420f`）：拖拽松手落位
     - `NumberSpring`（`dampingRatio = 0.88f, stiffness = 420f`）：数字滚轮与进度平滑
   - 新增纯函数工具 `bounceToDampingRatio(bounce: Float): Float`（参考 Motion 换算并做安全钳位）与 `STAGGER_STEP_MS` / `STAGGER_MAX_ITEMS` 常量。
2. `app/src/main/java/com/av123/video/ui/navigation/TopLevelTabHost.kt`（L140）
   - 移除 `private val TabSlideEasing`，改为引用 `Motion.DecelerateEasing`。
3. `app/src/main/java/com/av123/video/ui/screens/settings/SettingsGlassPicker.kt`（L63）
   - 移除 `private val PreviewSlideEasing`，改为引用 `Motion.DecelerateEasing`。
4. `app/src/main/java/com/av123/video/ui/screens/settings/SettingsBottomBarSheet.kt`（L283-L292）
   - `BottomBarPreviewBox` 的 `previewWidth` 将 `animationSpec = Motion.pageEnter<Dp>()` 改为 `spring<Dp>(dampingRatio = 0.85f, stiffness = 500f)`（或在 `Motion.kt` 提供 `fun <T> layoutSpring(): SpringSpec<T>`）。
5. 单元测试：在 `app/src/test/...` 新增 `MotionTokensTest.kt`
   - 校验所有新增 `CubicBezierEasing` 在 `0f..1f` 采样调用 `transform()` 不抛异常，且 `transform(0f) ≈ 0f`、`transform(1f) ≈ 1f`。
   - 校验 `bounceToDampingRatio` 在边界与常见值下结果合理且恒为正。

## 验收标准

- `git grep -n "CubicBezierEasing" app/src/main/java` 仅命中 `Motion.kt`。
- `BottomBarPreviewBox` 在 3/4 个标签与悬浮/贴底间反复切换无闪烁、不折行。
- 验证命令：`.\gradlew.bat testDebugUnitTest compileDebugKotlin lintDebug --console=plain`（若 Gradle Daemon 退出码 5，可加 `--no-daemon`）。
- 建议提交：`refactor(motion): 收口缓动曲线与弹簧预设并优化底栏预览条过渡`（仅本地提交，不推送）。
