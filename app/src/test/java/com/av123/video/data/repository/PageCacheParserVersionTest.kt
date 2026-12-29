package com.av123.video.data.repository

import com.av123.video.data.db.AppJson
import com.av123.video.data.db.PageCacheDao
import com.av123.video.data.db.PageCacheEntity
import com.av123.video.data.db.PageCacheStatRow
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Video
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageCacheParserVersionTest {

    private class MemoryPageCacheDao : PageCacheDao {
        val entries = linkedMapOf<String, PageCacheEntity>()

        override suspend fun getAll(): List<PageCacheEntity> = entries.values.toList()
        override suspend fun getAllForHydration(): List<PageCacheEntity> =
            entries.values.filterNot { PageCacheStore.isDetailKey(it.cacheKey) }
        override suspend fun get(cacheKey: String): PageCacheEntity? = entries[cacheKey]
        override suspend fun upsert(entity: PageCacheEntity) { entries[entity.cacheKey] = entity }
        override suspend fun delete(cacheKey: String) { entries.remove(cacheKey) }
        override suspend fun deleteByKeys(cacheKeys: List<String>) { cacheKeys.forEach(entries::remove) }
        override suspend fun deleteByKeysChunk(cacheKeys: List<String>) { cacheKeys.forEach(entries::remove) }
        override suspend fun detailKeysBeyond(keep: Int): List<String> = emptyList()
        override suspend fun allKeysBeyond(keep: Int): List<String> = emptyList()
        override suspend fun totalBytes(): Long = 0L
        override suspend fun stats(): List<PageCacheStatRow> = emptyList()
        override suspend fun clear() { entries.clear() }
    }

    private fun sampleVideo(id: String = "v1") = Video(
        id = id,
        title = "Sample",
        category = "All"
    )

    private fun sampleFeed() = HomeFeed(
        categories = listOf("All"),
        featured = listOf(sampleVideo()),
        hot = emptyList(),
        latest = emptyList(),
        byCategory = emptyMap()
    )

    @Test
    fun feed_roundTripsWithCurrentParserVersion_andRejectsLegacyOrStale() = runBlocking {
        val dao = MemoryPageCacheDao()
        val store = PageCacheStore(dao)
        val feed = sampleFeed()
        val key = PageCacheStore.feedKey(feed.siteId)

        store.putFeed(feed)
        assertNotNull(store.getFeed(feed.siteId))
        assertEquals(1, store.getForHydration().size)

        // 旧版裸 HomeFeed JSON（无信封/无 parserVersion）
        dao.entries[key] = PageCacheEntity(
            cacheKey = key,
            payloadJson = AppJson.encodeToString(HomeFeed.serializer(), feed),
            cachedAt = 1L
        )
        assertNull(store.getFeed(feed.siteId))
        assertTrue(store.getForHydration().isEmpty())

        // 过期版本号信封
        dao.entries[key] = PageCacheEntity(
            cacheKey = key,
            payloadJson = AppJson.encodeToString(
                CachedFeedEnvelope.serializer(),
                CachedFeedEnvelope(parserVersion = CURRENT_PAGE_CACHE_PARSER_VERSION + 1, feed = feed)
            ),
            cachedAt = 2L
        )
        assertNull(store.getFeed(feed.siteId))
    }

    @Test
    fun list_roundTripsWithCurrentParserVersion_andRejectsLegacyOrStale() = runBlocking {
        val dao = MemoryPageCacheDao()
        val store = PageCacheStore(dao)
        val page = CategoryPage(videos = listOf(sampleVideo()))
        val key = PageCacheStore.channelKey("/models/", "guru")

        store.putList(key, "Models", page)
        assertNotNull(store.getList(key))
        assertEquals(1, store.getForHydration().size)

        // 旧版无 parserVersion（反序列化默认 0）
        dao.entries[key] = PageCacheEntity(
            cacheKey = key,
            payloadJson = AppJson.encodeToString(
                CachedListPage.serializer(),
                CachedListPage(label = "Models", page = page, parserVersion = 0)
            ),
            cachedAt = 1L
        )
        assertNull(store.getList(key))
        assertTrue(store.getForHydration().isEmpty())
    }

    @Test
    fun detail_roundTripsWithCurrentParserVersion_andRejectsLegacyOrStale() = runBlocking {
        val dao = MemoryPageCacheDao()
        val store = PageCacheStore(dao)
        val video = sampleVideo()
        val key = PageCacheStore.detailKey(video.id, video.siteId)

        store.putDetail(video.id, video, emptyList(), video.siteId)
        assertNotNull(store.getDetail(video.id, video.siteId))

        // 旧版无 parserVersion（反序列化默认 0）
        dao.entries[key] = PageCacheEntity(
            cacheKey = key,
            payloadJson = AppJson.encodeToString(
                CachedDetail.serializer(),
                CachedDetail(video = video, related = emptyList(), parserVersion = 0)
            ),
            cachedAt = 1L
        )
        assertNull(store.getDetail(video.id, video.siteId))
    }
}
