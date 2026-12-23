package com.av123.video.data.playback

/** 写入观看历史与首页「继续观看」的最低真实播放时长门槛（5 秒） */
internal const val HISTORY_RECORD_THRESHOLD_MS = 5_000L

/** 首页「继续观看」展示的最高进度阈值（达到 95% 视为已播完，不再挂在继续观看） */
internal const val CONTINUE_WATCHING_MAX_PROGRESS = 0.95f

/** 从内存临时缓冲转存到闪存缓存池（`exo-media`）的最低真实播放时长门槛（30 秒，仅首次无缓存影片生效） */
internal const val DISK_CACHE_THRESHOLD_MS = 30_000L

/**
 * 统一的「继续观看」准入判断：
 * 凡已写入观看历史（即满足 5 秒真实观看门槛）、拥有有效播放进度与总时长且尚未播完（`< 95%`）均应展示，
 * 不再限制 `progress >= 1%`，避免长片看满 5 秒后仍被继续观看过滤掉。
 */
internal fun isContinueWatchingEligible(
    positionMs: Long,
    durationMs: Long,
    progress: Float = if (durationMs <= 0L) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
): Boolean = positionMs > 0L && durationMs > 0L && progress < CONTINUE_WATCHING_MAX_PROGRESS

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

    fun onElapsed(deltaMs: Long, allowDiskCommit: Boolean = true): ThresholdAdvanceResult {
        if (deltaMs <= 0L) return ThresholdAdvanceResult()
        accumulatedPlayMs += deltaMs
        val commitHistory = !historyCommitted && accumulatedPlayMs >= historyThresholdMs
        if (commitHistory) historyCommitted = true
        val commitDisk = allowDiskCommit && !diskCacheCommitted && accumulatedPlayMs >= diskCacheThresholdMs
        if (commitDisk) diskCacheCommitted = true
        return ThresholdAdvanceResult(
            shouldCommitHistory = commitHistory,
            shouldCommitDiskCache = commitDisk
        )
    }
}
