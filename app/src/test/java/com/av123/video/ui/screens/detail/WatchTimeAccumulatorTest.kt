package com.av123.video.ui.screens.detail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [WatchTimeAccumulator] 的纯逻辑回归网。
 *
 * 这些规则原先内联在 `DetailViewModel.onPlayingElapsed` 里，因为 ViewModel 带 Android 依赖，
 * 跨午夜结算这条边界一直没有测试覆盖——而那正是最容易记错账的地方。
 */
class WatchTimeAccumulatorTest {

    private val flushes = mutableListOf<Pair<String, Long>>()
    private var today = "2026-12-13"

    private fun accumulator(flushIntervalMs: Long = 30_000L) = WatchTimeAccumulator(
        currentDay = { today },
        flush = { day, ms -> flushes += day to ms },
        flushIntervalMs = flushIntervalMs
    )

    @Test
    fun `低于阈值只在内存累计不落库`() {
        val acc = accumulator()
        acc.add(5_000L)
        acc.add(5_000L)

        assertTrue("未到 30s 阈值不应落库", flushes.isEmpty())
        assertEquals(10_000L, acc.pendingMs())
    }

    @Test
    fun `达到阈值按当前日期整批落库并清零`() {
        val acc = accumulator()
        acc.add(20_000L)
        acc.add(10_000L)

        assertEquals(listOf("2026-12-13" to 30_000L), flushes)
        assertEquals(0L, acc.pendingMs())
    }

    @Test
    fun `非正增量被忽略`() {
        val acc = accumulator()
        acc.add(0L)
        acc.add(-1_000L)

        assertTrue(flushes.isEmpty())
        assertEquals(0L, acc.pendingMs())
    }

    @Test
    fun `跨午夜先把旧批次记到旧日期再切换`() {
        val acc = accumulator()
        acc.add(12_000L)

        today = "2026-12-14"
        acc.add(1_000L)

        // 旧日期的 12s 必须先结算，否则这 12s 会被并进新的一天
        assertEquals(listOf("2026-12-13" to 12_000L), flushes)
        assertEquals(1_000L, acc.pendingMs())
    }

    @Test
    fun `跨午夜时旧批次为空不产生零值落库`() {
        val acc = accumulator()
        today = "2026-12-14"
        acc.add(1_000L)

        assertTrue("没有待写增量时不应写入 0ms 记录", flushes.isEmpty())
        assertEquals(1_000L, acc.pendingMs())
    }

    @Test
    fun `flushNow 结算剩余增量且重复调用不重复落库`() {
        val acc = accumulator()
        acc.add(3_000L)

        acc.flushNow()
        acc.flushNow()

        assertEquals(listOf("2026-12-13" to 3_000L), flushes)
        assertEquals(0L, acc.pendingMs())
    }

    @Test
    fun `跨午夜后的大增量按新日期整批落库`() {
        val acc = accumulator()
        today = "2026-12-14"
        acc.add(31_000L)

        assertEquals(listOf("2026-12-14" to 31_000L), flushes)
    }
}
