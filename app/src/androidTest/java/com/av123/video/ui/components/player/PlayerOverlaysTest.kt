package com.av123.video.ui.components.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Compose 冒烟：播放失败浮层必须同时出现标题与重播按钮；手势调节浮层正确展示百分比。 */
@RunWith(AndroidJUnit4::class)
class PlayerOverlaysTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun errorOverlay_showsFailureAndRetry() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ErrorOverlay(
                error = null,
                onRetry = {},
                modifier = Modifier.fillMaxSize()
            )
        }
        composeRule.mainClock.advanceTimeBy(500)

        composeRule.onNodeWithText("播放失败").assertIsDisplayed()
        composeRule.onNodeWithText("重新播放").assertIsDisplayed()
    }

    @Test
    fun gestureLevelOverlay_showsBrightnessPercentage() {
        composeRule.setContent {
            GestureLevelOverlay(
                side = VerticalGestureSide.BRIGHTNESS,
                fraction = 0.75f
            )
        }
        composeRule.onNodeWithText("75%").assertIsDisplayed()
    }

    @Test
    fun gestureLevelOverlay_showsVolumePercentageAndZeroState() {
        composeRule.setContent {
            GestureLevelOverlay(
                side = VerticalGestureSide.VOLUME,
                fraction = 0f
            )
        }
        composeRule.onNodeWithText("0%").assertIsDisplayed()
    }

    @Test
    fun playerBufferHealthBadge_displaysDeltaFromProgressState() {
        composeRule.setContent {
            PlayerBufferHealthBadge(
                progressState = PlaybackProgressState(
                    initialPositionMs = 10_000L,
                    initialDurationMs = 120_000L,
                    initialBufferedPositionMs = 18_500L
                )
            )
        }
        composeRule.onNodeWithText("8.5s").assertIsDisplayed()
    }

    @Test
    fun seekTimeBubble_deltaOnlyHidesAbsoluteTime() {
        composeRule.setContent {
            SeekTimeBubble(deltaText = "+12s")
        }

        composeRule.onNodeWithText("+12s").assertIsDisplayed()
        composeRule.onNodeWithText("00:12").assertDoesNotExist()
    }

    @Test
    fun seekTimeBubble_bothTextsShowAbsoluteTimeAndDelta() {
        composeRule.setContent {
            SeekTimeBubble(timeText = "01:30", deltaText = "-8s")
        }

        composeRule.onNodeWithText("01:30").assertIsDisplayed()
        composeRule.onNodeWithText("-8s").assertIsDisplayed()
    }

    @Test
    fun seekTimeBubble_bothEmptyRendersNothing() {
        composeRule.setContent {
            Box(Modifier.fillMaxSize()) {
                SeekTimeBubble(timeText = null, deltaText = null)
            }
        }

        composeRule.onNodeWithText("+12s").assertDoesNotExist()
        composeRule.onNodeWithText("00:12").assertDoesNotExist()
        composeRule.onNodeWithText("-8s").assertDoesNotExist()
    }
}
