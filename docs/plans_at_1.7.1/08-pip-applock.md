# 08 · PiP 关闭行为、PiP 闪屏、应用锁延迟

覆盖问题 **#14 #15 #16**。必须在 `06-player-lifecycle.md` 之后执行（依赖其释放/暂停语义）。

> **红线**：`pipDismissedOnStop` 必须在 `super.onStop()` **之前**置位；清理要放在 `AppLockGate` 求值之后，否则标记会被提前清掉。

## 边界决策（D7）

用户明确指出：**离开 0s 自动锁这个设置本身是可用的**，真正的问题是 **PiP 关闭后完全不触发应用锁**。

因此本包**不新增"PiP 关闭必锁"规则**，只做一件事：让 PiP 关闭被视为一次**正常的进入后台**，从而让既有的 `relockAfterMs` 阈值（用户可设 0s）正常生效。

| 场景 | 期望行为 |
| --- | --- |
| 点 `×` / 拖到底部关闭 PiP | 立刻停止播放；标记为"已进入后台"；下次回到 App 按既有阈值判定（0s → 立即锁） |
| 点放大/恢复按钮回到 App | 继续播放；**不**标记后台；不触发锁 |

## 已确认根因

### #14

| 事实 | 位置 |
| --- | --- |
| `onPictureInPictureModeChanged(false)` 只把 `isInPipMode=false` 并回调，**不暂停、不标记后台** | `MainActivity.kt:240-247` |
| `VideoPlayer` 的 `ON_PAUSE` 在 PiP 中**直接 return**（不暂停） | `VideoPlayer.kt:225-232` |
| `VideoPlayer` **没有任何 `ON_STOP` 处理** | 全文件无 `ON_STOP` 分支 |
| `AppLockGate` 的 `ON_STOP` 用 `!isInPictureInPictureMode` 作为 guard 才 `markBackgrounded()` | `AppLockGate.kt:483-490` |
| PiP 模式下 Activity 处于 **PAUSED**（非 STOPPED）；关闭 PiP 才走到 STOPPED | 平台行为 |

→ 关闭 PiP 时，`isInPictureInPictureMode` 的翻转时机与 `ON_STOP` 的先后由平台决定（Android 12 常见回调晚到或缺失），两处 guard 同时失效 → **不停播 + 不标记后台 → 永不锁**。

**关键结论：当前代码无法区分"关闭 PiP"与"恢复回 App"**（两者都触发 `onPictureInPictureModeChanged(false)`）。唯一可靠区分信号是 **`onStop()`**：关闭 PiP 会走到 STOPPED，恢复回全屏不会。

### #15

| 事实 | 位置 |
| --- | --- |
| `isInPipMode` 只在 `onPictureInPictureModeChanged` 里置位，比窗口 resize **晚至少一帧** | `MainActivity.kt:245` |
| 置位前播放区仍是 `fillMaxWidth().aspectRatio(16/9)`，且顶栏仍在、背景为 `window_background #FFF8F7` | `DetailScreen.kt:325-326`、`:1120-1126`、`:505-516` |
| 缓存徽标只排除 `isInPip` | `VideoPlayer.kt:1035-1049` |
| 控制条只排除 `isInPip` | `VideoPlayer.kt:963-968` |
| `setSeamlessResizeEnabled(true)` 缩放的是**整个 Activity 窗口**，不是仅视频 | `MainActivity.kt:188-191` |

→ 竖屏白边：布局晚一帧切到 PiP 形态；横屏闪秒数：缓存徽标晚一帧隐藏。

### #16

| 事实 | 位置 |
| --- | --- |
| `applySecureScreenFlag` 只 add/clear `FLAG_SECURE`，调用点仅 `onCreate` 与 `SideEffect` | `MainActivity.kt:263-269`、`:320`、`:343` |
| 锁遮罩是 Compose 状态驱动：`ON_RESUME` 才置 `unlocked=false`，**下一帧**才组合遮罩 | `AppLockGate.kt:492-498`、`:631-670` |
| 非 PiP 时遮罩还是**独立 Dialog 窗口** | `AppLockGate.kt:663-669` |
| 全仓无 `OnPreDrawListener`、无 starting window 控制、无 `setRecentsScreenshotEnabled` | grep 确认 |

