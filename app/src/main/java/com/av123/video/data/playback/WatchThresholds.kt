package com.av123.video.data.playback

/** 写入观看历史与首页「继续观看」的最低真实播放时长门槛（10 秒） */
internal const val HISTORY_RECORD_THRESHOLD_MS = 10_000L

/** 从内存临时缓冲转存到闪存缓存池（`exo-media`）的最低真实播放时长门槛（60 秒） */
internal const val DISK_CACHE_THRESHOLD_MS = 60_000L

internal data class ThresholdAdvanceResult(
    val shouldCommitHistory: Boolean = false,
    val shouldCommitDiskCache: Boolean = false
)

/**
 * 播放门槛状态机：仅按播放器真实处于播放态的墙钟增量累计（暂停/缓冲/拖动不计入），
 * 分别在达到 [historyThresholdMs] 与 [diskCacheThresholdMs] 时一次性触发落库与落盘信号。
 */
internal class WatchThresholdTracker(
    initialHistoryCommitted: Boolean = false,
    initialDiskCacheCommitted: Boolean = false,
    private val historyThresholdMs: Long = HISTORY_RECORD_THRESHOLD_MS,
    private val diskCacheThresholdMs: Long = DISK_CACHE_THRESHOLD_MS
) {
    var accumulatedPlayMs: Long = 0L
        private set
    var historyCommitted: Boolean = initialHistoryCommitted
        private set
    var diskCacheCommitted: Boolean = initialDiskCacheCommitted
        private set

    fun markDiskCacheCommitted() {
        diskCacheCommitted = true
    }

    fun onElapsed(deltaMs: Long): ThresholdAdvanceResult {
        if (deltaMs <= 0L) return ThresholdAdvanceResult()
        accumulatedPlayMs += deltaMs
        val commitHistory = !historyCommitted && accumulatedPlayMs >= historyThresholdMs
        if (commitHistory) historyCommitted = true
        val commitDisk = !diskCacheCommitted && accumulatedPlayMs >= diskCacheThresholdMs
        if (commitDisk) diskCacheCommitted = true
        return ThresholdAdvanceResult(
            shouldCommitHistory = commitHistory,
            shouldCommitDiskCache = commitDisk
        )
    }
}
