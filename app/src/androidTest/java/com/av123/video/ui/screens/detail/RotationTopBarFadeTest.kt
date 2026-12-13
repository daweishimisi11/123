package com.av123.video.ui.screens.detail

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.ui.theme.Motion
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 09 包：紧凑屏点击全屏后，顶栏必须在方向请求之前完成淡出。
 * 这里用与生产 DetailScreen.topBar 完全相同的动效参数验证时序，
 * 避免顶栏随整个 Activity 窗口一起转到横屏。
 */
@RunWith(AndroidJUnit4::class)
class RotationTopBarFadeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun topBarIsGoneBeforeOrientationRequestAfterChromeFade() {
        composeRule.mainClock.autoAdvance = false
        var visible by mutableStateOf(true)
        composeRule.setContent {
            AnimatedVisibility(
                visible = visible,
                enter = fadeIn(Motion.FadeThrough) + slideInVertically { -it / 6 },
                exit = fadeOut(Motion.Overlay) + slideOutVertically { -it / 6 }
            ) {
                Box(
                    modifier = Modifier
                        .testTag("rotation-top-bar")
                        .fillMaxWidth()
                        .height(56.dp)
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.onNodeWithTag("rotation-top-bar").assertExists()

        composeRule.runOnIdle { visible = false }
        // CHROME_FADE_MS = Motion.OVERLAY_MS，淡出结束即请求方向
        composeRule.mainClock.advanceTimeBy(Motion.OVERLAY_MS.toLong() + 16L)
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onNodeWithTag("rotation-top-bar").assertDoesNotExist()
    }
}
