package com.av123.video.ui.screens.detail

/**
 * 观看时长累加器（墙钟口径）。
 *
 * 播放器只在 `isPlaying` 期间按墙钟增量回调，这里负责：
 * 1. 把增量攒在内存里，累计到 [flushIntervalMs] 才落一次库，避免每个轮询 tick 都写；
 * 2. 跨本地午夜时，**先把旧批次按旧日期落库再切换日期** —— 否则一整段时长会被记到新的一天，
 *    当天的统计会凭空多出一截、前一天少一截。
 *
 * 从 `DetailViewModel` 里抽出来是因为它没有任何 Android 依赖：
 * 之前的实现埋在 ViewModel 里，跨午夜这条边界完全没法测。
 */
internal class WatchTimeAccumulator(
    private val currentDay: () -> String,
    private val flush: (day: String, deltaMs: Long) -> Unit,
    private val flushIntervalMs: Long = DEFAULT_FLUSH_INTERVAL_MS
) {
    private var pendingDay: String = currentDay()
    private var pendingPlayMs: Long = 0L

    /** 累加一段播放时长；非正增量（暂停/缓冲/seek 造成的 0）直接忽略 */
    @Synchronized
    fun add(deltaMs: Long) {
        if (deltaMs <= 0L) return
        val today = currentDay()
        if (today != pendingDay) {
            // 必须先按旧日期结算，再切到新日期
            flushPending()
            pendingDay = today
        }
        pendingPlayMs += deltaMs
        if (pendingPlayMs >= flushIntervalMs) flushPending()
    }

    /** 退出 / 低内存 / 跨午夜兜底：把剩余增量立即落库 */
    @Synchronized
    fun flushNow() {
        flushPending()
    }

    /** 仅用于测试断言，生产不依赖 */
    @Synchronized
    internal fun pendingMs(): Long = pendingPlayMs

    private fun flushPending() {
        val ms = pendingPlayMs
        if (ms <= 0L) return
        pendingPlayMs = 0L
        flush(pendingDay, ms)
    }

    companion object {
        /** 累计达到该阈值（ms）落一次库 */
        const val DEFAULT_FLUSH_INTERVAL_MS = 30_000L
    }
}
