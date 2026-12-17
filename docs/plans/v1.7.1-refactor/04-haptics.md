# 04 · 全局触感开关 + 双击不呼出控制条

覆盖问题 **#7 #8**。两件事共用 `PlayerGestures.kt`，合并为一个包。

> **红线**：`enabled` 只能以 `() -> Boolean` 形式进构造函数，绝不能进 `remember` 的 key，否则 75 个缓存实例永远持旧值。

## 边界决策（D6 已拍板，后续按实测回调）

> **2026-12-13 更新**：切站震动在 `99d1280` 之后已**恢复**（越过 35% 判定点时给一次 tick），
> 用户确认"切站要有触感"。下表第 1 行为历史结论，当前实现以代码为准。

| 项 | 原需求 | 最终结论 |
| --- | --- | --- |
| 左右滑切站震动 | 保留 | ~~彻底不震动~~ → **恢复：越过判定点时 tick 一次**（当前实现） |
| 全局开关 | 统一控制全部震动 | 控制**其余全部**震动（含播放器触感反馈） |
| 开关默认值 | — | **开启**（保持现有手感） |
| 双击播放/暂停 | 不呼出完整控制 UI | 同 |

> 当前语义：切站震动**存在**（越过判定点时 tick 一次），且与其它业务震动一样受全局开关控制；
> 关闭开关后唯一仍会震动的只剩「触感反馈」开关自身（`tickForced()`，用于"开/关"这一下的确认）。
> 若后续决定彻底去掉切站震动，改 `SiteHorizontalPager` 的 `onCrossHalfPage` 即可。

## 已确认现状

- `AppHaptics.kt`：`@Stable class AppHaptics(feedback)`，`tick()` → `TextHandleMove`，`confirm()` → `LongPress`。
- **75 个 `rememberAppHaptics()` 调用点，195 次调用（tick 147 / confirm 48）**，分布 38 个文件。
- **2 处裸调用绕过 AppHaptics**：
  - `PlayerGestures.kt:153` `performHapticFeedback(HapticFeedbackType.LongPress)`（长按 2× 快放）
  - `VideoPlayer.kt:933` `performHapticFeedback(HapticFeedbackType.TextHandleMove)`（播完"重播"）
- 切站震动**生产生效点只有 1 个**：`SiteSwipeGesture.kt:222`（`SiteHorizontalPager` 落定到新站点时 `tick()`）。
  `SiteSwipeGesture.kt:342` 的 `siteHorizontalSwipe` 同款但**生产未挂载**，仅 `SiteSwitcherPillTest` 使用，需同步删除以免测试与实现分叉。
- `remember(feedback) { AppHaptics(feedback) }` 的 key 只有 `feedback`。**若把 `enabled: Boolean` 塞进构造函数而 key 不变，开关切换后 75 个缓存实例永远持旧值** —— 必须用函数式读取。
- 设置链路模板（`floatingNavBar`）：`AppSettings` 字段 → `KEY_*` → `settings` map 读取 → `set*()` 写入 → `container.appSettingsState`（`StateFlow`，`VideoHubApp.kt:305`）→ `collectAsStateWithLifecycle()` → `SettingsItem + HapticSwitch`。
- `AndroidManifest.xml` **无 `VIBRATE` 权限**，全部走 `performHapticFeedback`，无需新增权限。

## 涉及文件

| 文件 | 改动 |
| --- | --- |
| `app/src/main/java/com/av123/video/ui/util/AppHaptics.kt` | 核心：注入 enabled 判定 + `tickForced()` |
| `app/src/main/java/com/av123/video/data/prefs/SettingsStore.kt` | 新增开关字段/键/读写 |
| `app/src/main/java/com/av123/video/ui/screens/profile/ProfileScreen.kt` | 新增设置项 |
| `app/src/main/res/values/strings.xml` | 标题/副标题 |
| `app/src/main/java/com/av123/video/ui/components/SiteSwipeGesture.kt` | **删除**切站震动 |
| `app/src/main/java/com/av123/video/ui/components/player/PlayerGestures.kt` | #7 删副作用 + #8 裸调用迁移 |
| `app/src/main/java/com/av123/video/ui/components/player/VideoPlayer.kt` | 裸调用迁移（1 行） |

## 修改要点

### #7 双击不呼出控制条（一行）

`PlayerGestures.kt:143-146` 中央热区分支：

```kotlin
// 现状
else -> {
    togglePlayOrReplayCallback()
    showControllerCallback()   // ← 删除这一行
}
```

删掉后 `showControllerCallback` 在该文件可能变成未使用参数，需检查 `PlayerGestureLayer` 签名并从调用处（`VideoPlayer.kt:841` 附近）一并清理，避免告警。

副作用确认：`onTap`（单击）与 `onDoubleTap` 同时存在时，`onTap` 会被延迟到 `doubleTapTimeout` 后才派发，双击命中时 `onTap` 不触发，因此删除该行**不会**导致单击失效。

### #8 全局开关

**1）`AppHaptics.kt` 改造**

```kotlin
@Stable
class AppHaptics internal constructor(
    private val feedback: HapticFeedback,
    private val enabled: () -> Boolean = { true }
) {
    fun tick() { if (enabled()) feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    fun confirm() { if (enabled()) feedback.performHapticFeedback(HapticFeedbackType.LongPress) }

    /** 仅设置页开关自身使用：即使当前为关闭态也要给出一次反馈，避免"开了没感觉"。 */
    fun tickForced() { feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
}

@Composable
fun rememberAppHaptics(): AppHaptics {
    val feedback = LocalHapticFeedback.current
    val container = LocalAppContainer.current
    // key 不包含开关值：避免开关切换时重建 75 个实例；enabled 在调用瞬间读取最新值
    return remember(feedback, container) {
        AppHaptics(feedback) { container.appSettingsState.value.hapticsEnabled }
    }
}
```

