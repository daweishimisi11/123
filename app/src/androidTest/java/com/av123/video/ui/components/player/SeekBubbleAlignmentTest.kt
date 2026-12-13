package com.av123.video.ui.components.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
 * 未呼出-横屏：预览胶囊中心必须落在细进度条的真实轨道几何上。
 * 轨道内缩与指示点直径直接调用生产端共享公式，避免测试复制公式后与实现一起漂移。
 * 三个位置各用独立测试，保证每个 ComposeTestRule 只 setContent 一次。
 */
@RunWith(AndroidJUnit4::class)
class SeekBubbleAlignmentTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun bubble_followsMiniSeekTrackGeometry_atStart() {
        setContentAt(0f)
        assertBubbleAt(0f)
    }

    @Test
    fun bubble_followsMiniSeekTrackGeometry_atMiddle() {
        setContentAt(0.5f)
        assertBubbleAt(0.5f)
    }

    @Test
    fun bubble_followsMiniSeekTrackGeometry_atEnd() {
        setContentAt(1f)
        assertBubbleAt(1f)
    }

    private fun setContentAt(fraction: Float) {
        val durationMs = 120_000L
        val targetMs = (durationMs * fraction).toLong()
        val useAvatar = false
        val avatarSizeDp = if (useAvatar) 42 else 0

        composeRule.setContent {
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
        composeRule.waitForIdle()
    }

    private fun assertBubbleAt(fraction: Float) {
        val bubbleBounds = composeRule.onNodeWithText("+1s").getUnclippedBoundsInRoot()
        val bubbleCenter = (bubbleBounds.left + bubbleBounds.right) / 2f
        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val rootWidth = rootBounds.right.value - rootBounds.left.value

        val inset = resolveMiniSeekTrackInsetDp()
        val thumbDiameter = resolveMiniSeekThumbDiameterDp(avatarSizeDp = 0, showAvatar = false)
        val travel = (rootWidth - inset * 2f - thumbDiameter).coerceAtLeast(0f)
        val expectedCenter = inset + travel * fraction + thumbDiameter / 2f

        assertEquals(
            "fraction=$fraction 胶囊中心 ${bubbleCenter.value}dp 应贴合轨道中心 ${expectedCenter}dp",
            expectedCenter,
            bubbleCenter.value,
            1f
        )
        assertTrue("fraction=$fraction 胶囊左侧被裁切", bubbleBounds.left.value >= 0f)
        assertTrue("fraction=$fraction 胶囊右侧被裁切", bubbleBounds.right <= rootBounds.right)
    }
}
