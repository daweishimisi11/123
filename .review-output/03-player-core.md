# 模块 03：播放器核心与 UI 组件审查报告（player-core）

- 审查范围：`ui/components/player/` 及相关播放器状态/控制逻辑
- 审查方式：子代理静态代码审查 + 主代理逐条源码与 Media3 字节码复核
- 最终统计：**P0 = 0，P1 = 0，P2 = 3**

> 主代理复核修订说明：子代理原始提交 4 条 P2；经主代理回读源码与反编译 `media3-exoplayer-1.11.1.aar` 核验，**剔除原 `M03-02`（误报）**，**修正 `M03-04` 的根因位置与触发链路**（结论级别 P2 保留）。修订详情见文末「主代理复核修订记录」。

## P0（崩溃 / 数据损坏 / 安全绕过）

无。

## P1（功能缺陷 / 泄漏 / 严重卡顿）

无（已核实 `PlayerViewModel` 实例身份守卫 `releasePlayer(instance)`、切换源先 `releasePlayerInternal` 再建实例、`ActivePlayerCoordinator` 抢占、`texture_view` 与 `LocalAppLockState` 联动、`RetryLoadErrorHandlingPolicy` 重试次数上限均有效）。

## P2（边界隐患）

### [M03-01] `BufferLoadingEvaluator` 初始滞回状态置 false 导致首帧处于 `[min,max)` 时不继续预缓冲
- 级别：P2
- 位置：`app/src/main/java/com/av123/video/ui/components/player/NetworkAwareLoadControl.kt:99-106`（相关：`75-77` `reset()` 将初态置为 `false`）
- 触发时序：
  1. 播放器 `onPrepared` 触发 `evaluator.reset(playerId)`，`loadingStates[playerId] = false`（第 76 行）。
  2. 因分片缓存命中或 seek 到已缓存位置，首次 `shouldContinueLoading` 时 `bufferedDurationUs` 已满足 `effectiveMinUs <= bufferedDurationUs < maxUs`。
  3. 进入 `else -> previous && delegateAllowsContinue`，`previous=false` 返回 false 并写回 false；此后只要缓冲不低于 min 就不主动充到 max，弱网下易把缓冲耗尽至低水位才重新加载。
- 证据代码（≤8 行）：
```kotlin
val previous = loadingStates[playerKey] ?: false
val next = when {
    bufferedDurationUs < effectiveMinUs -> delegateAllowsContinue
    bufferedDurationUs >= maxUs -> false
    else -> previous && delegateAllowsContinue
}
loadingStates[playerKey] = next
return next
```
- 最小修复建议：`reset(playerKey)` 改为 `loadingStates.remove(playerKey)`（三态区分“尚未评估”），首次无历史状态时返回 `delegateAllowsContinue` 而非 `previous=false`。
- 现有测试覆盖：`app/src/test/java/com/av123/video/ui/components/player/NetworkAwareLoadControlTest.kt` 第 106 行用例从 `5s < min` 起步验证滞回，未覆盖“reset 后首次即落入 `[min,max)` 区间”的初态用例。

### [M03-03] `RetryLoadErrorHandlingPolicy` 对 `ParserException` 等确定性 `IOException` 做无效退避重试
- 级别：P2
- 位置：`app/src/main/java/com/av123/video/ui/components/player/RetryLoadErrorHandlingPolicy.kt:40-45`（相关：`25-29` 退避计算）
- 触发时序：
  1. 播放地址返回 200 但内容为损坏/非预期的 m3u8 或容器格式（抛出继承自 `IOException` 的 Media3 `ParserException`）。
  2. ExoPlayer 调用 `getRetryDelayMsFor`，`isRetryable` 落入 `else -> true`，返回 1s、2s、4s 退避并重试 `maxRetries=3` 次。
  3. 每次确定性解析失败都额外发起请求并累计约 7s 退避，延迟向用户暴露错误与触发上层抓流兜底的时间。
- 证据代码（≤8 行）：
```kotlin
private fun isRetryable(exception: IOException): Boolean = when (exception) {
    is HttpDataSource.InvalidResponseCodeException ->
        exception.responseCode == 429 || exception.responseCode in 500..599

    else -> true
}
```
- 最小修复建议：显式排除 `androidx.media3.common.ParserException`（及非瞬时的本地文件/协议异常），仅对白名单网络 IO 异常与 `HttpDataSourceException` 的瞬时 cause 重试。
- 现有测试覆盖：已核实 `app/src/test/` 下无 `RetryLoadErrorHandlingPolicyTest.kt`；`NetworkAwareLoadControlTest.kt` 与 `PlayerHelpersTest.kt` 不覆盖该策略的非网络型 `IOException` 分支。

