package com.av123.video.ui.screens.detail

import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import com.av123.video.data.playback.EpisodeCoverageInfo
import com.av123.video.data.playback.OfflineDownloadMode
import com.av123.video.data.playback.OfflineDownloadStatus
import com.av123.video.data.playback.OfflineDownloadTask
import com.av123.video.data.playback.SegmentCacheState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailPlaybackPolicyTest {

    @Test
    fun `resolveDetailPlayAction queues play while resolving and starts when ready`() {
        assertEquals(
            DetailPlayClickAction.QUEUE_PENDING,
            resolveDetailPlayAction(hasPlayback = false, resolveFailed = false)
        )
        assertEquals(
            DetailPlayClickAction.RETRY_RESOLVE,
            resolveDetailPlayAction(hasPlayback = false, resolveFailed = true)
        )
        assertEquals(
            DetailPlayClickAction.START_NOW,
            resolveDetailPlayAction(hasPlayback = true, resolveFailed = false)
        )
    }

    @Test
    fun `detailHeaderTitle falls back from infoRows to code to title`() {
        val withInfoCode = Video(
            id = "1",
            title = "影片标题",
            category = "",
            code = "FALLBACK-01",
            infoRows = listOf(VideoInfoRow(label = "代码", value = "INFO-99"))
        )
        assertEquals("INFO-99", withInfoCode.detailHeaderTitle())

        val withFieldCode = Video(
            id = "2",
            title = "影片标题",
            category = "",
            code = "FIELD-02"
        )
        assertEquals("FIELD-02", withFieldCode.detailHeaderTitle())

        val titleOnly = Video(
            id = "3",
            title = "无番号自制视频标题",
            category = ""
        )
        assertEquals("无番号自制视频标题", titleOnly.detailHeaderTitle())
    }

    @Test
    fun `resolveDetailTextMetrics keeps portrait code and title compact just above 14sp synopsis`() {
        val narrow = resolveDetailTextMetrics(screenWidthDp = 360, isPortrait = true)
        val standard = resolveDetailTextMetrics(screenWidthDp = 412, isPortrait = true)
        val tablet = resolveDetailTextMetrics(screenWidthDp = 900, isPortrait = false)

        assertTrue(narrow.headerCodeFontSp in 14.5f..16f)
        assertTrue(narrow.videoTitleFontSp in 15f..16.5f)
        assertEquals(2, narrow.headerMaxLines)

        assertTrue(standard.headerCodeFontSp in 15f..16.5f)
        assertTrue(standard.videoTitleFontSp in 15.5f..17f)
        assertTrue(standard.topBarHeightDp < tablet.topBarHeightDp)
        assertTrue(standard.videoTitleFontSp <= tablet.videoTitleFontSp)
    }

    @Test
    fun `isCodeInfoRowLabel matches simplified, traditional, and english labels`() {
        assertTrue(isCodeInfoRowLabel("代码"))
        assertTrue(isCodeInfoRowLabel("代碼"))
        assertTrue(isCodeInfoRowLabel("Code"))
        assertTrue(isCodeInfoRowLabel("VIDEO CODE"))
    }

    @Test
    fun `resolveDetailOfflineUiState differentiates active, failed, partial, and completed offline states`() {
        val emptyCoverage = EpisodeCoverageInfo()
        assertEquals(
            DetailOfflineUiState.NOT_STARTED,
            resolveDetailOfflineUiState(emptyCoverage, isPinned = false, offlineTask = null)
        )

        val downloadingTask = OfflineDownloadTask(
            taskKey = "v#0",
            videoId = "v",
            episodeIndex = 0,
            title = "t",
            mode = OfflineDownloadMode.FULL_EPISODE,
            status = OfflineDownloadStatus.DOWNLOADING
        )
        assertEquals(
            DetailOfflineUiState.DOWNLOADING,
            resolveDetailOfflineUiState(emptyCoverage, isPinned = true, offlineTask = downloadingTask)
        )
        assertEquals(
            DetailOfflineUiState.PAUSED,
            resolveDetailOfflineUiState(
                emptyCoverage,
                isPinned = true,
                offlineTask = downloadingTask.copy(status = OfflineDownloadStatus.PAUSED)
            )
        )
        assertEquals(
            DetailOfflineUiState.FAILED,
            resolveDetailOfflineUiState(
                emptyCoverage,
                isPinned = true,
                offlineTask = downloadingTask.copy(status = OfflineDownloadStatus.FAILED)
            )
        )

        val partialCoverage = EpisodeCoverageInfo(
            totalSegments = 10,
            cachedSegments = 4,
            slots = List(4) { SegmentCacheState.OFFLINE_PINNED } + List(6) { SegmentCacheState.UNCACHED },
            isPinned = true
        )
        assertEquals(
            DetailOfflineUiState.PARTIAL_OFFLINE,
            resolveDetailOfflineUiState(
                partialCoverage,
                isPinned = true,
                offlineTask = downloadingTask.copy(
                    mode = OfflineDownloadMode.TIME_RANGE,
                    status = OfflineDownloadStatus.COMPLETED
                )
            )
        )

        val fullOfflineCoverage = EpisodeCoverageInfo(
            totalSegments = 10,
            cachedSegments = 10,
            slots = List(10) { SegmentCacheState.OFFLINE_PINNED },
            isPinned = true
        )
        assertEquals(
            DetailOfflineUiState.COMPLETED_FULL,
            resolveDetailOfflineUiState(fullOfflineCoverage, isPinned = true, offlineTask = null)
        )
    }
}
