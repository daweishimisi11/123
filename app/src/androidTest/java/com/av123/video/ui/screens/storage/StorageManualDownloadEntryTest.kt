package com.av123.video.ui.screens.storage

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.data.playback.CachedVideoMedia
import com.av123.video.data.playback.KIND_DOWNLOAD
import com.av123.video.data.playback.SegmentCacheState
import com.av123.video.data.repository.CacheBreakdown
import com.av123.video.data.repository.CacheKind
import com.av123.video.data.repository.PageCacheStats
import com.av123.video.ui.screens.downloads.DownloadsPagerContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 存储页「手动下载」独立入口：统计可见、可跳转、且不出现在可清理分类中 */
@RunWith(AndroidJUnit4::class)
class StorageManualDownloadEntryTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun storageEntryCardShowsCountBytesAndNavigates() {
        val breakdown = CacheBreakdown(
            mediaBytes = 100L,
            mediaCount = 1,
            imageBytes = 0L,
            imageCount = 0,
            pageStats = PageCacheStats(0L, 0, 0L, 0, 0L, 0),
            webViewBytes = 0L,
            tempBytes = 0L,
            mediaClearable = true,
            manualDownloadBytes = 2_048L,
            manualDownloadCount = 1
        )
        var clicked = 0
        composeRule.setContent {
            MaterialTheme {
                ManualDownloadEntryCard(breakdown = breakdown, onClick = { clicked++ })
            }
        }

        composeRule.onNodeWithText(MANUAL_DOWNLOAD_TITLE).assertIsDisplayed()
        composeRule.onNodeWithText("2.0 KB").assertIsDisplayed()
        composeRule.onNodeWithText(MANUAL_DOWNLOAD_TITLE).performClick()
        assertEquals(1, clicked)
    }

    @Test
    fun downloadKindHasDedicatedCopyAndIsNeverClearable() {
        // ComposeTestRule 一个用例只能 setContent 一次，两个断言共用同一棵 UI 树。
        composeRule.setContent {
            MaterialTheme {
                Column {
                    Text(CacheKind.DOWNLOADS.title())
                    Text(
                        CacheBreakdown(
                            mediaBytes = 0L,
                            mediaCount = 0,
                            imageBytes = 0L,
                            imageCount = 0,
                            pageStats = PageCacheStats(0L, 0, 0L, 0, 0L, 0),
                            webViewBytes = 0L,
                            tempBytes = 0L,
                            mediaClearable = true,
                            manualDownloadBytes = 1L
                        ).clearableOf(CacheKind.DOWNLOADS).toString()
                    )
                }
            }
        }
        composeRule.onNodeWithText("手动下载").assertIsDisplayed()
        assertFalse(CacheKind.DOWNLOADS in CacheKind.clearableKinds)
        composeRule.onNodeWithText("false").assertIsDisplayed()
    }

    @Test
    fun completedTabShowsManualDownloadWithoutUnpinAction() {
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
        // 手动下载不能被解除锁定迁回自动池
        composeRule.onNodeWithContentDescription("锁定缓存不被顶掉").assertDoesNotExist()
    }
}
