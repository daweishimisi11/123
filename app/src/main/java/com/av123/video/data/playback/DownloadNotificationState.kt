package com.av123.video.data.playback

import kotlin.math.roundToInt

/**
 * 后台下载前台通知的隐私中性摘要（纯 Kotlin，可单测）。
 * 不包含任何视频标题、编号或站点信息。
 */
data class DownloadNotificationSummary(
    val activeCount: Int,
    /** 0..100 的总进度百分比；所有活跃任务都尚未知晓总量时为 null（不确定进度条） */
    val progressPercent: Int?
)

/**
 * 合并 HLS 与 MP4 任务状态，提取当前正在下载（`DOWNLOADING`）任务的汇总进度。
 * 无活跃任务时返回 `null`，调用方据此停止前台服务并移除通知。
 */
fun summarizeActiveDownloads(
    hlsTasks: Map<String, OfflineDownloadTask>,
    mp4Tasks: Map<String, OfflineDownloadTask>
): DownloadNotificationSummary? {
    val active = (hlsTasks + mp4Tasks).values
        .filter { it.status == OfflineDownloadStatus.DOWNLOADING }
    if (active.isEmpty()) return null

    val hasAnyKnownTotal = active.any { it.hasKnownDownloadTotal() }
    if (!hasAnyKnownTotal) {
        return DownloadNotificationSummary(
            activeCount = active.size,
            progressPercent = null
        )
    }

    val allKnownBytes = active.all { it.isByteProgress && it.totalBytes > 0L }
    val fraction = if (allKnownBytes) {
        val downloadedSum = active.sumOf { it.bytesDownloaded.coerceAtLeast(0L) }
        val totalSum = active.sumOf { it.totalBytes }
        if (totalSum <= 0L) 0f else (downloadedSum.toDouble() / totalSum.toDouble()).toFloat()
    } else {
        // 混合 HLS/MP4 或部分任务仍在解析总量时，按任务等权平均，避免新开 0% 任务时进度突增
        val progressSum = active.sumOf { task ->
            if (task.hasKnownDownloadTotal()) task.progress.toDouble() else 0.0
        }
        (progressSum / active.size.toDouble()).toFloat()
    }

    return DownloadNotificationSummary(
        activeCount = active.size,
        progressPercent = (fraction.coerceIn(0f, 1f) * 100f).roundToInt().coerceIn(0, 100)
    )
}

/**
 * 判断是否需要向通知栏推送更新：
 * - 活跃任务数变化时立即刷新；
 * - 仅百分比变化时按 [minIntervalMs] 节流，避免高频 Binder 刷新。
 */
fun shouldEmitDownloadNotificationUpdate(
    previous: DownloadNotificationSummary?,
    current: DownloadNotificationSummary,
    lastEmitAtMs: Long,
    nowMs: Long,
    minIntervalMs: Long
): Boolean {
    if (previous == null) return true
    if (previous.activeCount != current.activeCount) return true
    if (previous.progressPercent == current.progressPercent) return false
    return nowMs - lastEmitAtMs >= minIntervalMs
}

private fun OfflineDownloadTask.hasKnownDownloadTotal(): Boolean =
    if (isByteProgress) totalBytes > 0L else totalSegments > 0
