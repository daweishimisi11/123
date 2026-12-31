# 模块 04：Detail / PiP / WebView / 启动与应用级生命周期 审查报告

统计：P0: 0，P1: 0，P2: 1

## 已核实防护点（不报为缺陷）
- WebView 安全：`PlaybackResolver.kt:437` 主框架跳转校验 `allowlist.isAllowedNavigation`，非白名单拦截；`PlaybackResolver.kt:480` `onReceivedSslError` 调用 `handler?.cancel()` 拒绝证书错误（无 `proceed()`）；`WebSettings.hardenForHeadlessWebView()` 关闭 file/content 访问与自动开窗；`addWebMessageListener` 限定 `allowedOrigins` 且仅支持时启用；`dispose()`（`:589`）有 `disposed.compareAndSet` 幂等保护，移除 message listener、`stopLoading`、`onPause` 后调用 `destroy()`，WebView 未挂载父容器，无父容器泄漏；`onRenderProcessGone` 返回 true 并降级失败回调。
- PiP 与应用锁：`VideoPlayer.kt` 读取 `LocalAppLockState.current`，`ON_PAUSE`/`ON_STOP` 时按 PiP 态与锁屏态正确暂停并持久化进度，`pipDismissedOnStop` 清除续播意图防止解锁偷播；`MainActivity.enterPictureInPictureNow()` 处理系统返回 false 并回滚预置标记。
- 协程代次：详情抓流经 `epoch`（`DetailCaptureEpochTest`）与切版本测试（`DetailVersionSwitchTest`）防旧回调覆盖；`clearForTest()` 中的 `runBlocking { cancelAndJoin() }` 仅测试辅助路径调用，不在生产 `onCleared()` 中。

## P0
无

## P1
无

## P2

### [M04-01] `onCleared` 在主线程 `runBlocking` 无超时等待串行 IO 落库队列，慢盘/队列积压可致退出详情页卡死 ANR
- 级别：P2
- 位置：`app/src/main/java/com/av123/video/ui/screens/detail/DetailViewModel.kt:663`（`persistProgressNow` 内 `runBlocking`），触发点 `:720`（`onCleared` 调用 `persistProgressNow(blocking = true)`）
- 触发时序：
  1. 用户播放视频期间，周期性进度/历史落盘任务在 `persistScope`（单线程 `ioDispatcher.limitedParallelism(1)`）中因 Room 写库慢、磁盘 IO 抖动或 `watchTime` 刷盘而排队积压；
  2. 用户按返回键或切版本销毁详情 ViewModel，主线程执行 `ViewModelStore.clear()` → `onCleared()` → `persistProgressNow(blocking = true)`；
  3. 主线程进入 `runBlocking { enqueuePersist { ... }.join() }`，无超时地等待排在队列前面的全部旧任务及本次 `sink.saveEpisodeProgress`/`sink.hasHistoryEntry`/`sink.updateHistory` 完成；若此前 IO 线程还被其他阻塞写库拖住，主线程长时间阻塞引发 ANR。
- 证据代码：
  ```kotlin
  // DetailViewModel.kt:659-666, 718-721
  if (blocking) {
      runCatching {
          runBlocking {
              enqueuePersist { persistProgressSuspend(progress) }.join()
          }
      }
  }
  // ...
  override fun onCleared() {
      persistProgressNow(blocking = true)
      context?.let { MediaCache.clearMemoryStagingIfLocked(it, storageVideoKey) }
  }
  ```
- 最小侵入式修复建议：保留串行队列与“先落盘再清暂存”语义，但避免主线程无界 `runBlocking`：在 `onCleared` 前于主线程最后一次进度回调或导航拦截处用 `lifecycleScope`/`viewModelScope` 挂起版 `persistProgressNowSuspend()`（或 `withTimeoutOrNull(500ms)` 兜底 join）完成后清理暂存；或将 `MediaCache.clearMemoryStagingIfLocked` 放进同一个 `persistScope` 串行任务尾部，使 `onCleared` 只需入队即可立即返回，既不丢写也不阻塞主线程（同步调整上文注释约束）。
- 是否已有现有测试覆盖：已有 `DetailProgressPersistTest`、`DetailProgressPersistAsyncTest`、`DetailProgressWriteOrderingTest` 验证落盘顺序与异步持久化正确性，但未覆盖主线程 `onCleared` 在慢 IO/积压下的阻塞耗时上限。
