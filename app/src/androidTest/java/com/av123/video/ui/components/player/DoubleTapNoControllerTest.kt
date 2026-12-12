package com.av123.video.ui.components.player

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.av123.video.data.prefs.SeekGestureSensitivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 双击画面中央只切换播放/暂停，不呼出完整控制层（避免遮挡画面）；
 * 单击仍负责呼出控制层，删除 `onShowController` 后不应失效。
 */
@RunWith(AndroidJUnit4::class)
class DoubleTapNoControllerTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private class Counters {
        var playToggled = 0
        var controllerVisible = false
    }

    @Test
    fun doubleTapCenter_togglesPlaybackAndKeepsControllerHidden() {
        val counters = Counters()
        setGestureLayer(counters)

        composeRule.onNodeWithTag("gesture_layer").performTouchInput { doubleClick(center) }
        composeRule.waitForIdle()

        assertEquals(1, counters.playToggled)
        assertFalse("双击中央不应呼出控制条", counters.controllerVisible)
    }

    @Test
    fun singleTap_stillTogglesController() {
        val counters = Counters()
        setGestureLayer(counters)

        composeRule.onNodeWithTag("gesture_layer").performClick()
        // onTap 与 onDoubleTap 共存时，单击要等 doubleTapTimeout（约 300ms）过去才派发
        composeRule.mainClock.advanceTimeBy(600)
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 2_000) { counters.controllerVisible }

        assertEquals(0, counters.playToggled)
        assertTrue(
            "单击仍应呼出控制条 toggled=${counters.playToggled} visible=${counters.controllerVisible}",
            counters.controllerVisible
        )
    }

    private fun setGestureLayer(counters: Counters) {
        composeRule.setContent {
            val player = remember { ExoPlayer.Builder(context).build() }
            DisposableEffect(player) {
                onDispose { player.release() }
            }
            val progressState = remember {
                PlaybackProgressState(
                    initialPositionMs = 10_000L,
                    initialDurationMs = 60_000L
                )
            }
            MaterialTheme {
                PlayerGestureLayer(
                    player = player,
                    progressState = progressState,
                    isFullscreen = true,
                    isInPip = false,
                    isLocked = false,
                    hasError = false,
                    isPlaying = false,
                    seekGestureSensitivity = SeekGestureSensitivity.STANDARD,
                    onToggleController = { counters.controllerVisible = !counters.controllerVisible },
                    onLockTap = {},
                    onTogglePlayOrReplay = { counters.playToggled += 1 },
                    onDoubleSeekFeedback = { _, _ -> },
                    onLongPressSpeedChange = {},
                    onSeekPreviewStart = {},
                    onSeekPreviewTarget = {},
                    onSeekingChange = {},
                    onVerticalGestureUpdate = { _, _ -> },
                    onVerticalGestureEnd = {},
                    onBrightnessAdjusted = {},
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("gesture_layer")
                )
            }
        }
    }
}
