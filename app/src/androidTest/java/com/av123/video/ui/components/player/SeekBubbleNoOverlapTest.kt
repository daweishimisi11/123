package com.av123.video.ui.components.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 未呼出-横屏：胶囊不得落入 MiniSeekOverlay 区域，底边至少留一个安全间距。 */
@RunWith(AndroidJUnit4::class)
class SeekBubbleNoOverlapTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun bubble_staysAboveMiniSeekOverlayWithSafeGap() {
        val durationMs = 120_000L
        val targetMs = 60_000L
        val avatarSizeDp = 0
        val useAvatar = false

        composeRule.setContent {
            Box(Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .testTag(MINI_OVERLAY_TAG)
                ) {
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

        val overlayBounds = composeRule.onNodeWithTag(MINI_OVERLAY_TAG).getUnclippedBoundsInRoot()
        val bubbleBounds = composeRule.onNodeWithText("+1s").getUnclippedBoundsInRoot()

        assertTrue(
            "胶囊底边 ${bubbleBounds.bottom} 应不高于细进度条顶边 ${overlayBounds.top} " +
                "减去 ${SEEK_BUBBLE_SAFE_GAP_DP}dp 安全间距",
            bubbleBounds.bottom <= overlayBounds.top - SEEK_BUBBLE_SAFE_GAP_DP.dp
        )
    }

    private companion object {
        const val MINI_OVERLAY_TAG = "mini-seek-overlay"
    }
}
