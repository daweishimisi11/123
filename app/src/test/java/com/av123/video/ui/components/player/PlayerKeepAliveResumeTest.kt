package com.av123.video.ui.components.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R12 回归：保活返回（同一 ExoPlayer 实例再次挂载）不得用旧历史 startPositionMs 重复 seek，
 * 仅新建实例（首次挂载/切集/切版本释放后）才允许应用历史位置。
 */
class PlayerKeepAliveResumeTest {

    @Test
    fun `new instance allows initial seek on first attach`() {
        val state = PlayerDetachState()
        assertTrue("新建实例首次挂载应允许应用历史位置", state.shouldApplyInitialSeek())
        assertEquals(
            PlayerResumeAction.SEEK_INITIAL,
            resolvePlayerResumeAction(
                resumeOnAttach = false,
                appLocked = false,
                initialSeekAllowed = state.shouldApplyInitialSeek(),
                currentPositionMs = 300L,
                startPositionMs = 30_000L,
                toleranceMs = 1_500L
            )
        )
    }

    @Test
    fun `late history arrival on first mount still seeks`() {
        val state = PlayerDetachState()
        // 首次挂载时历史进度尚未加载（startPositionMs=0），不 seek 也不应消耗允许标记
        assertEquals(
            PlayerResumeAction.NONE,
            resolvePlayerResumeAction(
                resumeOnAttach = false,
                appLocked = false,
                initialSeekAllowed = state.shouldApplyInitialSeek(),
                currentPositionMs = 200L,
                startPositionMs = 0L,
                toleranceMs = 1_500L
            )
        )
        assertTrue("历史进度后到时仍应允许 seek", state.shouldApplyInitialSeek())
        assertEquals(
            PlayerResumeAction.SEEK_INITIAL,
            resolvePlayerResumeAction(
                resumeOnAttach = false,
                appLocked = false,
                initialSeekAllowed = state.shouldApplyInitialSeek(),
                currentPositionMs = 800L,
                startPositionMs = 30_000L,
                toleranceMs = 1_500L
            )
        )
    }

    @Test
    fun `keep alive return while playing skips stale seek and resumes play`() {
        val state = PlayerDetachState()
        assertTrue(state.markDetached(playing = true))
        val resumeOnAttach = state.consumeResumeOnAttach()
        assertTrue(resumeOnAttach)
        assertFalse("保活返回同实例不再允许历史 seek", state.shouldApplyInitialSeek())
        assertEquals(
            PlayerResumeAction.RESUME_PLAY,
            resolvePlayerResumeAction(
                resumeOnAttach = resumeOnAttach,
                appLocked = false,
                initialSeekAllowed = state.shouldApplyInitialSeek(),
                currentPositionMs = 400L,
                startPositionMs = 30_000L,
                toleranceMs = 1_500L
            )
        )
    }

    @Test
    fun `keep alive return while paused within tolerance does not seek stale position`() {
        val state = PlayerDetachState()
        assertTrue(state.markDetached(playing = false))
        val resumeOnAttach = state.consumeResumeOnAttach()
        assertFalse(resumeOnAttach)
        assertFalse(state.shouldApplyInitialSeek())
        assertEquals(
            PlayerResumeAction.NONE,
            resolvePlayerResumeAction(
                resumeOnAttach = resumeOnAttach,
                appLocked = false,
                initialSeekAllowed = state.shouldApplyInitialSeek(),
                currentPositionMs = 500L,
                startPositionMs = 30_000L,
                toleranceMs = 1_500L
            )
        )
    }

    @Test
    fun `keep alive return outside tolerance does not seek stale position`() {
        val state = PlayerDetachState()
        assertTrue(state.markDetached(playing = false))
        val resumeOnAttach = state.consumeResumeOnAttach()
        assertEquals(
            PlayerResumeAction.NONE,
            resolvePlayerResumeAction(
                resumeOnAttach = resumeOnAttach,
                appLocked = false,
                initialSeekAllowed = state.shouldApplyInitialSeek(),
                currentPositionMs = 10_000L,
                startPositionMs = 30_000L,
                toleranceMs = 1_500L
            )
        )
    }

    @Test
    fun `new instance does not seek when current position beyond tolerance`() {
        val state = PlayerDetachState()
        assertEquals(
            PlayerResumeAction.NONE,
            resolvePlayerResumeAction(
                resumeOnAttach = false,
                appLocked = false,
                initialSeekAllowed = state.shouldApplyInitialSeek(),
                currentPositionMs = 5_000L,
                startPositionMs = 30_000L,
                toleranceMs = 1_500L
            )
        )
    }

    @Test
    fun `locked keep alive return neither resumes nor seeks stale history`() {
        val state = PlayerDetachState()
        assertTrue(state.markDetached(playing = true))
        val resumeOnAttach = state.consumeResumeOnAttach()
        assertTrue(resumeOnAttach)
        assertEquals(
            PlayerResumeAction.NONE,
            resolvePlayerResumeAction(
                resumeOnAttach = resumeOnAttach,
                appLocked = true,
                initialSeekAllowed = state.shouldApplyInitialSeek(),
                currentPositionMs = 300L,
                startPositionMs = 30_000L,
                toleranceMs = 1_500L
            )
        )
    }

    @Test
    fun `release and recreate resets initial seek allowance`() {
        val state = PlayerDetachState()
        assertTrue(state.markDetached(playing = true))
        assertFalse(state.shouldApplyInitialSeek())
        // releasePlayer -> detachState.clear()，新实例重新允许历史 seek
        state.clear()
        assertTrue(state.shouldApplyInitialSeek())
        assertEquals(
            PlayerResumeAction.SEEK_INITIAL,
            resolvePlayerResumeAction(
                resumeOnAttach = state.consumeResumeOnAttach(),
                appLocked = false,
                initialSeekAllowed = state.shouldApplyInitialSeek(),
                currentPositionMs = 100L,
                startPositionMs = 30_000L,
                toleranceMs = 1_500L
            )
        )
    }

    @Test
    fun `requested release on detach clears resume and resets allowance after clear`() {
        val state = PlayerDetachState()
        assertTrue(state.markDetached(playing = true))
        state.requestReleaseOnDetach()
        assertFalse(state.markDetached(playing = true))
        assertFalse(state.consumeResumeOnAttach())
        state.clear()
        assertTrue(state.shouldApplyInitialSeek())
    }

    @Test
    fun `resume intent consumed once without restoring initial seek`() {
        val state = PlayerDetachState()
        assertTrue(state.markDetached(playing = true))
        assertTrue(state.consumeResumeOnAttach())
        assertFalse("续播意图只消费一次", state.consumeResumeOnAttach())
        assertFalse("接回后仍不允许历史 seek", state.shouldApplyInitialSeek())
    }
}