要点：
- **不要把 `enabled` 作为 `remember` 的 key**。
- 不要在 `remember` 的 lambda 里捕获 `CompositionLocal.current`（会拿到过期 provider）；`container` 作为 key 已经足够。
- `container.appSettingsState` 是 `StateFlow`（`VideoHubApp.kt:305`），`.value` 同步可读，不引入 75 份订阅。

**2）`SettingsStore.kt`**

照 `floatingNavBar` 模板加四处：

```kotlin
// AppSettings
val hapticsEnabled: Boolean = true,
// Key
val KEY_HAPTICS_ENABLED = booleanPreferencesKey("haptics_enabled")
// 读取（settings map 内）
hapticsEnabled = prefs[KEY_HAPTICS_ENABLED] ?: true,
// 写入
suspend fun setHapticsEnabled(enabled: Boolean) {
    store.edit { it[KEY_HAPTICS_ENABLED] = enabled }
}
```

**3）`ProfileScreen.kt`**

插在「外观」分组「悬浮导航栏」之后（`ProfileScreen.kt:589` 的 `SettingsDivider()` 处）：

```kotlin
SettingsItem(
    title = stringResource(R.string.profile_haptics_title),
    description = stringResource(R.string.profile_haptics_desc),
    trailing = {
        HapticSwitch(
            checked = settings.hapticsEnabled,
            onCheckedChange = { scope.launch { container.settingsStore.setHapticsEnabled(it) } }
        )
    }
)
SettingsDivider()
```

**4）`strings.xml`**

```xml
<string name="profile_haptics_title">触感反馈</string>
<string name="profile_haptics_desc">关闭后全 App 不再震动</string>
```

**5）删除切站震动**

- `SiteSwipeGesture.kt:222`：删除 `haptics.tick()`。
- `SiteSwipeGesture.kt:342`：删除 `haptics.tick()`。
- 删除后检查 `:181` 与 `:297` 的 `val haptics = rememberAppHaptics()` 是否还有其他引用；无则一并删除，并移除 `import ...rememberAppHaptics`。
- 不要改成 `tickForced()`，需求是"不震动"。

**6）裸调用迁移**

- `PlayerGestures.kt:153`：`hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)` → `haptics.confirm()`。
  需在该 Composable 内取 `val haptics = rememberAppHaptics()`；迁移后 `HapticFeedbackType` 的 import 若无其他引用则移除。
- `VideoPlayer.kt:933`：`performHapticFeedback(HapticFeedbackType.TextHandleMove)` → `haptics.tick()`。同样补 `rememberAppHaptics()`。

**7）设置页开关自身反馈**

`ProfileScreen.kt:1231` 的 `HapticSwitch` 内部先 `tick()` 再写设置。关闭时用户会感到"最后一震"、开启时完全无反馈。建议该处改用 `tickForced()`（仅此一处），语义是"操作确认"，不属于业务震动。

## 受影响测试

现有测试**未断言任何震动**（`app/src/test` 与 `app/src/androidTest` 搜索 `haptic/Haptic` 命中 0），改动不破坏现有断言。

`SiteSwitcherPillTest.kt:86-158` 只验证切站方向与边界（72dp 阈值），不验证触感 → 删除 tick 不影响。

## 需新增测试

**单元测试**：

1. `SettingsStoreHapticsTest`（仿 `SettingsStoreSpeedOptionsTest.kt`）：
   - 缺省键 → `hapticsEnabled == true`
   - `setHapticsEnabled(false)` 往返读回 `false`
2. `AppHapticsTest`（需把 `HapticFeedback` 抽成可注入接口或使用 fake）：
   - `enabled = { false }` → `tick()` / `confirm()` 零调用
   - `enabled = { false }` → `tickForced()` 仍调用 1 次
   - `enabled = { true }` → `tick()` 调用 1 次且类型为 `TextHandleMove`

**仪器测试**：

3. `SiteSwipeHapticRemovedTest`：滑动切站后断言无 `performHapticFeedback` 调用（通过包装 `LocalHapticFeedback` 注入记录型 fake）。
4. `DoubleTapNoControllerTest`：控制条隐藏状态下双击画面中央 → 断言播放态翻转且控制条仍隐藏。

## 验收命令

```bash
./gradlew :app:testDebugUnitTest --tests "*Haptics*" --tests "*SettingsStore*"
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.av123.video.ui.components.player.DoubleTapNoControllerTest
# 确认无残留裸调用
git grep -n "performHapticFeedback\|HapticFeedbackType\." app/src/main/java
```

最后一条命令应只剩 `AppHaptics.kt` 内 2 处实现。

## 风险

- **75 个调用点零改动**是本方案的最大优点；代价是 `AppHaptics` 依赖 `LocalAppContainer`。若某处 `rememberAppHaptics()` 在无 `AppContainer` 提供的预览/测试环境中调用，会命中 `staticCompositionLocalOf` 的默认 `error(...)`。实施时需检查 `@Preview` 与 androidTest 的包裹层，必要时提供默认容器或让 `enabled` 默认 `{ true }` 兜底。
- `HapticFeedbackType.TextHandleMove` 在部分 ROM 上映射为 `CLOCK_TICK` 或无效，弱机型"本来就不震"，测试需区分。
- 系统「触摸反馈」总开关优先级高于本 App 开关（`performHapticFeedback` 未传 `FLAG_IGNORE_GLOBAL_SETTING`），属预期，不处理。

## 前置依赖

无。Wave 1 可并行。
**后续影响**：`05-seek-ui.md` 与 `11-home-swipe.md` 都依赖本包改完 `VideoPlayer.kt` / `SiteSwipeGesture.kt`。
