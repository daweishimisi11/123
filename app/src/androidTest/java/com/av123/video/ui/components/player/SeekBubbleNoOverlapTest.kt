package com.av123.video.ui.components.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 未呼出-横屏：胶囊底边与细进度条指示点**上沿**的间距必须恒等于 [SEEK_BUBBLE_THUMB_GAP_DP]，
 * 且不随头像尺寸/浮层固定高度漂移。指示点 bounds 直接读生产组件（testTag），不复制几何公式。
 */
@RunWith(AndroidJUnit4::class)
class SeekBubbleNoOverlapTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun bubble_sitsFixedGapAboveMiniSeekThumb() {
        val durationMs = 120_000L
        val targetMs = 60_000L
        val avatarSizeDp = 0
        val useAvatar = false

        composeRule.setContent {
            Box(Modifier.fillMaxSize()) {
                // 与生产播放器一致：未呼出细进度条贴底居中，否则 thumb 会落在容器顶部导致间距失真
                Box(Modifier.align(Alignment.BottomCenter)) {
                    MiniSeekOverlay(
                        progressState = PlaybackProgressState(initialDurationMs = durationMs),
                        overridePositionMs = targetMs,
                        useActressAvatar = useAvatar,
                        avatarSizeDp = avatarSizeDp
                    )
                }
                HorizontalSeekPreviewOverlay(
                    seekTargetMs = targetMs,
                    seekStartMs = targetMs - 1_000L,
                    progressState = PlaybackProgressState(initialDurationMs = durationMs),
                    isControllerVisible = false,
                    isFullscreen = true,
                    thumbDiameterDp = resolveMiniSeekThumbDiameterDp(avatarSizeDp, useAvatar),
                    sliderContainerHeightDp = 28f,
                    miniOverlayHeightDp = resolveMiniSeekOverlayHeightDp(useAvatar, avatarSizeDp),
                    trackInsetDp = resolveMiniSeekTrackInsetDp(),
                    trackThumbDiameterDp = resolveMiniSeekThumbDiameterDp(avatarSizeDp, useAvatar),
                    modifier = Modifier.align(Alignment.BottomCenter)
                )
            }
        }

        val thumbBounds = composeRule.onNodeWithTag(MINI_SEEK_THUMB_TEST_TAG)
            .getUnclippedBoundsInRoot()
        val bubbleBounds = composeRule.onNodeWithText("+1s").getUnclippedBoundsInRoot()

        val gap = thumbBounds.top.value - bubbleBounds.bottom.value
        assertEquals(
            "胶囊底边 ${bubbleBounds.bottom} 与指示点上沿 ${thumbBounds.top} 的间距应恒为 " +
                "${SEEK_BUBBLE_THUMB_GAP_DP}dp（实际 ${gap}dp）",
            SEEK_BUBBLE_THUMB_GAP_DP,
            gap,
            1f
        )
    }
}
