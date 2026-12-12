package com.av123.video

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #16：锁定/待重锁期间临时启用 FLAG_SECURE，解锁后恢复用户设置 */
class AppLockSecureFlagTest {

    @Test
    fun `未开启防截屏但锁定中仍需保护窗口`() {
        assertTrue(
            shouldProtectScreen(
                blockScreenshots = false,
                lockedOrPendingRelock = true
            )
        )
    }

    @Test
    fun `未开启防截屏且已解锁时不加 FLAG_SECURE`() {
        assertFalse(
            shouldProtectScreen(
                blockScreenshots = false,
                lockedOrPendingRelock = false
            )
        )
    }

    @Test
    fun `用户开启防截屏时始终保护窗口`() {
        assertTrue(
            shouldProtectScreen(
                blockScreenshots = true,
                lockedOrPendingRelock = false
            )
        )
        assertTrue(
            shouldProtectScreen(
                blockScreenshots = true,
                lockedOrPendingRelock = true
            )
        )
    }
}
