package com.av123.video.ui.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockPolicyTest {

    @Test
    fun `shouldRelockAfterBackground respects immediate and timed thresholds`() {
        assertTrue(shouldRelockAfterBackground(awayMs = 0L, relockAfterMs = 0L))
        assertFalse(shouldRelockAfterBackground(awayMs = 29_999L, relockAfterMs = 30_000L))
        assertTrue(shouldRelockAfterBackground(awayMs = 30_000L, relockAfterMs = 30_000L))
        assertTrue(shouldRelockAfterBackground(awayMs = 60_000L, relockAfterMs = 30_000L))
    }

    @Test
    fun `resolveAppLockToggleAction requires auth when turning off if credentials exist`() {
        assertEquals(
            AppLockToggleAction.REQUIRE_AUTH,
            resolveAppLockToggleAction(targetEnabled = false, canAuthenticate = true)
        )
        assertEquals(
            AppLockToggleAction.REQUIRE_AUTH,
            resolveAppLockToggleAction(targetEnabled = true, canAuthenticate = true)
        )
        assertEquals(
            AppLockToggleAction.DISABLE_DIRECT,
            resolveAppLockToggleAction(targetEnabled = false, canAuthenticate = false)
        )
        assertEquals(
            AppLockToggleAction.SHOW_UNAVAILABLE,
            resolveAppLockToggleAction(targetEnabled = true, canAuthenticate = false)
        )
    }

    @Test
    fun `AppLockState relocks only after timeout and remembers prior unlock across background`() {
        val state = AppLockState(initialUnlocked = false, relockAfterMs = 30_000L)
        assertFalse(state.unlocked)
        assertFalse(state.hasUnlockedOnce)
        assertTrue(state.isLockedOrPendingRelock(nowMs = 1_000L))

        state.unlock()
        assertTrue(state.unlocked)
        assertTrue(state.hasUnlockedOnce)

        // 短暂切后台（未超时）不触发重新锁定
        state.markBackgrounded(nowMs = 10_000L)
        assertFalse(state.isLockedOrPendingRelock(nowMs = 25_000L))
        assertFalse(state.evaluateOnResume(nowMs = 25_000L))
        assertTrue(state.unlocked)

        // 离开达到或超过 30 秒后回前台触发锁定，但 hasUnlockedOnce 保留以保住页面导航栈
        state.markBackgrounded(nowMs = 30_000L)
        assertTrue(state.isLockedOrPendingRelock(nowMs = 60_000L))
        assertTrue(state.evaluateOnResume(nowMs = 60_000L))
        assertFalse(state.unlocked)
        assertTrue(state.hasUnlockedOnce)

        // 指纹解锁后恢复已解锁状态
        state.unlock()
        assertTrue(state.unlocked)
        assertTrue(state.hasUnlockedOnce)
    }

    @Test
    fun `lockImmediately locks regardless of background timeout and preserves unlock history`() {
        val state = AppLockState(initialUnlocked = true, relockAfterMs = 300_000L)
        state.markBackgrounded(nowMs = 10_000L)

        // 熄屏/锁屏立即上锁，无视 5 分钟超时阈值
        state.lockImmediately()

        assertFalse(state.unlocked)
        assertTrue(state.hasUnlockedOnce)
        assertEquals(0L, state.backgroundedAt)
        assertTrue(state.isLockedOrPendingRelock(nowMs = 10_001L))
        assertTrue(state.evaluateOnResume(nowMs = 10_001L))
    }

    @Test
    fun `shouldAutoLaunchAppLockPrompt requires lock, resume, window focus, ready device and no debounce`() {
        assertTrue(
            shouldAutoLaunchAppLockPrompt(
                unlocked = false,
                isResumed = true,
                isWindowFocused = true,
                isPromptShowing = false,
                isSuppressedUntilBackground = false,
                isDeviceReady = true
            )
        )
        assertFalse(
            shouldAutoLaunchAppLockPrompt(
                unlocked = true,
                isResumed = true,
                isWindowFocused = true,
                isPromptShowing = false,
                isSuppressedUntilBackground = false,
                isDeviceReady = true
            )
        )
        assertFalse(
            shouldAutoLaunchAppLockPrompt(
                unlocked = false,
                isResumed = false,
                isWindowFocused = true,
                isPromptShowing = false,
                isSuppressedUntilBackground = false,
                isDeviceReady = true
            )
        )
        assertFalse(
            shouldAutoLaunchAppLockPrompt(
                unlocked = false,
                isResumed = true,
                isWindowFocused = false,
                isPromptShowing = false,
                isSuppressedUntilBackground = false,
                isDeviceReady = true
            )
        )
        assertFalse(
            shouldAutoLaunchAppLockPrompt(
                unlocked = false,
                isResumed = true,
                isWindowFocused = true,
                isPromptShowing = true,
                isSuppressedUntilBackground = false,
                isDeviceReady = true
            )
        )
        assertFalse(
            shouldAutoLaunchAppLockPrompt(
                unlocked = false,
                isResumed = true,
                isWindowFocused = true,
                isPromptShowing = false,
                isSuppressedUntilBackground = true,
                isDeviceReady = true
            )
        )
        assertFalse(
            shouldAutoLaunchAppLockPrompt(
                unlocked = false,
                isResumed = true,
                isWindowFocused = true,
                isPromptShowing = false,
                isSuppressedUntilBackground = false,
                isDeviceReady = false
            )
        )
    }

    @Test
    fun `lockImmediately preserves fullscreen content marker across relock and unlock`() {
        val state = AppLockState(initialUnlocked = true, relockAfterMs = 30_000L)
        state.isFullscreenContentActive = true

        state.lockImmediately()
        assertFalse(state.unlocked)
        assertTrue(state.isFullscreenContentActive)

        state.unlock()
        assertTrue(state.unlocked)
        assertTrue(state.isFullscreenContentActive)
    }

    @Test
    fun `resolveAppLockUnavailableAction covers enabled unlocked credential and prompt matrix`() {
        // 未启用或已解锁：不进入凭据不可用兜底
        assertEquals(
            AppLockUnavailableAction.NONE,
            resolveAppLockUnavailableAction(
                enabled = false,
                unlocked = false,
                canAuthenticate = false,
                isPromptShowing = false
            )
        )
        assertEquals(
            AppLockUnavailableAction.NONE,
            resolveAppLockUnavailableAction(
                enabled = false,
                unlocked = false,
                canAuthenticate = false,
                isPromptShowing = true
            )
        )
        assertEquals(
            AppLockUnavailableAction.NONE,
            resolveAppLockUnavailableAction(
                enabled = true,
                unlocked = true,
                canAuthenticate = false,
                isPromptShowing = false
            )
        )
        assertEquals(
            AppLockUnavailableAction.NONE,
            resolveAppLockUnavailableAction(
                enabled = true,
                unlocked = true,
                canAuthenticate = true,
                isPromptShowing = false
            )
        )
        // 已启用、锁定中且凭据可用：走正常解锁流程
        assertEquals(
            AppLockUnavailableAction.NONE,
            resolveAppLockUnavailableAction(
                enabled = true,
                unlocked = false,
                canAuthenticate = true,
                isPromptShowing = false
            )
        )
        assertEquals(
            AppLockUnavailableAction.NONE,
            resolveAppLockUnavailableAction(
                enabled = true,
                unlocked = false,
                canAuthenticate = true,
                isPromptShowing = true
            )
        )
        // 已启用、锁定中且凭据不可用：展示兜底说明与出口
        assertEquals(
            AppLockUnavailableAction.SHOW_FALLBACK,
            resolveAppLockUnavailableAction(
                enabled = true,
                unlocked = false,
                canAuthenticate = false,
                isPromptShowing = false
            )
        )
        // 凭据不可用但系统验证弹窗仍在展示：先关闭弹窗再进入兜底
        assertEquals(
            AppLockUnavailableAction.DISMISS_PROMPT_AND_SHOW_FALLBACK,
            resolveAppLockUnavailableAction(
                enabled = true,
                unlocked = false,
                canAuthenticate = false,
                isPromptShowing = true
            )
        )
    }

    @Test
    fun `shouldDelayAutoPromptForLandscapeRestore waits only while fullscreen activity is settling back to landscape`() {
        assertTrue(
            shouldDelayAutoPromptForLandscapeRestore(
                isFullscreenContentActive = true,
                isLandscape = false,
                landscapeWaitElapsed = false
            )
        )
        assertFalse(
            shouldDelayAutoPromptForLandscapeRestore(
                isFullscreenContentActive = true,
                isLandscape = true,
                landscapeWaitElapsed = false
            )
        )
        assertFalse(
            shouldDelayAutoPromptForLandscapeRestore(
                isFullscreenContentActive = true,
                isLandscape = false,
                landscapeWaitElapsed = true
            )
        )
        assertFalse(
            shouldDelayAutoPromptForLandscapeRestore(
                isFullscreenContentActive = false,
                isLandscape = false,
                landscapeWaitElapsed = false
            )
        )
    }

    @Test
    fun `resolveAppLockPromptErrorAction switches to fallback immediately when credentials were removed`() {
        assertEquals(
            AppLockPromptErrorAction.MOVE_TASK_TO_BACK,
            resolveAppLockPromptErrorAction(canAuthenticateNow = true)
        )
        assertEquals(
            AppLockPromptErrorAction.SHOW_CREDENTIAL_UNAVAILABLE_FALLBACK,
            resolveAppLockPromptErrorAction(canAuthenticateNow = false)
        )
    }
}
