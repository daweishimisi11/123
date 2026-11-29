package com.av123.video.data.repository

import com.av123.video.data.model.Video
import com.av123.video.data.model.WatchRecord
import com.av123.video.data.playback.CachedVideoMedia
import com.av123.video.data.playback.SegmentCacheState
import com.av123.video.data.prefs.CacheBudgetPreset
import org.junit.Assert.assertEquals
import org.junit.Test

class CacheManagerCompletedFilterTest {

    @Test
    fun `selectCompletedClearableVideos skips pinned, active, unattributed, and unfinished items`() {
        val videos = listOf(
            cachedItem(videoId = "done_auto", autoBytes = 200L),
            cachedItem(videoId = "done_pinned", autoBytes = 0L, offlineBytes = 300L, isPinned = true),
            cachedItem(videoId = "done_active", autoBytes = 250L),
            cachedItem(videoId = "half_watched", autoBytes = 150L),
            cachedItem(videoId = "not_watched", autoBytes = 100L),
            cachedItem(videoId = "", autoBytes = 400L)
        )
        val records = listOf(
            watchRecord("done_auto", positionMs = 950L, durationMs = 1_000L),
            watchRecord("done_pinned", positionMs = 1_000L, durationMs = 1_000L),
            watchRecord("done_active", positionMs = 920L, durationMs = 1_000L),
            watchRecord("half_watched", positionMs = 500L, durationMs = 1_000L)
        )

        val clearable = selectCompletedClearableVideos(
            items = videos,
            records = records,
            isVideoActive = { it == "done_active" }
        )
        assertEquals(listOf("done_auto"), clearable.map { it.videoId })
    }

    @Test
    fun `cache budget presets strictly ascend from 512MB to 8GB`() {
        val sizes = CacheBudgetPreset.entries.map { it.bytes }
        assertEquals(listOf(512L, 1024L, 2048L, 4096L, 8192L).map { it * 1024L * 1024L }, sizes)
    }

    private fun cachedItem(
        videoId: String,
        autoBytes: Long,
        offlineBytes: Long = 0L,
        isPinned: Boolean = false
    ) = CachedVideoMedia(
        videoId = videoId,
        title = videoId.ifBlank { "unattributed" },
        code = "",
        coverUrl = "",
        bytes = autoBytes + offlineBytes,
        autoBytes = autoBytes,
        offlineBytes = offlineBytes,
        segmentCount = 2,
        totalSegments = 4,
        coverageFraction = 0.5f,
        coverageSlots = listOf(SegmentCacheState.AUTO_CACHED, SegmentCacheState.UNCACHED),
        isPinned = isPinned,
        hasOfflineManifest = false,
        lastCachedAt = 1_000L
    )

    private fun watchRecord(videoId: String, positionMs: Long, durationMs: Long) = WatchRecord(
        video = Video(id = videoId, title = videoId, category = ""),
        positionMs = positionMs,
        durationMs = durationMs,
        watchedAt = 1_000L
    )
}
