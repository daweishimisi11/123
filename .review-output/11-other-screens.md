# 模块 11：其余业务界面与诊断存储审查报告

## 统计
- P0: 0
- P1: 1
- P2: 0

## 发现明细

### [M11-01] 分页加载被刷新/取消打断后 `loadingMore` 永久卡为 true，后续加载更多被永久拦截

- **ID**：M11-01
- **级别**：P1（功能缺陷：分页状态卡死，用户无法继续加载下一页）
- **精确文件路径:行号**：
  - `app/src/main/java/com/av123/video/ui/screens/followed/FollowedViewModel.kt:444`（守卫条件）
  - `app/src/main/java/com/av123/video/ui/screens/followed/FollowedViewModel.kt:446-450`（取消旧分页 Job 并置 `loadingMore = true`）
  - `app/src/main/java/com/av123/video/ui/screens/followed/FollowedViewModel.kt:476-480,502-508`（仅在非取消结果分支复位 `loadingMore = false`，无 `finally`）
  - `app/src/main/java/com/av123/video/ui/screens/followed/FollowedViewModel.kt:784-785`（`loadActress` 取消 `loadMoreJobs`）
  - `app/src/main/java/com/av123/video/ui/screens/followed/FollowedViewModel.kt:596-599`（`unfollow` 取消 `loadMoreJobs`）
- **触发时序（≥2 步）**：
  1. 用户在「关注」页对某创作者触发加载更多，`loadMore()` 将 `loadingMore` 置为 `true` 并启动网络请求。
  2. 请求尚未返回时用户下拉刷新或触发自动同步，`loadActress()` 在 785 行执行 `loadMoreJobs.remove(feedKey)?.cancel()`；协程在挂起点抛出 `CancellationException` 直接退出，不走 478/506 行的复位逻辑。
  3. 用户再次上拉触底时，`loadMore()` 在 444 行因 `current.loadingMore == true` 直接 `return`，直到页面销毁重建前都无法再加载下一页。
- **证据代码（≤8 行）**：
  ```kotlin
  // 444: if (current.loading || current.loadingMore || !current.hasMore) return
  // 446-450:
  loadMoreJobs.remove(feedKey)?.cancel()
  updateFeedState(actress.path, targetSiteId) { existing ->
      (existing ?: current).copy(loadingMore = true, loadMoreError = false)
  }
  loadMoreJobs[feedKey] = vmScope.launch { /* 无 finally 复位 loadingMore */ }
  // 784-785 (loadActress):
  activeFetchJobs.remove(feedKey)?.cancel()
  loadMoreJobs.remove(feedKey)?.cancel()
  ```
- **最小侵入式修复建议**：在 `loadMore` 协程取消/异常退出路径复位 `loadingMore = false`（仅当当前 Job 仍为 `loadMoreJobs[feedKey]`，避免旧 Job 覆盖新 Job 状态）；同时在 `loadActress` 取消 `loadMoreJobs` 处同步将该 feed 的 `loadingMore` 置回 `false`。
- **是否已有现有测试覆盖**：未覆盖该场景。已检索到 `app/src/test/java/com/av123/video/ui/screens/followed/FollowedViewModelTest.kt`、`FollowedViewModelActiveSiteTest.kt`，但无「`loadMore` 进行中被 `refresh`/`loadActress` 取消后复位 `loadingMore`」用例。

## 已核实防护点（未上报为缺陷）

- `FollowedFeedAggregator` 与 `loadMore` 内网络异常均使用 `runCatchingCancellable`，正确透传协程取消，未吞 `CancellationException`。
- `FollowedViewModel.refresh()` 会先取消旧 `pullRefreshJob`，并由新一轮刷新协程在 `jobs.forEach { it.join() }` 完成后复位 `_isPullRefreshing = false`（`FollowedViewModel.kt:408-431`）；`loadActress` 内部按 `feedKey` 取消旧 `activeFetchJobs`（`:784`）。
- `ChannelViewModel` 下拉刷新具备 `isLoading` 并发守卫，头像保存等协程使用 `runCatchingCancellable`；以 `siteId`/`path` 构造并作为状态键缓存于 `channelPagesBySite`，不存在同实例跨 path 竞态回写。
- `BackupDialogs.kt` 为纯选择/摘要展示弹窗（`AppAlertDialog` + `remember { mutableStateOf }` 选择项），不直接执行异步备份/恢复 IO，不存在 `runCatching` 吞取消导致弹窗卡死。
- `data/diagnostics/` 中 `DiagnosticLogStore` 内存列表更新与清理均在 `synchronized(lock)` 内且未见磁盘文件写入；`DiagnosticsMetrics` 使用 `ConcurrentHashMap` 与 `AtomicInteger`；对应已有 `DiagnosticLogStoreTest.kt` 与 `AppSettingsBackupTest.kt`。