→ 关防截屏时，系统用"最后一次可见画面"（App 内容）作为解锁过渡的起始快照；开防截屏时该快照被屏蔽，所以正常。

## 涉及文件

| 文件 | 改动 |
| --- | --- |
| `app/src/main/java/com/av123/video/MainActivity.kt` | PiP 关闭标记、进入前预置标记、临时 FLAG_SECURE |
| `app/src/main/java/com/av123/video/ui/lock/AppLockGate.kt` | `ON_STOP` guard 改用 PiP 关闭标记 |
| `app/src/main/java/com/av123/video/ui/components/player/VideoPlayer.kt` | 新增 `ON_STOP` 暂停；缓存徽标/控制条排除"正在进入 PiP" |
| `app/src/main/java/com/av123/video/ui/screens/detail/DetailScreen.kt` | 布局用"正在进入 PiP"提前切换 |

## 修改要点

### #14 关闭 PiP = 正常进入后台

**1.1 `MainActivity` 新增两个状态**

```kotlin
/** PiP 已激活，等待判定是"关闭"还是"恢复" */
@Volatile private var wasInPipMode = false

/** 在 onStop 中判定为"PiP 被关闭"，供 AppLockGate / VideoPlayer 读取 */
@Volatile var pipDismissedOnStop: Boolean = false
    private set

override fun onPictureInPictureModeChanged(isInPip: Boolean, newConfig: Configuration) {
    super.onPictureInPictureModeChanged(isInPip, newConfig)
    isInPipMode = isInPip
    wasInPipMode = wasInPipMode || isInPip
    pipModeChangedListener?.invoke(isInPip)
}

override fun onStop() {
    // 必须在 super.onStop() 之前置位：Lifecycle ON_STOP 在 super 中派发
    if (wasInPipMode) {
        pipDismissedOnStop = true
        wasInPipMode = false
    }
    super.onStop()
}

override fun onResume() {
    super.onResume()
    // 恢复回全屏的路径不会经过 onStop，这里清掉可能残留的标记
    if (isInPictureInPictureMode) return
    pipDismissedOnStop = false
}
```

**注意**：`onResume` 里清标记要放在 `super.onResume()` **之后**，否则会早于 `AppLockGate` 的 `ON_RESUME` 求值，导致标记被提前清掉、判定失效。若时序仍不稳，改为在 `AppLockGate` 求值后再清（通过回调）。

**1.2 `AppLockGate.kt:483-490` guard 改写**

```kotlin
Lifecycle.Event.ON_STOP -> {
    val activity = context.findActivity()
    val pipActive = activity?.isInPictureInPictureMode == true
    val pipDismissed = (activity as? MainActivity)?.pipDismissedOnStop == true
    // 仅在"真正处于 PiP 中"时跳过；PiP 被关闭时必须标记后台
    if (!pipActive || pipDismissed) markBackgrounded()
}
```

这样：
- 关闭 PiP → `pipActive=false`（或 `pipDismissed=true`）→ `markBackgrounded()` → 下次 `ON_RESUME` 走既有阈值（0s 则立刻锁）。
- 正常 Home 键 → `pipActive=false` → 照旧。
- 恢复回全屏 → 不触发 `ON_STOP` → 不标记 → 不锁。

**1.3 `VideoPlayer` 新增 `ON_STOP` 暂停**

在 `VideoPlayer.kt:221-248` 的 `LifecycleEventObserver` 中补一个分支：

```kotlin
Lifecycle.Event.ON_STOP -> {
    reportProgress()
    // PiP 关闭 / 正常退到后台：必须停播；PiP 恢复不会走 ON_STOP
    player.playWhenReady = false
    wasPlayingOnPause = false   // 后台返回不自动续播（与 PiP 恢复区分）
}
```

