package com.av123.video.ui.screens.downloads

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.data.playback.CachedVideoMedia
import com.av123.video.data.playback.KIND_DOWNLOAD
import com.av123.video.data.playback.SegmentCacheState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DownloadsPagerTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun pager_syncsBidirectionallyBetweenTabsAndHorizontalSwipes() {
        composeRule.setContent {
            MaterialTheme {
                DownloadsPagerContent(
                    activeTasks = emptyList(),
                    offlineVideos = emptyList(),
                    initialPage = 0,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        composeRule.onNodeWithText("正在下载").assertIsSelected()
        composeRule.onNodeWithText("暂无进行中的下载").assertIsDisplayed()

        // 点击顶部「已离线」Tab 同步切到第 2 页
        composeRule.onNodeWithText("已离线").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("已离线").assertIsSelected()
        composeRule.onNodeWithText("暂无已离线视频").assertIsDisplayed()

        // 向右滑动手势同步切回第 1 页「正在下载」
        composeRule.onRoot().performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("正在下载").assertIsSelected()
        composeRule.onNodeWithText("暂无进行中的下载").assertIsDisplayed()

        // 向左滑动手势同步切到第 2 页「已离线」
        composeRule.onRoot().performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("已离线").assertIsSelected()
        composeRule.onNodeWithText("暂无已离线视频").assertIsDisplayed()
    }

    @Test
    fun completedTabShowsManualDownloadWithoutPinAction() {
        val item = CachedVideoMedia(
            videoId = "manual-video",
            title = "Manual Movie",
            code = "",
            coverUrl = "",
            bytes = 1_024L,
            autoBytes = 0L,
            offlineBytes = 1_024L,
            segmentCount = 1,
            totalSegments = 1,
            coverageFraction = 1f,
            coverageSlots = listOf(SegmentCacheState.OFFLINE_PINNED),
            isPinned = true,
            hasOfflineManifest = false,
            lastCachedAt = 1_000L,
            kind = KIND_DOWNLOAD
        )
        composeRule.setContent {
            MaterialTheme {
                DownloadsPagerContent(
                    activeTasks = emptyList(),
                    offlineVideos = listOf(item),
                    initialPage = 1
                )
            }
        }

        // 有离线影片时 Tab 文案带数量后缀（「已离线 (1)」），使用 substring 匹配。
        composeRule.onNodeWithText("已离线", substring = true).assertIsSelected()
        // 行标题实际渲染为「编号 · 标题」的组合文本，使用 substring 匹配影片名。
        composeRule.onNodeWithText("Manual Movie", substring = true).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("锁定缓存不被顶掉").assertDoesNotExist()
    }
}
