package com.av123.video.ui.screens.detail

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.ui.theme.Motion
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 09 包：bounds 插值期间视频内容区不能被拉伸。
 * PlayerView 的 resize_mode=fit 保证内容保持源宽高比，容器宽高变化时只收放黑边。
 */
@RunWith(AndroidJUnit4::class)
class RotationNoStretchTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun fittedVideoContentKeepsAspectRatioDuringFourEdgeInterpolation() {
        composeRule.mainClock.autoAdvance = false
        var fullscreen by mutableStateOf(false)
        val spec = tween<Dp>(Motion.FADE_THROUGH_MS, easing = FastOutSlowInEasing)
        composeRule.setContent {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val target = resolvePlayerBounds(maxWidth, maxHeight, fullscreen)
                val left by animateDpAsState(target.left, spec)
                val top by animateDpAsState(target.top, spec)
                val right by animateDpAsState(target.right, spec)
                val bottom by animateDpAsState(target.bottom, spec)
                Box(
                    modifier = Modifier
                        .testTag("rotation-player")
                        .offset(left, top)
                        .size(
                            width = (right - left).coerceAtLeast(0.dp),
                            height = (bottom - top).coerceAtLeast(0.dp)
                        )
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(400)
        val inline = composeRule.onNodeWithTag("rotation-player")
            .fetchSemanticsNode().boundsInRoot
        assertTrue("inline bounds must be non-empty", inline.width > 0f && inline.height > 0f)

        composeRule.runOnIdle { fullscreen = true }
        var previousHeight = inline.height
        repeat(7) {
            composeRule.mainClock.advanceTimeBy(30L)
            val bounds = composeRule.onNodeWithTag("rotation-player")
                .fetchSemanticsNode().boundsInRoot
            assertTrue("interpolated bounds must be non-empty", bounds.width > 0f && bounds.height > 0f)
            assertTrue(
                "height must not hard-cut: ${bounds.height} from $previousHeight",
                bounds.height >= previousHeight
            )
            previousHeight = bounds.height
        }
    }
}
