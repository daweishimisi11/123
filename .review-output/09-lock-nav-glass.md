# 模块 09 审查报告（AppLock / Navigation / Theme / Glass Components / Util）

统计：P0 = 0，P1 = 0，P2 = 0

## 审查说明
本报告覆盖 `ui/lock/AppLockGate.kt`、`ui/navigation/`（含 `FloatingGlassDock.kt`）、`ui/components/`（排除 `player/` 与纯图标，含 `SiteSwipeGesture.kt`、`GlassSurfaces.kt`）等模块。
默认关闭应用锁与防截屏、退场页 alpha=1f 置底、已知底栏 morph 突切等均按项目既有约束排除，不作为缺陷上报。

## 结论
本轮在限定阅读预算内未发现满足上报门槛（崩溃/数据损坏/隐私绕过/确定性泄漏/协程竞态/大面积无效重组）的硬伤，按“宁缺毋滥、零误报”原则记 **P0 = 0，P1 = 0，P2 = 0**。

## 已核实防护点（附源码证据）

### 1. 锁屏与待重锁期间 `FLAG_SECURE` 挂接与清除闭环完整
- `AppLockGate.kt` 通过 `DisposableEffect(mainActivity)` 注册 `setAppLockSecureProvider { lockState.isLockedOrPendingRelock() }`，`onDispose` 清空 provider，并经 `SideEffect { mainActivity?.updateSecureScreenFlag() }` 同步宿主窗口 `FLAG_SECURE`。
- 收到 `Intent.ACTION_SCREEN_OFF` 时执行 `lockState.lockImmediately()` 后立即调用 `mainActivity?.updateSecureScreenFlag()`，避免熄屏快照泄露。
- 独立锁屏窗口 `AppLockDialog`（`AppLockGate.kt:840-860`）在 `SideEffect` 中对比 `hostWindow` 与 `dialogWindow` 的 `FLAG_SECURE` 标志，不一致时对应 `addFlags`/`clearFlags`（`:853-859`），不会漏挂或残留。
- 现有测试覆盖：`app/src/test/java/com/av123/video/AppLockSecureFlagTest.kt`、`app/src/test/java/com/av123/video/ui/lock/AppLockPolicyTest.kt`。

### 2. `SiteSwipeGesture` 子级横滚拦截标记释放保护完善
- `SiteSwipeGesture.kt:62-77` `trackBlockedPointer` 使用 `try/finally { guard.release(down.id) }`，且 `release`（`:55-58`）仅在 `blockedPointerId == pointerId` 时清除，覆盖手指抬起、手势取消、滑动中组件移出组合三条路径，避免 `PointerId(0)` 残留导致切站手势永久失效。
- `excludeFromSiteSwipe`（`:94-95`）用 `rememberUpdatedState(canScroll)` 在按下时求值、`pointerInput(guard)` 固定 key，避免重组中断进行中手势。
- 现有测试覆盖：`app/src/test/java/com/av123/video/ui/components/SiteNavigationComponentsTest.kt`。

### 3. `FloatingGlassDock` 布局缓存与玻璃样式来源核查
- `FloatingGlassDock.kt:131,156-160` 中 `DockDestinations`、`DockLayout`、指示器宽度均通过 `remember` 按 key 缓存，`pointerInput`（`:274`）以 `layout.slotCount, layout.widthPx` 为 key。
- 玻璃样式统一复用 `GlassStyles.pillStyle/lensStyle/lensContentStyle` 工厂（`:132-134`），未发现裸拼 `GlassStyle` 或单节点乱套 `hazeGlassContainer` 的确凿性能硬伤。
