package com.av123.video.ui.components.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 全局单槽播放器协调器单测：验证跨详情页抢占释放、同页保活不自杀、
 * 晚到释放不误伤新页面，以及低内存仅释放空闲保活实例。
 */
class ActivePlayerCoordinatorTest {

    @Test
    fun `acquire evicts previous owner and preserves single active slot`() {
        val coordinator = ActivePlayerCoordinator()
        val ownerA = Any()
        val ownerB = Any()
        var releasedA = 0
        var releasedB = 0

        coordinator.acquire(ownerA) {
            releasedA++
            coordinator.release(ownerA)
        }
        assertTrue(coordinator.isActiveOwner(ownerA))
        assertEquals(0, releasedA)

        // 同一个 owner 重复 acquire（保活返回 / 静默换源）不得触发释放
        coordinator.acquire(ownerA) {
            releasedA++
            coordinator.release(ownerA)
        }
        assertTrue(coordinator.isActiveOwner(ownerA))
        assertEquals(0, releasedA)

        // 新详情页 B 起播抢占：立即触发 A 释放，且 B 成为唯一活跃槽位
        coordinator.acquire(ownerB) {
            releasedB++
            coordinator.release(ownerB)
        }
        assertEquals(1, releasedA)
        assertEquals(0, releasedB)
        assertFalse(coordinator.isActiveOwner(ownerA))
        assertTrue(coordinator.isActiveOwner(ownerB))

        // 被抢占的旧页面 A 晚到调用 release(ownerA)，不得误清 B 的槽位
        coordinator.release(ownerA)
        assertTrue(coordinator.isActiveOwner(ownerB))
    }

    @Test
    fun `releaseIfIdle only evicts detached idle owner`() {
        val coordinator = ActivePlayerCoordinator()
        val owner = Any()
        var idle = false
        var released = 0

        coordinator.acquire(owner, isIdle = { idle }) {
            released++
        }

        // 正在播放/未 detach 时不得释放
        coordinator.releaseIfIdle()
        assertEquals(0, released)
        assertTrue(coordinator.isActiveOwner(owner))

        // detach 空闲态下触发 releaseIfIdle，立即释放并清空槽位
        idle = true
        coordinator.releaseIfIdle()
        assertEquals(1, released)
        assertFalse(coordinator.isActiveOwner(owner))
    }

    @Test
    fun `releaseAll evicts active owner regardless of idle state`() {
        val coordinator = ActivePlayerCoordinator()
        val owner = Any()
        var released = 0

        coordinator.acquire(owner, isIdle = { false }) {
            released++
        }
        coordinator.releaseAll()
        assertEquals(1, released)
        assertFalse(coordinator.isActiveOwner(owner))
    }
}
