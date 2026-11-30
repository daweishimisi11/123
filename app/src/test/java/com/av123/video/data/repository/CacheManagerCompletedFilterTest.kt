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
            cachedItem(videoId = "done_exact_end", autoBytes = 220L),
            cachedItem(videoId = "done_pinned", autoBytes = 0L, offlineBytes = 300L, isPinned = true),
            cachedItem(videoId = "done_active", autoBytes = 250L),
            cachedItem(videoId = "remaining_10s", autoBytes = 180L),
            cachedItem(videoId = "ninety_percent_still_left", autoBytes = 160L),
            cachedItem(videoId = "half_watched", autoBytes = 150L),
            cachedItem(videoId = "not_watched", autoBytes = 100L),
            cachedItem(videoId = "short_unwatched", autoBytes = 120L),
            // 同一影片多选集：第 1 集看完（分集进度已记），第 2 集未看完（仅当前历史停在第 2 集）
            cachedItem(
                videoId = "multi_ep",
                episodeIndex = 0,
                autoBytes = 210L,
                watchedPositionMs = 595_000L,
                watchedDurationMs = 600_000L
            ),
            cachedItem(
                videoId = "multi_ep",
                episodeIndex = 1,
                autoBytes = 230L,
                watchedPositionMs = 120_000L,
                watchedDurationMs = 600_000L
            ),
            // 若仅有历史记录且停在第 2 集已看完，第 1 集没有单独进度时也不得误清第 1 集
            cachedItem(videoId = "multi_history_only", episodeIndex = 0, autoBytes = 190L),
            cachedItem(videoId = "multi_history_only", episodeIndex = 1, autoBytes = 195L),
            cachedItem(videoId = "", autoBytes = 400L)
        )
        val records = listOf(
            watchRecord("done_auto", positionMs = 591_000L, durationMs = 600_000L),
            watchRecord("done_exact_end", positionMs = 600_000L, durationMs = 600_000L),
            watchRecord("done_pinned", positionMs = 600_000L, durationMs = 600_000L),
            watchRecord("done_active", positionMs = 595_000L, durationMs = 600_000L),
            watchRecord("remaining_10s", positionMs = 590_000L, durationMs = 600_000L),
            watchRecord("ninety_percent_still_left", positionMs = 550_000L, durationMs = 600_000L),
            watchRecord("half_watched", positionMs = 300_000L, durationMs = 600_000L),
            watchRecord("short_unwatched", positionMs = 0L, durationMs = 5_000L),
            watchRecord("multi_ep", positionMs = 120_000L, durationMs = 600_000L, episodeIndex = 1),
            watchRecord("multi_history_only", positionMs = 596_000L, durationMs = 600_000L, episodeIndex = 1)
        )

        val clearable = selectCompletedClearableVideos(
            items = videos,
            records = records,
            isVideoActive = { it == "done_active" }
        )
        assertEquals(
            listOf("done_auto#0", "done_exact_end#0", "multi_ep#0", "multi_history_only#1"),
            clearable.map { "${it.videoId}#${it.episodeIndex}" }
        )
    }

    @Test
    fun `cache budget presets strictly ascend from 512MB to 8GB`() {
        val sizes = CacheBudgetPreset.entries.map { it.bytes }
        assertEquals(listOf(512L, 1024L, 2048L, 4096L, 8192L).map { it * 1024L * 1024L }, sizes)
    }

    private fun cachedItem(
        videoId: String,
        episodeIndex: Int = 0,
        autoBytes: Long,
        offlineBytes: Long = 0L,
        isPinned: Boolean = false,
        watchedPositionMs: Long = 0L,
        watchedDurationMs: Long = 0L
    ) = CachedVideoMedia(
        videoId = videoId,
        episodeIndex = episodeIndex,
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
        lastCachedAt = 1_000L,
        watchedPositionMs = watchedPositionMs,
        watchedDurationMs = watchedDurationMs
    )

    private fun watchRecord(
        videoId: String,
        positionMs: Long,
        durationMs: Long,
        episodeIndex: Int = 0
    ) = WatchRecord(
        video = Video(id = videoId, title = videoId, category = ""),
        positionMs = positionMs,
        durationMs = durationMs,
        watchedAt = 1_000L,
        episodeIndex = episodeIndex
    )
}
