# 06 · 播放器保活与进度持久化

覆盖问题 **#12 #17**。这是本次改造的**核心包**，`VideoPlayer.kt` 与 `DetailScreen.kt` 的后续包都依赖它。

> **红线**：`onDispose` 不再释放播放器后，重新挂载时必须重新注册 PiP provider，否则 PiP 按钮静默失效——这是 `08` 包的前置条件。

## 边界决策（D1 / D8）

| 项 | 结论 |
| --- | --- |
| #17 同页返回（演员页/标签页/设置页） | **保活播放器实例**（方案 A），返回后接回 surface 并**自动续播** |
| #17 跨版本切换 | **不保活第二个解码器**，走**快速恢复**（方案 C）：同步落盘 + 立即 seek |
| #12 进度门槛（D8） | **不改** 5s / 60s 门槛。门槛只拦"新建历史行"，不拦"更新已有进度" |
| #12 持久化时机 | 离开 / 切换 / 暂停 **三个时机都必须立即写**，且写入不能被 `viewModelScope` 取消 |
| #12 版本独立 | 现有 key 已正确（`siteId:videoId`、`(siteId,videoId)+episodeIndex`），**不改 key** |

## 已确认根因

### 为什么"播放器重载"

| 位置 | 事实 |
| --- | --- |
| `DetailScreen.kt:188-189` | `playbackStarted` / `playPending` 是 `remember(storageKey)`，**不在 ViewModel 里** |
| `DetailComponents.kt:744` | `if (playbackStarted && playbackUrl.isNotBlank())` 才挂 `VideoPlayer` |
| `VideoPlayer.kt:632-639` | `onDispose { reportProgress(); playerViewModel.releasePlayer(player) }` |

→ 任何离开组合（push 演员页 / 切版本）都会丢 `playbackStarted` + 释放 player，返回时只剩封面。

`PlayerViewModel` 本身是 `viewModel()` 绑定 detail 的 `NavBackStackEntry`（`VideoPlayer.kt:160`），**能跨重组存活**，但被 `onDispose` 主动释放了。

### 为什么"进度丢失"

| 位置 | 事实 |
| --- | --- |
| `VideoPlayer.kt:204-214` | `reportProgress()` 在 `duration <= 0` 或非 `STATE_READY/ENDED` 时直接 return |
| `VideoPlayer.kt:624-629` | 每 5s 轮询上报 |
| `VideoPlayer.kt:225-232` | `ON_PAUSE` 补一次 |
| `VideoPlayer.kt:632-639` | `onDispose` 补一次 |
| `DetailViewModel.kt:248-267` | 写入受两道门槛：`historyCommitted`（5s，**init 恒为 false**，`DetailViewModel.kt:196-200`）与 `diskCacheCommitted`（60s） |
| `DetailViewModel.kt:363-367` | `onCleared()` 只 `flushPending(播放时长)`，**不 flush `latestPlaybackProgress`** |
| `DetailViewModel.kt:236-238` | `_resumePositionMs` **只在 init 赋值一次**，之后从不更新 |

→ 三条丢写路径：
1. 观看不足 5s 就离开 → `historyCommitted=false` → 不写历史。
2. 观看不足 60s → `diskCacheCommitted=false` → 不写分片进度（`MediaCache.saveEpisodeProgress`）。
3. 写入走 `viewModelScope.launch`，pop 时 entry 销毁 → `onCleared()` → scope 取消 → 协程被丢。

**关于 D8 的修正**：用户实测"看视频返回会写历史，从视频页去其他页面不写历史"。按代码静态分析，两条路径都会调 `reportProgress()`，差异只可能来自 `historyCommitted` 是否已置位或协程是否被取消。本包的策略是**让所有离开路径走同一条无差异的持久化通道**，从而消除这种不对称，而不是去猜某一条路径的特殊性。

## 涉及文件

