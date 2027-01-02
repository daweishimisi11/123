package com.av123.video.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AsyncActionButtonLogicTest {

    @Test
    fun clickableGuardBlocksLoadingAndDisabledStates() {
        assertTrue(isAsyncActionClickable(AsyncActionState.Idle, enabled = true))
        assertTrue(isAsyncActionClickable(AsyncActionState.Success, enabled = true))
        assertTrue(isAsyncActionClickable(AsyncActionState.Error, enabled = true))
        assertFalse(isAsyncActionClickable(AsyncActionState.Loading, enabled = true))
        assertFalse(isAsyncActionClickable(AsyncActionState.Idle, enabled = false))
    }

    @Test
    fun autoResetAppliesOnlyToTerminalFeedbackStates() {
        assertFalse(shouldAutoResetAsyncAction(AsyncActionState.Idle))
        assertFalse(shouldAutoResetAsyncAction(AsyncActionState.Loading))
        assertTrue(shouldAutoResetAsyncAction(AsyncActionState.Success))
        assertTrue(shouldAutoResetAsyncAction(AsyncActionState.Error))
    }

    @Test
    fun resolveAsyncActionLabelMapsAllStates() {
        assertEquals(
            "检查更新",
            resolveAsyncActionLabel(AsyncActionState.Idle, "检查更新", "检查中", "已完成", "重试")
        )
        assertEquals(
            "检查中",
            resolveAsyncActionLabel(AsyncActionState.Loading, "检查更新", "检查中", "已完成", "重试")
        )
        assertEquals(
            "已完成",
            resolveAsyncActionLabel(AsyncActionState.Success, "检查更新", "检查中", "已完成", "重试")
        )
        assertEquals(
            "重试",
            resolveAsyncActionLabel(AsyncActionState.Error, "检查更新", "检查中", "已完成", "重试")
        )
    }

    @Test
    fun controllerPreventsReentrantLoadingAndResetsOnCurrentGenerationOnly() {
        val controller = AsyncActionFeedbackController()
        assertEquals(AsyncActionState.Idle, controller.state)

        assertTrue(controller.startLoading())
        assertEquals(AsyncActionState.Loading, controller.state)
        assertFalse(controller.startLoading())

        val doneGen = controller.complete(success = true)
        assertEquals(AsyncActionState.Success, controller.state)
        assertFalse(controller.resetIfCurrent(doneGen - 1))
        assertEquals(AsyncActionState.Success, controller.state)

        assertTrue(controller.resetIfCurrent(doneGen))
        assertEquals(AsyncActionState.Idle, controller.state)
    }

    @Test
    fun rapidRetryInvalidatesStaleErrorReset() {
        val controller = AsyncActionFeedbackController()
        assertTrue(controller.startLoading())
        val firstErrorGen = controller.complete(success = false)
        assertEquals(AsyncActionState.Error, controller.state)

        assertTrue(controller.startLoading())
        assertEquals(AsyncActionState.Loading, controller.state)
        assertFalse(controller.resetIfCurrent(firstErrorGen))

        val secondSuccessGen = controller.complete(success = true)
        assertFalse(controller.resetIfCurrent(firstErrorGen))
        assertTrue(controller.resetIfCurrent(secondSuccessGen))
        assertEquals(AsyncActionState.Idle, controller.state)
    }

    @Test
    fun clearResetsToIdleAndInvalidatesTimeout() {
        val controller = AsyncActionFeedbackController()
        controller.startLoading()
        val gen = controller.complete(success = true)
        controller.clear()

        assertEquals(AsyncActionState.Idle, controller.state)
        assertFalse(controller.resetIfCurrent(gen))
    }
}
