package com.av123.video.ui.components.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 未呼出-横屏：胶囊水平中心必须严格跟随 Material3 Slider 的滑块圆心，且两端不裁切。
 * 胶囊只有 delta 文本（"+1s"），其水平内边距对称，故文本中心即胶囊中心。
 */
@RunWith(AndroidJUnit4::class)
class SeekBubbleAlignmentTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun assertAlignedAt(fraction: Float) {
        val durationMs = 120_000L
        val avatarSizeDp = 42
        val targetMs = (durationMs * fraction).toLong()

        composeRule.setContent {
            Box(Modifier.fillMaxSize()) {
                HorizontalSeekPreviewOverlay(
                    seekTargetMs = targetMs,
                    seekStartMs = targetMs - 1_000L,
                    progressState = PlaybackProgressState(initialDurationMs = durationMs),
                    isControllerVisible = false,
                    isFullscreen = true,
                    useActressAvatar = true,
                    avatarSizeDp = avatarSizeDp,
                    sliderContainerHeightDp = avatarSizeDp.toFloat(),
                    miniOverlayHeightDp = resolveMiniSeekOverlayHeightDp(true, avatarSizeDp),
                    modifier = Modifier.align(Alignment.BottomCenter)
                )
            }
        }

        val rootRight = composeRule.onRoot().getUnclippedBoundsInRoot().right
        val bubbleBounds = composeRule.onNodeWithText("+1s").getUnclippedBoundsInRoot()
        val thumbRadius = resolveThumbRadiusDp(avatarSizeDp, true).dp
        // 外层 12dp 水平 padding 与 MiniSeekOverlay 内边距对齐，轨道圆心 = r + f * (w - 2r)
        val trackWidth = rootRight - 12.dp * 2f - thumbRadius * 2f
        val expectedCenter = 12.dp + thumbRadius + trackWidth * fraction
        val actualCenter = (bubbleBounds.left + bubbleBounds.right) / 2f

        assertEquals(expectedCenter.value, actualCenter.value, 1f)
        assertTrue("胶囊左边界被裁切", bubbleBounds.left >= 0.dp)
        assertTrue("胶囊右边界被裁切", bubbleBounds.right <= rootRight)
    }

    @Test
    fun bubble_alignsWithThumbAtStart() = assertAlignedAt(0f)

    @Test
    fun bubble_alignsWithThumbAtMiddle() = assertAlignedAt(0.5f)

    @Test
    fun bubble_alignsWithThumbAtEnd() = assertAlignedAt(1f)
}
