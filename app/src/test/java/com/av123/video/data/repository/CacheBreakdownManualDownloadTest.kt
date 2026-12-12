package com.av123.video.data.repository

import com.av123.video.data.model.Video
import com.av123.video.data.model.WatchRecord
import com.av123.video.data.playback.CachedVideoMedia
import com.av123.video.data.playback.KIND_DOWNLOAD
import com.av123.video.data.playback.SegmentCacheState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 手动下载占用独立统计：不计入自动缓存总额、不可被一键清理/清理已看完触及 */
class CacheBreakdownManualDownloadTest {

    @Test
    fun `manual download bytes are excluded from auto cache total`() {
        val breakdown = CacheBreakdown(
            mediaBytes = 100L,
            mediaCount = 1,
            imageBytes = 20L,
            imageCount = 1,
            pageStats = PageCacheStats(
                feedBytes = 5L,
                feedCount = 1,
                listBytes = 0L,
                listCount = 0,
                detailBytes = 0L,
                detailCount = 0
            ),
            webViewBytes = 3L,
            tempBytes = 2L,
            mediaClearable = true,
            offlineBytes = 1_000L,
            offlineCount = 2,
            manualDownloadBytes = 1_000L,
            manualDownloadCount = 2
        )

        // 自动缓存总额只含 media/image/page/other
        assertEquals(130L, breakdown.totalBytes)
        assertEquals(1_000L, breakdown.bytesOf(CacheKind.DOWNLOADS))
        assertEquals(2, breakdown.countOf(CacheKind.DOWNLOADS))
        assertFalse(breakdown.clearableOf(CacheKind.DOWNLOADS))
        assertFalse(CacheKind.DOWNLOADS in CacheKind.clearableKinds)
        // 媒体上限裁剪只看 mediaBytes，不会影响 manualDownloadBytes
        assertEquals(breakdown.mediaBytes, breakdown.bytesOf(CacheKind.MEDIA))
    }

    @Test
    fun `completed clear filter skips manual download even when watched to end`() {
        val download = CachedVideoMedia(
            videoId = "download_done",
            title = "download_done",
            code = "",
            coverUrl = "",
            bytes = 200L,
            autoBytes = 200L,
            offlineBytes = 0L,
            segmentCount = 2,
            totalSegments = 2,
            coverageFraction = 1f,
            coverageSlots = List(2) { SegmentCacheState.AUTO_CACHED },
            isPinned = false,
            hasOfflineManifest = false,
            lastCachedAt = 1_000L,
            watchedPositionMs = 595_000L,
            watchedDurationMs = 600_000L,
            kind = KIND_DOWNLOAD
        )
        val auto = download.copy(videoId = "auto_done", kind = "cache")

        val records = listOf(
            WatchRecord(
                video = Video(id = "download_done", title = "download_done", category = ""),
                positionMs = 595_000L,
                durationMs = 600_000L,
                watchedAt = 1_000L
            ),
            WatchRecord(
                video = Video(id = "auto_done", title = "auto_done", category = ""),
                positionMs = 595_000L,
                durationMs = 600_000L,
                watchedAt = 1_000L
            )
        )

        val clearable = selectCompletedClearableVideos(
            items = listOf(download, auto),
            records = records
        )
        assertEquals(listOf("auto_done"), clearable.map { it.videoId })
        assertTrue(clearable.none { it.isManualDownload })
    }
}
