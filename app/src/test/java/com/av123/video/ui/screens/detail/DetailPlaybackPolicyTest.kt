package com.av123.video.ui.screens.detail

import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import com.av123.video.data.playback.DISK_CACHE_THRESHOLD_MS
import com.av123.video.data.playback.EpisodeCoverageInfo
import com.av123.video.data.playback.OfflineDownloadMode
import com.av123.video.data.playback.OfflineDownloadStatus
import com.av123.video.data.playback.OfflineDownloadTask
import com.av123.video.data.playback.SegmentCacheState
import com.av123.video.data.playback.WatchThresholdTracker
import com.av123.video.data.source.LTXJAV_SITE_ID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailPlaybackPolicyTest {

    @Test
    fun `detailStandardCodeForCopy strips L U and uncensored suffixes and returns uppercase standard code`() {
        val ltxVideo = Video(
            id = "abc-123",
            title = "ABC-123-L Title",
            category = "",
            code = "abc-123-L",
            infoRows = listOf(VideoInfoRow(label = "代码", value = "abc-123-L"))
        )
        assertEquals("ABC-123", ltxVideo.detailStandardCodeForCopy())

        val uncensoredVideo = Video(
            id = "ipx-589-uncensored-leaked",
            title = "IPX-589-U Title",
            category = "",
            code = "ipx-589-U",
            infoRows = listOf(VideoInfoRow(label = "Code", value = "ipx-589-uncensored-leaked"))
        )
        assertEquals("IPX-589", uncensoredVideo.detailStandardCodeForCopy())

        val fallbackTitleVideo = Video(
            id = "misc",
            title = "Plain Title Only",
            category = ""
        )
        assertEquals("Plain Title Only", fallbackTitleVideo.detailStandardCodeForCopy())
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

    @Test
    fun `WatchThresholdTracker defers disk cache commit while memory-only mode is enabled`() {
        val tracker = WatchThresholdTracker()
        val atThreshold = tracker.onElapsed(DISK_CACHE_THRESHOLD_MS, allowDiskCommit = false)
        assertTrue(atThreshold.shouldCommitHistory)
        assertFalse(atThreshold.shouldCommitDiskCache)
        assertFalse(tracker.diskCacheCommitted)

        // 关闭「仅内存缓存」后下一次播放增量立即触发落盘提交
        val afterDisable = tracker.onElapsed(1_000L, allowDiskCommit = true)
        assertTrue(afterDisable.shouldCommitDiskCache)
        assertTrue(tracker.diskCacheCommitted)
    }

    @Test
    fun `cachedPlaybackTimeoutMs shortens 123 timeout below other sites`() {
        assertEquals(2_500L, cachedPlaybackTimeoutMs(DEFAULT_SITE_ID))
        assertEquals(3_000L, cachedPlaybackTimeoutMs(LTXJAV_SITE_ID))
    }
}
