package com.av123.video.ui.screens.detail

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
 *
 * 这里直接挂载生产实现 [DetailTopBarHost]，而不是把 `AnimatedVisibility` 的参数在测试里抄一遍
 * ——抄一遍只能证明「Compose 的 AnimatedVisibility 会按给定时长移除节点」，
 * 生产的进出场动效被改坏时测试不会失败。
 *
 * 断言的不变量是：`DetailScreen` 的旋转门控在 `CHROME_FADE_MS`（== [Motion.OVERLAY_MS]）
 * 之后才请求横屏方向，因此顶栏的退出动画必须在此之前结束；同时它不能是瞬时的
 * （半程时节点仍应存在），否则就退化成"直接消失"，与设计不符。
 */
@RunWith(AndroidJUnit4::class)
class RotationTopBarFadeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun compactScreenTopBarFinishesFadeOutBeforeOrientationRequest() {
        assertFadeOutWithinChromeWindow(isExpandedScreen = false)
    }

    @Test
    fun expandedScreenTopBarFinishesFadeOutBeforeOrientationRequest() {
        assertFadeOutWithinChromeWindow(isExpandedScreen = true)
    }

    private fun assertFadeOutWithinChromeWindow(isExpandedScreen: Boolean) {
        composeRule.mainClock.autoAdvance = false
        var visible by mutableStateOf(true)
        composeRule.setContent {
            DetailTopBarHost(visible = visible, isExpandedScreen = isExpandedScreen) {
                Box(
                    modifier = Modifier
                        .testTag(TAG_TOP_BAR)
                        .fillMaxWidth()
                        .height(56.dp)
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(Motion.OVERLAY_MS.toLong() + 64L)
        composeRule.onNodeWithTag(TAG_TOP_BAR).assertExists()

        composeRule.runOnIdle { visible = false }

        // 半程仍在淡出：证明不是瞬时消失（否则"旋转前淡出"就名存实亡）
        composeRule.mainClock.advanceTimeBy(Motion.OVERLAY_MS / 2L)
        composeRule.onNodeWithTag(TAG_TOP_BAR).assertExists()

        // 越过旋转门控的等待时长：此时 DetailScreen 已发出横屏请求，顶栏必须已经不在了
        composeRule.mainClock.advanceTimeBy(Motion.OVERLAY_MS / 2L + 16L)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag(TAG_TOP_BAR).assertDoesNotExist()
    }

    private companion object {
        const val TAG_TOP_BAR = "rotation-top-bar"
    }
}