| 文件 | 改动 |
| --- | --- |
| `app/src/main/java/com/av123/video/ui/components/player/VideoPlayer.kt` | 释放策略、暂停/续播、上报补强 |
| `app/src/main/java/com/av123/video/ui/components/player/PlayerViewModel.kt` | 持有 `wasPlayingOnPause`、提供 `releaseIfIdle` |
| `app/src/main/java/com/av123/video/ui/screens/detail/DetailScreen.kt` | 状态上移到 VM、切版本前同步落盘 |
| `app/src/main/java/com/av123/video/ui/screens/detail/DetailViewModel.kt` | `playbackStarted` 状态、`persistProgressNow()`、`onCleared` 补 flush |

## 修改要点

### Part 1 · 保活（#17 方案 A）

**1.1 `VideoPlayer.kt:632-639` 拆分释放与暂停**

```kotlin
DisposableEffect(player) {
    onDispose {
        reportProgress()
        // 不再无条件 release：仅配置变更时保留（原有逻辑），其余交给 entry 销毁 / trim 兜底
        player.playWhenReady = false          // 新增：离开即暂停，避免后台出声
        playerViewModel.markDetached(player)  // 新增：记录"因导航离开而 detach"
    }
}
```

`releasePlayer` 只保留在：
- `ON_DESTROY`（`VideoPlayer.kt:241-248`）——entry 真正销毁时。
- 新增 `onTrimMemory` 兜底（见 1.4）。

**1.2 `PlayerViewModel` 增加续播标记**

```kotlin
private var wasPlayingBeforeDetach = false
fun markDetached(player: ExoPlayer) { wasPlayingBeforeDetach = player.playWhenReady || wasPlayingBeforeDetach }
fun consumeResumeOnAttach(): Boolean = wasPlayingBeforeDetach.also { wasPlayingBeforeDetach = false }
```

**1.3 `DetailScreen.kt:188-189` 状态上移**

```kotlin
// 删除
var playbackStarted by remember(storageKey) { mutableStateOf(false) }
var playPending by remember(storageKey) { mutableStateOf(false) }

// 改为从 ViewModel 读（StateFlow），并在 VideoPlayer 重新挂载时自动恢复
val playbackStarted by detailViewModel.playbackStarted.collectAsStateWithLifecycle()
```

`DetailViewModel` 新增：

```kotlin
private val _playbackStarted = MutableStateFlow(false)
val playbackStarted: StateFlow<Boolean> = _playbackStarted.asStateFlow()
fun markPlaybackStartedState(started: Boolean) { _playbackStarted.value = started }
```

（注意与既有 `markPlaybackStarted()` 方法名区分，后者是起播看门狗，不要合并。）

**1.4 低内存兜底**

`MainActivity` 目前只有 `onLowMemory() = Unit`（在深色模式 `ComponentCallbacks` 里，与此无关）。在 `PlayerViewModel` 或 `DetailViewModel` 增加：

```kotlin
fun onTrimMemory(level: Int) {
    if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
        persistProgressNow()      // 先落盘
        releasePlayerIfDetached() // 再释放
    }
}
```

挂载点：`MainActivity.onTrimMemory` 转发给当前 detail 的 VM（通过 `AppContainer` 暴露的弱引用或 `LocalAppLockState` 同级通道）。若实现成本过高，退化为"仅 `TRIM_MEMORY_COMPLETE` 时释放"，并在文档中标注。

**1.5 返回时续播**

`VideoPlayer` 重新挂载后：
- `LaunchedEffect(player, startPositionMs)` 的 `startPositionMs` 改为**优先用 `player.currentPosition`**（保活成功时 player 未释放，位置连续），仅在 player 新建时用 `_resumePositionMs`。
- 挂载后若 `playerViewModel.consumeResumeOnAttach()` 为 true → `player.playWhenReady = true`。

### Part 2 · 跨版本快速恢复（#17 方案 C）

**2.1 `DetailScreen.kt:811-822` 切版本前同步落盘**

