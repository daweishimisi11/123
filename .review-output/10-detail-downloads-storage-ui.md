# 模块 10 审查报告：Detail / Downloads / Storage UI

## 统计
- P0：0
- P1：0
- P2：0

## 审查结论
本轮针对详情页弹窗规范、全屏/横竖屏切换状态还原、下载页 Lazy 列表 key 稳定性、存储页一键清理与手动下载隔离进行了核查，未发现符合报告门槛（崩溃/数据损坏/泄漏/严重卡顿）的确凿硬伤。

## 已核实防护点

1. **弹窗统一走 AppModalOverlays（合规）**
   - 证据：`DetailContent.kt` 的 `DetailCopyTitleDialog` 使用 `AppAlertDialog`；`DetailOfflineSheet.kt` 使用 `AppModalBottomSheet`、`AppDropdownMenu`、`AppAlertDialog`；`FavoritePickerSheet.kt` 使用 `AppModalBottomSheet`；`DetailScreen.kt` 使用 `AppDropdownMenu` 与 `AppAlertDialog`。
   - 结论：未发现绕过 `AppModalOverlays` 的裸 `AlertDialog`/`ModalBottomSheet`/`DropdownMenu` 调用。

2. **全屏进出方向与外壳状态还原（有防护）**
   - 证据：`ui/screens/detail/DetailScreen.kt`（`requestFullscreen` 闭包与 `DisposableEffect`）：
     ```kotlin
     exitRotationPending = rotationRequired && isLandscape
     requestedFullscreen = false
     if (rotationRequired) {
         hostActivity?.let { requestFullscreenOrientation(it, landscape = false) }
     }
     // ...
     DisposableEffect(Unit) {
         onDispose { onFullscreenStateChange?.invoke(false) }
     }
     ```
   - 证据：`ui/components/player/PlayerHelpers.kt` 的 `restoreNonFullscreenWindowUi` 将 `requestedOrientation` 重置为 `SCREEN_ORIENTATION_UNSPECIFIED` 并恢复系统栏与窗口底色；`DetailComponents.kt` 将 `FullscreenSystemUiSync(fullscreenChrome)` 挂在播放器外层，避免换集重建 `VideoPlayer` 时误触发 `onDispose` 还原竖屏。
   - 结论：退出全屏即使在横屏请求途中也会强制拉回竖屏；离开组合时外壳全屏标记复位；方向/系统栏恢复链路完整。

3. **协程/回调/系统监听与 WebView 释放（无泄漏）**
   - 证据：`DetailScreen.kt` 中 `DisposableEffect(playerViewModel)` 在 `onDispose` 清空 `setPersistProgressCallback({})`；`DisposableEffect(appContext, ...)` 在 `onDispose` 调用 `appContext.unregisterComponentCallbacks(callbacks)`。
   - 证据：`M3U8CaptureWebView.kt` 与 `RelatedExtractWebView.kt` 均在 `DisposableEffect(resolver)` 的 `onDispose { resolver.dispose() }` 中释放解析器。

4. **下载页 LazyColumn key 稳定（无错位/重复 key 隐患）**
   - 证据：`ui/screens/downloads/DownloadsScreen.kt`：
     ```kotlin
     items(activeTasks, key = { it.taskKey }) { task -> ... }
     items(offlineVideos, key = { it.cacheItemKey }) { item -> ... }
     ```
   - 结论：进行中的下载任务与已完成离线视频均使用业务唯一键作为 item key，未使用默认下标 key。

5. **存储页一键清理与手动下载隔离（无误删下载文件）**
   - 证据：`ui/screens/storage/StorageComponents.kt` 与 `StorageDetailScreen.kt`：
     - `ManualDownloadEntryCard` 注释与文案明确「独立存储 · 无容量上限 · 一键清理不会触碰」，手动下载与四类自动缓存并列但不参与勾选和一键清理。
     - `StorageDetailScreen.kt` 对 `CacheKind.DOWNLOADS` 调用 `container.cacheManager.manualDownloadVideos()`，且手动下载页不提供「清理已看完」（返回 `emptyList()`）。
     - 删除确认弹窗文案明确「将删除《%1$s》的 %2$d 个已下载分片（共 %3$s），不会影响观看历史、收藏与自动缓存」，需显式确认。
   - 结论：UI 层未将手动下载（`offline-mp4` / `manualDownloadVideos`）混入自动缓存一键清理或清理已看完路径。

6. **存储与下载状态模型（无原地改集合破坏观察）**
   - 证据：`DownloadsScreen.kt` 使用 `remember(offlineVideos) { offlineVideos.sumOf { it.bytes } }` 派生汇总值；`StorageComponents.kt` 对手动下载占比单独按 `manualDownloadBytes` 口径计算，避免超过 100% 的误导显示。