**为什么不会误伤 PiP 恢复**：从 PiP 恢复回全屏时 Activity 从 PAUSED → RESUMED，**不经过 STOPPED**，因此不会触发 `ON_STOP`。

**1.4 与 `06` 包的协同**

`06` 包把 `onDispose` 的 `releasePlayer` 去掉了。PiP 关闭时 Activity 会 STOP 但通常不 DESTROY，因此播放器实例仍在。`ON_STOP` 的 `playWhenReady=false` 足以停播。若系统在 PiP 关闭后销毁 Activity，则由 `ON_DESTROY` 的既有 `releasePlayer` 兜底。

### #15 PiP 闪屏

**2.1 进入前预置标记**

`MainActivity.enterPictureInPictureNow()`（`:208-218`）：

```kotlin
fun enterPictureInPictureNow(): Boolean {
    if (!supportsPictureInPicture()) return false
    if (isInPictureInPictureMode) return true
    val (params, _) = buildPipParams(eligible = true)
    pipModeChangedListener?.invoke(true)      // 新增：提前一帧通知 UI 切 PiP 形态
    return runCatching { enterPictureInPictureMode(params) }.getOrDefault(false)
        .also { ok -> if (!ok) pipModeChangedListener?.invoke(false) }
}
```

同时保留 `onPictureInPictureModeChanged` 的原回调（幂等）。

**2.2 `DetailScreen.kt:325-326` 使用提前标记**

`isInPipMode` 的取值改为 `pipActive = isInPipMode || isEnteringPip`，用于：
- `fillPlayerInContainer` 判定（让播放器立刻铺满、顶栏立刻移除）
- Scaffold 背景立刻转黑（消除竖屏白边）

若 `DetailScreen` 拿不到 `isEnteringPip`，由 `VideoPlayer` 的 `pipModeChangedListener` 统一驱动一个共享状态（推荐放在 `PlayerViewModel`，避免再加一条跨层参数）。

**2.3 横屏缓存秒数**

`VideoPlayer.kt:1035-1049` 与 `:963-968` 的排除条件从 `isInPip` 改为 `isInPip || isEnteringPip`。

**2.4 验收标准**

- 竖屏点 PiP：无白边、无顶栏残影，视频首帧连续。
- 横屏点 PiP：不出现缓存秒数、不出现控制条。

### #16 应用锁首帧延迟

**3.1 主方案：锁定期临时启用 `FLAG_SECURE`**

`MainActivity.applySecureScreenFlag` 的入参改为"是否需要保护"：

```kotlin
// 原：applySecureScreenFlag(enabled = settings.blockScreenshots)
// 改：
val needProtect = settings.blockScreenshots || appLockState.isLockedOrPendingRelock()
applySecureScreenFlag(needProtect)
```

即使用户关闭了"防截屏"，**在锁定/待重锁期间仍然加 `FLAG_SECURE`**。这样系统无法把 App 内容当作解锁过渡快照，闪现消失。解锁后立即移除，不影响用户截图。

实现要点：
- 需要把 `appLockState.isLockedOrPendingRelock()` 暴露到 `MainActivity` 能读的位置（`AppLockGate` 已提供 `isLockedOrPendingRelock()`，可经 `AppContainer` 或回调上报）。
- `FLAG_SECURE` 的 add/clear 必须在 **`onResume` 之前**完成，因此不能依赖 Compose `SideEffect`。改为在 `onResume()` 里同步调用一次（读缓存值，不阻塞）。

**3.2 兜底方案（若 3.1 仍有 1 帧闪）**

在 `AppLockGate` 的锁遮罩容器上加 `OnPreDrawListener`，在首帧绘制前强制 `invalidate()` 一次并同步置位可见；或把锁遮罩从 Compose 改为 `onCreate` 就 attach 的普通 `View`（默认 `VISIBLE`），验证通过后再移除。