```kotlin
onSwitchVersion = { target ->
    detailViewModel.persistProgressNow(blocking = true)   // 新增：同步写
    playbackStarted = false                                // 仍走新 entry
    navController.navigate(Routes.detail(videoId, siteId = target))
}
```

**2.2 新页面立即起播**

新 entry 的 `DetailViewModel.init` 已从 `historyRepository.getSavedProgress` 读 `_resumePositionMs`。只要 2.1 落盘成功，新页面即可 seek 到正确位置。配合 `playbackStarted` 恢复（1.3），可做到"进页面即续播"。

> 两个版本各自独立的 key 已满足（历史 `(siteId,videoId)`、缓存 `siteId:videoId`），**不需要改 key**。

### Part 3 · 进度持久化（#12）

**3.1 新增 `persistProgressNow()`（`DetailViewModel`）**

```kotlin
/**
 * 立即持久化当前进度。
 * - 门槛只拦"新建历史行"：historyCommitted 为 false 且历史行不存在时不写历史表；
 * - 已有历史行 / 已有分片进度时**无条件更新**；
 * - 分片进度（MediaCache.saveEpisodeProgress）不受 60s 门槛约束（它是元数据，不是历史行）；
 * - blocking=true 时使用应用级 scope + 同步等待，避免 viewModelScope 被取消。
 */
fun persistProgressNow(blocking: Boolean = false)
```

实现要点：
1. 取 `latestPlaybackProgress ?: PendingProgress(当前集, progressState.positionMs, durationMs)`。
2. 写 `MediaCache.saveEpisodeProgress(...)` —— **去掉 `diskCacheCommitted` 判断**（这是 #12 的关键修复：分片进度是"该版本看到哪"的元数据，与"是否值得缓存"无关）。
3. 写历史：
   - 若 `thresholdTracker.historyCommitted` 或 `historyRepository.hasEntry(videoId, siteId)` 为真 → 写。
   - 否则跳过（保留 5s 反垃圾门槛）。
4. `blocking = true` 时用 `AppContainer.appScope` + `runBlocking` 或 `withContext(NonCancellable)`，确保 pop 时不丢。

> 若 `HistoryRepository` 没有 `hasEntry`，新增一个轻量查询（`SELECT COUNT(*) WHERE siteId=? AND videoId=?`）。这是本包唯一需要碰 `HistoryRepository` 的地方，改动应保持最小。

**3.2 `onCleared()` 补 flush**

```kotlin
override fun onCleared() {
    super.onCleared()
    persistProgressNow(blocking = false)   // 新增，必须在 super 之前也可，按现有顺序调整
    flushPending(pendingDay)
    context?.let { MediaCache.clearMemoryStagingIfLocked(it, storageVideoKey) }
}
```

注意顺序：`persistProgressNow` 必须在 `flushPending` 之前或之后都可以，但**必须在 `clearMemoryStagingIfLocked` 之前**，否则分片进度写入会命中已清理的暂存。

**3.3 `_resumePositionMs` 写回**

`savePlaybackProgress` 内同步更新：

```kotlin
_resumePositionMs.value = positionMs
```

避免返回页读到 init 时的旧值。

**3.4 三个时机全覆盖**

| 时机 | 触发点 | 处理 |
| --- | --- | --- |
| 暂停 | `VideoPlayer.kt:225-232` `ON_PAUSE` | 已有 `reportProgress()`，加 `persistProgressNow()` 直调（不等回调） |
| 离开（导航） | `onDispose` | `reportProgress()` 已足够，因为 3.1 去掉了分片门槛 |
| 切换版本 | `DetailScreen.kt:811` | 显式 `persistProgressNow(blocking = true)` |

## 受影响测试

