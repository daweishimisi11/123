package com.av123.video.ui.screens.detail

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 顶栏必须跟着页面一起参与窗口旋转，而不是在旋转前先消失再让正文跳上去。
 *
 * 这里挂载生产实现 [DetailTopBarSlot]：紧凑屏只在「播放区铺满」落地的那一帧让位，
 * 请求全屏到窗口真正转成横屏之间，顶栏始终占着原来的位置（正文不上移）。
 * 展开屏没有方向切换，仍走 Scaffold 的收放动画。
 */
@RunWith(AndroidJUnit4::class)
class RotationTopBarFadeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun compactTopBarKeepsItsPlaceUntilFullscreenLayoutLands() {
        var chromeHidden by mutableStateOf(false)
        composeRule.setContent {
            Column {
                DetailTopBarSlot(isExpandedScreen = false, chromeHidden = chromeHidden) {
                    Box(
                        modifier = Modifier
                            .testTag(TAG_TOP_BAR)
                            .fillMaxWidth()
                            .height(56.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .testTag(TAG_BODY)
                        .fillMaxWidth()
                        .height(120.dp)
                )
            }
        }
        composeRule.onNodeWithTag(TAG_TOP_BAR).assertExists()
        val bodyTopBefore = composeRule.onNodeWithTag(TAG_BODY)
            .fetchSemanticsNode().boundsInRoot.top

        // 旋转进行中：窗口仍是竖屏，顶栏不能提前让位，正文位置也不能变
        composeRule.runOnIdle { chromeHidden = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(TAG_TOP_BAR).assertExists()
        val bodyTopDuring = composeRule.onNodeWithTag(TAG_BODY)
            .fetchSemanticsNode().boundsInRoot.top
        assertEquals(bodyTopBefore, bodyTopDuring, 0.5f)

        // 窗口落地横屏：顶栏随全屏布局整体让位
        composeRule.runOnIdle { chromeHidden = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(TAG_TOP_BAR).assertDoesNotExist()
        val bodyTopAfter = composeRule.onNodeWithTag(TAG_BODY)
            .fetchSemanticsNode().boundsInRoot.top
        assertTrue("body must move up once the top bar gives way", bodyTopAfter < bodyTopDuring)
    }

    @Test
    fun expandedScreenTopBarStillFadesOut() {
        composeRule.mainClock.autoAdvance = false
        var chromeHidden by mutableStateOf(false)
        composeRule.setContent {
            DetailTopBarSlot(isExpandedScreen = true, chromeHidden = chromeHidden) {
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

        composeRule.runOnIdle { chromeHidden = true }
        composeRule.mainClock.advanceTimeBy(Motion.OVERLAY_MS / 2L)
        // 半程仍在淡出：不是瞬时消失
        composeRule.onNodeWithTag(TAG_TOP_BAR).assertExists()

        composeRule.mainClock.advanceTimeBy(Motion.OVERLAY_MS.toLong())
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag(TAG_TOP_BAR).assertDoesNotExist()
    }

    private companion object {
        const val TAG_TOP_BAR = "rotation-top-bar"
        const val TAG_BODY = "rotation-body"
    }
}