优先做 3.1，不要一上来就改架构。

## 受影响测试

| 测试 | 影响 |
| --- | --- |
| `app/src/test/.../AppLockPolicyTest.kt`（5 例） | 断言 `shouldRelockAfterBackground` / `evaluateOnResume` 语义。本包**不改阈值语义**，只改"何时标记后台" → 应通过 |
| `app/src/test/.../AppLockGateTest.kt`（8 例） | 覆盖冷启动/运行期开启/超时重锁/锁屏即锁。新增 PiP 分支后需补用例，现有应通过 |
| `app/src/test/.../PlayerHelpersTest.kt` | 无关 |
| **全仓无任何 PiP 测试** | #14 改动**没有回归网**，必须新增 |

## 需新增测试

**单元测试**：

1. `PipDismissDetectionTest`（纯逻辑抽离：给定 `wasInPipMode` / `isInPip` / `onStop` 序列 → 断言 `pipDismissedOnStop` 与 `shouldMarkBackground` 的真值表）：

| wasInPip | 事件 | 期望 markBackground |
| --- | --- | --- |
| true | onStop | **true** |
| true | onPictureInPictureModeChanged(false) 后 onResume | false |
| false | onStop（正常 Home） | true |
| false | onResume | false |

2. `AppLockSecureFlagTest`：`blockScreenshots=false` + 锁定中 → `needProtect == true`；解锁后 → `false`。

**仪器测试**：

3. `PipDismissStopsPlaybackTest`：播放中进入 PiP → 点 `×` 关闭 → 断言播放器 `playWhenReady == false` 且 `isPlaying == false`。
4. `PipDismissTriggersLockTest`：应用锁开启 + `relockAfterMs = 0` → 播放中进 PiP → 关闭 → 从桌面重进 → 断言锁屏出现。
5. `PipRestoreNoLockTest`：同上但点"放大"恢复 → 断言**无锁屏**且继续播放。
6. `PipEnterNoFlashTest`：竖屏进 PiP，用 `PixelCopy`/截图对比进 PiP 前后首帧，断言无纯白帧（可用像素采样判定）。

## 验收命令

```bash
./gradlew :app:testDebugUnitTest --tests "*AppLock*" --tests "*Pip*"
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.av123.video.PipDismissTriggersLockTest
```

## 风险

- **`onStop` 时序是平台相关的**。Android 12/13/14 上 `onPictureInPictureModeChanged(false)` 与 `onStop` 的先后可能不同。1.1 的方案不依赖二者顺序（只依赖"关闭必走 onStop、恢复不走 onStop"这一条稳定事实），但仍需在 12/13/14 三档实机验证。
- **`pipDismissedOnStop` 清理时机**：若在 `onResume` 里清得太早，会让 `AppLockGate` 的 `ON_RESUME` 求值读不到标记。实现时把清理放到 `AppLockGate` 求值之后的回调里最稳。
- **临时 `FLAG_SECURE`**：锁定期间用户无法截图/录屏（预期）。但部分 ROM 在 `FLAG_SECURE` 切换瞬间会黑屏一帧，需实测；若出现，改为"仅在 `pendingRelock` 时开启，锁屏真正显示后关闭"。
- **`onPictureInPictureModeChanged` 提前回调**：`enterPictureInPictureNow` 里预回调 `true` 后若 `enterPictureInPictureMode` 失败，必须回调 `false` 复位，否则 UI 会卡在 PiP 形态。
- `AppLockGate.kt` 是 871 行单文件，状态机 + 生命周期 + 窗口 + Dialog + 锁屏广播耦合。本包只改 `ON_STOP` 一个分支，**不要顺手重构**。

## 前置依赖

**必须**在 `06-player-lifecycle.md` 之后（`onDispose` 不再释放播放器，PiP 关闭的停播改由 `ON_STOP` 负责）。
