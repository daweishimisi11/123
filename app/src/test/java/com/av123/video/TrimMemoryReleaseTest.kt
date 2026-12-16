package com.av123.video

import android.content.ComponentCallbacks2
import com.av123.video.ui.components.player.ActivePlayerCoordinator
import com.av123.video.ui.components.player.PlayerViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R14：二跳离屏（DetailScreen 已 dispose、PlayerViewModel 仍保活持有硬件解码器）时，
 * VideoHubApp.onTrimMemory 需在后台内存压力（TRIM_MEMORY_BACKGROUND 及以上，兼容 API 34+）
 * 下释放空闲播放器；阈值判断须可单测，并与 ActivePlayerCoordinator.releaseIfIdle 联动生效。
 */
@Suppress("DEPRECATION")
class TrimMemoryReleaseTest {

    @Test
    fun `trim memory below background does not release idle player`() {
        val levels = listOf(
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE,
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
            ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
        )
        levels.forEach { level ->
            assertFalse(
                "level=$level 不应触发释放",
                shouldReleaseIdlePlayerOnTrimMemory(level)
            )
        }
    }

    @Test
    fun `trim memory background and above triggers release`() {
        assertTrue(shouldReleaseIdlePlayerOnTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
        assertTrue(shouldReleaseIdlePlayerOnTrimMemory(ComponentCallbacks2.TRIM_MEMORY_MODERATE))
        assertTrue(shouldReleaseIdlePlayerOnTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
        assertTrue(shouldReleaseIdlePlayerOnTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE + 1))
    }

    @Test
    fun `background trim memory releases idle kept-alive player through coordinator`() {
        val coordinator = ActivePlayerCoordinator()
        val owner = Any()
        val idle = true
        var released = 0
        coordinator.acquire(owner, isIdle = { idle }) {
            released++
            coordinator.release(owner)
        }

        // UI_HIDDEN（仅切换前台应用）不提前释放
        if (shouldReleaseIdlePlayerOnTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)) {
            coordinator.releaseIfIdle()
        }
        assertEquals(0, released)
        assertTrue(coordinator.isActiveOwner(owner))

        // 达到 TRIM_MEMORY_BACKGROUND：释放空闲保活实例并清空槽位
        if (shouldReleaseIdlePlayerOnTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)) {
            coordinator.releaseIfIdle()
        }
        assertEquals(1, released)
        assertFalse(coordinator.isActiveOwner(owner))
    }

    @Test
    fun `background trim memory does not release playing player`() {
        val coordinator = ActivePlayerCoordinator()
        val owner = Any()
        var released = 0
        coordinator.acquire(owner, isIdle = { false }) {
            released++
        }

        if (shouldReleaseIdlePlayerOnTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)) {
            coordinator.releaseIfIdle()
        }
        assertEquals(0, released)
        assertTrue(coordinator.isActiveOwner(owner))
    }

    @Test
    fun `playerViewModel onTrimMemory persists and releases idle coordinator at background level`() {
        val coordinator = ActivePlayerCoordinator()
        val owner = Any()
        var idle = true
        var released = 0
        coordinator.acquire(owner, isIdle = { idle }) {
            released++
            coordinator.release(owner)
        }

        val viewModel = PlayerViewModel()
        var persisted = 0
        viewModel.setPersistProgressCallback { persisted++ }
        viewModel.bindCoordinator(coordinator)

        // UI_HIDDEN：高于 RUNNING_LOW 会落盘，但不释放空闲播放器
        viewModel.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertEquals(1, persisted)
        assertEquals(0, released)
        assertTrue(coordinator.isActiveOwner(owner))

        // 达到 TRIM_MEMORY_BACKGROUND：落盘并释放空闲播放器
        viewModel.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertEquals(2, persisted)
        assertEquals(1, released)
        assertFalse(coordinator.isActiveOwner(owner))
    }
}
