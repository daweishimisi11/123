package com.av123.video.data.repository

import com.av123.video.data.db.PageCacheDao
import com.av123.video.data.db.PageCacheEntity
import com.av123.video.data.db.PageCacheStatRow
import com.av123.video.data.model.Video
import com.av123.video.data.model.WatchRecord
import com.av123.video.data.playback.CachedVideoMedia
import com.av123.video.data.playback.SegmentCacheState
import com.av123.video.data.playback.selectLruItemsToEvict
import com.av123.video.data.prefs.DEFAULT_IMAGE_CACHE_BYTES
import com.av123.video.data.prefs.DEFAULT_MEDIA_CACHE_BYTES
import com.av123.video.data.prefs.DEFAULT_PAGE_CACHE_ENTRIES
import com.av123.video.data.prefs.MAX_PAGE_CACHE_ENTRIES
import com.av123.video.data.prefs.MIN_PAGE_CACHE_ENTRIES
import kotlinx.coroutines.runBlocking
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
    fun `category cache limits default to 1GB media, 256MB image, and 300 page entries`() {
        val defaults = CategoryCacheLimits()
        assertEquals(DEFAULT_MEDIA_CACHE_BYTES, defaults.mediaLimitBytes)
        assertEquals(DEFAULT_IMAGE_CACHE_BYTES, defaults.imageLimitBytes)
        assertEquals(DEFAULT_PAGE_CACHE_ENTRIES, defaults.pageMaxEntries)
    }

    @Test
    fun `applyPageLimitOnStore clamps limit, updates store maxEntries, and evicts oldest records`() =
        runBlocking {
            val entries = linkedMapOf(
                "feed" to PageCacheEntity("feed", "{}", 10L),
                "cat:a" to PageCacheEntity("cat:a", "{}", 20L),
                "det:1" to PageCacheEntity("det:1", "{}", 30L)
            )
            repeat(22) { idx ->
                val key = "det:extra$idx"
                entries[key] = PageCacheEntity(key, "{}", 100L + idx)
            }
            val dao = object : PageCacheDao {
                override suspend fun getAll() = entries.values.toList()
                override suspend fun stats() = entries.values.map {
                    PageCacheStatRow(it.cacheKey, it.payloadJson.length.toLong())
                }
                override suspend fun getAllForHydration() = emptyList<PageCacheEntity>()
                override suspend fun detailKeysBeyond(keep: Int) = emptyList<String>()
                override suspend fun allKeysBeyond(keep: Int) = entries.values
                    .sortedByDescending { it.cachedAt }
                    .drop(keep)
                    .map { it.cacheKey }
                override suspend fun deleteByKeysChunk(cacheKeys: List<String>) {
                    cacheKeys.forEach { entries.remove(it) }
                }
                override suspend fun totalBytes() = 0L
                override suspend fun get(cacheKey: String) = entries[cacheKey]
                override suspend fun upsert(entity: PageCacheEntity) {
                    entries[entity.cacheKey] = entity
                }
                override suspend fun delete(cacheKey: String) {
                    entries.remove(cacheKey)
                }
                override suspend fun clear() {
                    entries.clear()
                }
            }
            val store = PageCacheStore(dao)

            val appliedMin = CacheManager.applyPageLimitOnStore(store, 5)
            assertEquals(MIN_PAGE_CACHE_ENTRIES, appliedMin.maxEntries)
            assertEquals(MIN_PAGE_CACHE_ENTRIES, store.maxEntries)
            assertEquals(5, appliedMin.evictedCount)
            assertEquals(MIN_PAGE_CACHE_ENTRIES, entries.size)

            val appliedMax = CacheManager.applyPageLimitOnStore(store, 99_999)
            assertEquals(MAX_PAGE_CACHE_ENTRIES, appliedMax.maxEntries)
            assertEquals(0, appliedMax.evictedCount)
        }

    @Test
    fun `selectLruItemsToEvict removes oldest touched items until within maxBytes`() {
        data class FakeSpan(val id: String, val length: Long, val lastTouch: Long)
        val spans = listOf(
            FakeSpan("new", 40L, 300L),
            FakeSpan("oldest", 30L, 100L),
            FakeSpan("middle", 50L, 200L)
        )

        val evicted = selectLruItemsToEvict(
            items = spans,
            currentBytes = 120L,
            maxBytes = 50L,
            lengthOf = { it.length },
            lastTouchOf = { it.lastTouch }
        )

        assertEquals(listOf("oldest", "middle"), evicted.map { it.id })
        assertEquals(
            emptyList<FakeSpan>(),
            selectLruItemsToEvict(spans, 50L, 50L, { it.length }, { it.lastTouch })
        )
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