### [M03-04] 运行期修改回退缓冲 `backBufferSize` 在存活播放器上不生效（主代理修正根因）
- 级别：P2
- 位置：`app/src/main/java/com/av123/video/ui/components/player/VideoPlayer.kt:182`（`remember` key 列表）与 `:199-201`（`LaunchedEffect` 只监听 wifi/cellular）；`PlayerViewModel.kt:311-314,334-337,440`（无 `backBuffer` 更新通道）
- 触发时序：
  1. 用户在设置中修改「回退缓冲（back buffer）」档位，返回正在播放的详情页（`uiConfig.backBufferSize` 已变为新值，但 `url`、`videoId`、`headers` 均未变）。
  2. `VideoPlayer.kt:182` 的 `remember(videoId, url, headers)` 未包含 `uiConfig.backBufferSize`，因此**不会重新执行** `playerViewModel.initialize(...)`；第 199–201 行的 `LaunchedEffect` 也只监听 `wifiBufferSize`/`cellularBufferSize`。
  3. 即便通过其他路径以相同 `key` 调用 `PlayerViewModel.initialize`，`PlayerViewModel.kt:334-337` 的同 key 分支也提前 `return existing`，而 `NetworkAwareLoadControl` 的 `backBuffer` 只在构造时（第 440 行）固化到 `DefaultLoadControl` 中，无任何 setter 更新。结果：回退缓冲档位一直停留在旧值，直到换源/重建播放器才生效。
- 证据代码（≤8 行）：
```kotlin
val player = remember(videoId, url, headers) { // 未含 uiConfig.backBufferSize
    playerViewModel.initialize(
        context = context.applicationContext,
        url = url,
        headers = headers,
        wifiBufferSize = uiConfig.wifiBufferSize,
        cellularBufferSize = uiConfig.cellularBufferSize,
        backBufferSize = uiConfig.backBufferSize, // 仅在 remember 重算时传入
```
- 最小修复建议：为 `PlayerViewModel` 增加 `updateBackBufferConfig(backBufferSize)` 并在 `VideoPlayer` 用 `LaunchedEffect(uiConfig.backBufferSize)` 调用（由 `NetworkAwareLoadControl` 暴露动态 `backBufferSizeProvider` 并转发 `getBackBufferDurationUs`/`retainBackBufferFromKeyframe`，避免为改设置重建 ExoPlayer）；或至少将 `uiConfig.backBufferSize` 纳入重建/更新 key。
- 现有测试覆盖：`NetworkAwareLoadControlTest.kt` 第 225 行附近静态 back buffer 配置测试（构造时校验）存在，`PlayerViewModelDetachTest.kt` 存在，但未覆盖运行期修改 `backBufferSize` 的动态生效。

## 主代理补充核验说明

- 主代理另通读核查了 `PlayerGestures.kt`（全 349 行）：双击快退/快进分别 `coerceAtLeast(0L)` / `coerceAtMost(durationMs)`，横滑 seek 由 `computeHorizontalSeekTargetMs` 在 `durationMs <= 0` 时提前返回；竖滑音量/亮度有全屏安全死区、最大音量 `coerceAtLeast(1)` 防除零，长按倍速在 `try/finally` 中复位（`tryAwaitRelease` 取消亦会复位），且 `pointerInput` key 含 `player, isInPip, isLocked`，换实例/进小窗/锁定即重启并复位手势，未发现进度越界或手势状态泄漏硬伤。
- 已核实防误报基线：`texture_view`（项目强制，为保证锁屏覆盖）、默认关闭防截屏与应用锁、锁定暂停/禁入 PiP 均为规定设计，未当作缺陷上报。

## 主代理复核修订记录

1. **剔除原 `M03-02`（误报）**：原报告称 `NetworkAwareLoadControl.shouldStartPlayback` 第 210 行 `if (!delegate.shouldStartPlayback(parameters)) return false` 会因 delegate 不考虑 `targetLiveOffsetUs / 2` 而拦截低延迟直播起播。主代理用 JDK `javap -c -p` 检查本地缓存的 `media3-exoplayer-1.11.1.aar`（`androidx.media3.exoplayer.DefaultLoadControl`）确认，`DefaultLoadControl.shouldStartPlayback` 字节码偏移 40–64 明确执行：
   `getfield targetLiveOffsetUs:J -> ldc2_w 2l -> ldiv -> Math.min(targetLiveOffsetUs/2, bufferForPlaybackUs)`。
   即 delegate 内部已做 `min(折半偏移, 起播阈值)` 处理，不会挡住折半阈值起播，原报告前提不成立，予以剔除（详见 `FINAL_REVIEW_REPORT.md`【已剔除误报摘要】）。
2. **修正原 `M03-04` 根因**：原报告定位到 `PlayerViewModel.kt:334` 提前返回分支；主代理核查 `VideoPlayer.kt:182` 后发现实际入口在 `remember(videoId, url, headers)` 就未把 `backBufferSize` 纳入 key，触发链路已修正如上，结论 P2 保留。
