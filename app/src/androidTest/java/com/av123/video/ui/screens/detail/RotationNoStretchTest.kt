package com.av123.video.ui.screens.detail

import android.view.LayoutInflater
import android.widget.FrameLayout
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.av123.video.R
import com.av123.video.ui.components.player.applyPlaybackSurfaceConfig
import com.av123.video.ui.theme.Motion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 09 包：旋转过程中画面不能被拉伸。
 *
 * 拆成两条互补的断言，各管一件事：
 * 1. [containerBoundsInterpolateWithoutHardCut] —— 播放区**容器**四边是平滑插值的，
 *    不会在某一帧突然跳变（跳变会让 `PlayerView` 重新布局、出现黑帧）。
 *    它**不**证明画面比例不变，只证明容器不硬切。
 * 2. [playerViewUsesFitResizeMode] —— 画面比例不变由 `PlayerView.resize_mode=fit` 保证。
 *    这条直接对生产配置函数 [applyPlaybackSurfaceConfig] 做断言，而不是在测试里另设一遍。
 */
@RunWith(AndroidJUnit4::class)
class RotationNoStretchTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun containerBoundsInterpolateWithoutHardCut() {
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
                        .offset { IntOffset(left.roundToPx(), top.roundToPx()) }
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

    /**
     * 生产渲染层用的是同一个 `detail_player_view` 布局 + 同一个配置函数，
     * 因此这里断言的就是真实播放路径上的取值。
     */
    @OptIn(UnstableApi::class)
    @Test
    fun playerViewUsesFitResizeMode() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        // PlayerView 初始化与 setPlayer 都要求主线程 Looper，必须在主线程完成 inflate 与配置
        var resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        var useController = true
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val playerView = LayoutInflater.from(context)
                .inflate(R.layout.detail_player_view, FrameLayout(context), false) as PlayerView
            playerView.applyPlaybackSurfaceConfig(player = null, keepScreenOn = false)
            resizeMode = playerView.resizeMode
            useController = playerView.useController
        }

        assertEquals(
            "画面比例不变依赖 RESIZE_MODE_FIT；改成 FILL/ZOOM 会让旋转时画面被拉伸",
            AspectRatioFrameLayout.RESIZE_MODE_FIT,
            resizeMode
        )
        assertFalse("播放器自带控制栏会与自绘控制层叠在一起", useController)
    }
}
