package com.av123.video.ui.components.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 未呼出-横屏：胶囊水平中心必须严格跟随 MiniSeekBar 真实滑块圆心。
 * 直接读取带 testTag 的滑块 bounds 做比对，避免测试复制实现公式而与实现一起错。
 */
@RunWith(AndroidJUnit4::class)
class SeekBubbleAlignmentTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun bubble_centersOnMiniSeekThumb_atStartMiddleEnd() {
        val durationMs = 120_000L
        val fractionState = mutableStateOf(0f)
        val useAvatarState = mutableStateOf(false)

        // ComposeTestRule 每个测试只能 setContent 一次，切换场景靠状态更新。
        composeRule.setContent {
            val fraction = fractionState.value
            val useAvatar = useAvatarState.value
            val targetMs = (durationMs * fraction).toLong()
            val avatarSizeDp = if (useAvatar) 42 else 0

            Box(Modifier.fillMaxSize()) {
                MiniSeekOverlay(
                    progressState = PlaybackProgressState(initialDurationMs = durationMs),
                    overridePositionMs = targetMs,
                    useActressAvatar = useAvatar,
                    actressAvatarUrls = emptyList(),
                    avatarSizeDp = avatarSizeDp
                )
                HorizontalSeekPreviewOverlay(
                    seekTargetMs = targetMs,
                    seekStartMs = targetMs - 1_000L,
                    progressState = PlaybackProgressState(initialDurationMs = durationMs),
                    isControllerVisible = false,
                    isFullscreen = true,
                    useActressAvatar = useAvatar,
                    avatarSizeDp = avatarSizeDp,
                    sliderContainerHeightDp = 28f,
                    miniOverlayHeightDp = resolveMiniSeekOverlayHeightDp(useAvatar, avatarSizeDp),
                    trackInsetDp = resolveMiniSeekTrackInsetDp(),
                    trackThumbDiameterDp = resolveMiniSeekThumbDiameterDp(avatarSizeDp, useAvatar),
                    modifier = Modifier.align(Alignment.BottomCenter)
                )
            }
        }

        listOf(0f, 0.5f, 1f).forEach { fraction ->
            composeRule.runOnIdle {
                fractionState.value = fraction
                useAvatarState.value = false
            }
            composeRule.waitForIdle()
            assertAlignedAt(fraction, useAvatar = false)
        }
    }

    private fun assertAlignedAt(fraction: Float, useAvatar: Boolean) {
        val thumbBounds = composeRule.onNodeWithTag(MINI_SEEK_THUMB_TEST_TAG)
            .getUnclippedBoundsInRoot()
        val bubbleBounds = composeRule.onNodeWithText("+1s").getUnclippedBoundsInRoot()
        val thumbCenter = (thumbBounds.left + thumbBounds.right) / 2f
        val bubbleCenter = (bubbleBounds.left + bubbleBounds.right) / 2f

        assertEquals(
            "fraction=$fraction useAvatar=$useAvatar 胶囊中心 ${bubbleCenter.value}dp " +
                "应贴合滑块中心 ${thumbCenter.value}dp",
            thumbCenter.value,
            bubbleCenter.value,
            1f
        )
        assertTrue("fraction=$fraction 胶囊左侧被裁切", bubbleBounds.left.value >= 0f)
        val rootRight = composeRule.onRoot().getUnclippedBoundsInRoot().right
        assertTrue("fraction=$fraction 胶囊右侧被裁切", bubbleBounds.right <= rootRight)
    }
}
