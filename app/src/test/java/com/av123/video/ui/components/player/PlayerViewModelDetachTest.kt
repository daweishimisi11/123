package com.av123.video.ui.components.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 播放器 detach / 自动续播状态机回归：同页返回能续播，且标记只消费一次 */
class PlayerViewModelDetachTest {

    @Test
    fun `detach while playing consumes resume only once`() {
        val state = PlayerDetachState()
        assertTrue(state.markDetached(playing = true))
        assertTrue(state.detached)
        assertTrue(state.consumeResumeOnAttach())
        assertFalse("续播标记只能消费一次", state.consumeResumeOnAttach())
        assertFalse(state.detached)
    }

    @Test
    fun `detach while paused does not resume`() {
        val state = PlayerDetachState()
        assertTrue(state.markDetached(playing = false))
        assertFalse(state.consumeResumeOnAttach())
    }

    @Test
    fun `repeated detach keeps earlier playing intent`() {
        val state = PlayerDetachState()
        assertTrue(state.markDetached(playing = true))
        assertTrue(state.markDetached(playing = false))
        assertTrue("第一次在播应保留续播意图", state.consumeResumeOnAttach())
    }

    @Test
    fun `requested release skips pause and clears resume`() {
        val state = PlayerDetachState()
        assertTrue(state.markDetached(playing = true))
        state.requestReleaseOnDetach()
        assertFalse("切版本 detach 应直接释放而不是暂停", state.markDetached(playing = true))
        assertFalse(state.consumeResumeOnAttach())
    }
}