| 测试 | 影响 |
| --- | --- |
| `app/src/test/.../DetailPlaybackPolicyTest.kt` | 断言 `WatchThresholdTracker` 60s 门槛与 `cachedPlaybackTimeoutMs`。**门槛未改**，但 3.1 绕过 `diskCacheCommitted` 后，涉及 `saveEpisodeProgress` 的用例需更新 |
| `app/src/test/.../DetailVersionSwitchTest.kt` | `DetailCacheActionRow(alternateVersions=...)` 签名不变，但切版本流程新增 `persistProgressNow` → 需补桩 |
| `app/src/test/.../PlaybackCacheTest.kt` | 断言 `"site:videoId#ep"` key 格式，**key 未改** → 通过 |
| `app/src/test/.../DetailFullscreenBackTest.kt` | 保活后 BackHandler 优先级可能变化 → 需回归 |
| `app/src/androidTest/...` | 无播放器保活相关用例，需新增 |

## 需新增测试

**单元测试**：

1. `DetailProgressPersistTest`（新文件）：
   - `persistProgressNow()` 在 `historyCommitted=false` 且无历史行 → **不写历史表**，但**写 `saveEpisodeProgress`**
   - 有历史行时 → 写历史表
   - `blocking=true` 时，`onCleared()` 后仍能观察到写入（用 fake repository 计数）
2. `DetailResumePositionTest`：
   - `savePlaybackProgress(ep=1, pos=5000, dur=100000)` 后 `_resumePositionMs.value == 5000`
   - 切集后 `_resumePositionMs` 跟随 `episodePositions`
3. `PlayerViewModelDetachTest`：
   - `markDetached` 时正在播放 → `consumeResumeOnAttach()` 返回 true 且只返回一次
   - 暂停状态 detach → 返回 false
4. `DetailVersionIndependentProgressTest`：
   - 同一 `videoId` 在 `siteId=123` 与 `siteId=ltx` 分别写进度 → 两条历史互不影响，各自读回正确

**仪器测试**：

5. `PlayerKeepAliveTest`：播放到 30s → 点演员 chip 进频道页 → 返回 → 断言 ①未出现封面重载 ②位置 ≥ 30s ③自动继续播放。
6. `VersionSwitchResumeTest`：LTX 播放到 40s → 点"123 有码" → 断言新页在 1.5s 内起播且位置 ≈ 40s。
7. `ProgressPersistOnPauseTest`：播放 10s → 按 Home → 杀进程重启 → 断言历史位置 ≈ 10s。

## 验收命令

```bash
./gradlew :app:testDebugUnitTest --tests "*DetailProgress*" --tests "*DetailResume*" --tests "*PlayerViewModel*"
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.av123.video.ui.screens.detail.PlayerKeepAliveTest
```

## 风险

- **后台出声**：保活后若忘记 `playWhenReady = false`，离开页面会继续播放。1.1 的暂停是硬要求，且必须有仪器测试覆盖。
- **双解码器**：跨版本切换时旧 entry 可能仍在栈内（如果用户不是返回而是再次 push）。本包**不保活跨版本**，但若用户连续切两个版本，需确认旧 entry 已 `ON_DESTROY` 释放。建议在 `persistProgressNow(blocking=true)` 后显式 `playerViewModel.releasePlayer(player)`。
- **PiP 交互**：`VideoPlayer.kt:424-475` 的 PiP provider 在 `onDispose` 时会注销。保活后必须在重新挂载时**重新注册**，否则 PiP 按钮失效。这是本包与 `08-pip-applock.md` 的接口点，必须在 08 之前修好。
- **`_resumePositionMs` 语义变化**：从"init 快照"变成"实时值"，需检查是否有逻辑依赖它不变（`DetailScreen.kt:773` 作为 `startPositionMs` 传入，保活场景下会被 `player.currentPosition` 覆盖）。

## 前置依赖

**必须**在 `05-seek-ui.md` 之后。
**后续依赖**：`07-version-dedup.md` 与 `08-pip-applock.md` 都依赖本包完成后的 `VideoPlayer` 释放语义。
