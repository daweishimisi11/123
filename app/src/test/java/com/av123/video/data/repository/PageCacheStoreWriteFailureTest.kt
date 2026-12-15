package com.av123.video.data.repository

import com.av123.video.data.db.PageCacheDao
import com.av123.video.data.db.PageCacheEntity
import com.av123.video.data.db.PageCacheStatRow
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Video
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.source.VideoDataSource
import com.av123.video.data.source.VideoDetail
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** R6：页面缓存写入异常必须在 PageCacheStore 内收敛，不得逃逸导致进程崩溃 */
class PageCacheStoreWriteFailureTest {

    private class FailingPageCacheDao(
        var failUpsert: Throwable? = null,
        var failDelete: Throwable? = null,
        var failClear: Throwable? = null,
        var failDetailKeysBeyond: Throwable? = null,
        var failAllKeysBeyond: Throwable? = null,
        var failDeleteByKeysChunk: Throwable? = null
    ) : PageCacheDao {
        val entries = linkedMapOf<String, PageCacheEntity>()

        override suspend fun getAll(): List<PageCacheEntity> = entries.values.toList()

        override suspend fun getAllForHydration(): List<PageCacheEntity> = emptyList()

        override suspend fun detailKeysBeyond(keep: Int): List<String> {
            failDetailKeysBeyond?.let { throw it }
            return entries.values
                .filter { PageCacheStore.isDetailKey(it.cacheKey) }
                .sortedByDescending { it.cachedAt }
                .drop(keep)
                .map { it.cacheKey }
        }

        override suspend fun allKeysBeyond(keep: Int): List<String> {
            failAllKeysBeyond?.let { throw it }
            return entries.values
                .sortedByDescending { it.cachedAt }
                .drop(keep)
                .map { it.cacheKey }
        }

        override suspend fun deleteByKeysChunk(cacheKeys: List<String>) {
            failDeleteByKeysChunk?.let { throw it }
            cacheKeys.forEach { entries.remove(it) }
        }

        override suspend fun totalBytes(): Long = 0L

        override suspend fun stats(): List<PageCacheStatRow> = emptyList()

        override suspend fun get(cacheKey: String): PageCacheEntity? = entries[cacheKey]

        override suspend fun upsert(entity: PageCacheEntity) {
            failUpsert?.let { throw it }
            entries[entity.cacheKey] = entity
        }

        override suspend fun delete(cacheKey: String) {
            failDelete?.let { throw it }
            entries.remove(cacheKey)
        }

        override suspend fun clear() {
            failClear?.let { throw it }
            entries.clear()
        }
    }

    private fun sampleFeed() = HomeFeed(
        categories = emptyList(),
        featured = emptyList(),
        hot = emptyList(),
        latest = emptyList(),
        byCategory = emptyMap()
    )

    private fun samplePage() = CategoryPage(videos = listOf(Video(id = "v1", title = "标题", category = "")))

    @Test
    fun putFeed_upsertThrows_doesNotEscape() = runBlocking {
        val dao = FailingPageCacheDao(failUpsert = IllegalStateException("disk full"))
        val store = PageCacheStore(dao)

        store.putFeed(sampleFeed())

        assertTrue(dao.entries.isEmpty())
    }

    @Test
    fun putList_upsertThrows_doesNotEscape() = runBlocking {
        val dao = FailingPageCacheDao(failUpsert = RuntimeException("SQLiteFull"))
        val store = PageCacheStore(dao)

        store.putList(PageCacheStore.categoryKey("uncensored"), "无码", samplePage())

        assertTrue(dao.entries.isEmpty())
    }

    @Test
    fun putList_emptyPageDeleteThrows_doesNotEscape() = runBlocking {
        val dao = FailingPageCacheDao(failDelete = RuntimeException("SQLiteFull"))
        val store = PageCacheStore(dao)

        store.putList(PageCacheStore.categoryKey("featured"), null, CategoryPage(videos = emptyList()))

        assertTrue(dao.entries.isEmpty())
    }

    @Test
    fun putDetail_upsertThrows_doesNotEscape() = runBlocking {
        val dao = FailingPageCacheDao(failUpsert = RuntimeException("disk full"))
        val store = PageCacheStore(dao)

        store.putDetail(
            videoId = "v1",
            video = Video(id = "v1", title = "标题", category = ""),
            related = emptyList()
        )

        assertTrue(dao.entries.isEmpty())
    }

    @Test
    fun pruneDetailCache_daoThrows_doesNotEscape() = runBlocking {
        val dao = FailingPageCacheDao(failDetailKeysBeyond = RuntimeException("query failed"))
        val store = PageCacheStore(dao)

        store.pruneDetailCache(1)

        dao.failDetailKeysBeyond = null
        dao.failDeleteByKeysChunk = IllegalStateException("delete failed")
        dao.entries[PageCacheStore.detailKey("v1")] = PageCacheEntity(PageCacheStore.detailKey("v1"), "{}", 1L)
        dao.entries[PageCacheStore.detailKey("v2")] = PageCacheEntity(PageCacheStore.detailKey("v2"), "{}", 2L)

        store.pruneDetailCache(1)
    }

    @Test
    fun pruneToLimit_daoThrows_returnsZeroAndDoesNotEscape() = runBlocking {
        val dao = FailingPageCacheDao(failAllKeysBeyond = RuntimeException("query failed"))
        val store = PageCacheStore(dao)

        assertEquals(0, store.pruneToLimit(1))

        dao.failAllKeysBeyond = null
        dao.failDeleteByKeysChunk = IllegalStateException("delete failed")
        dao.entries[PageCacheStore.feedKey()] = PageCacheEntity(PageCacheStore.feedKey(), "{}", 1L)
        dao.entries[PageCacheStore.detailKey("v1")] = PageCacheEntity(PageCacheStore.detailKey("v1"), "{}", 2L)

        assertEquals(0, store.pruneToLimit(1))
    }

    @Test
    fun clearAll_daoThrows_doesNotEscape() = runBlocking {
        val dao = FailingPageCacheDao(failClear = RuntimeException("disk full"))
        val store = PageCacheStore(dao)

        store.clearAll()
    }

    @Test
    fun putFeed_cancellationPropagates() {
        val dao = FailingPageCacheDao(failUpsert = CancellationException("cancelled"))
        val store = PageCacheStore(dao)

        assertThrows(CancellationException::class.java) {
            runBlocking { store.putFeed(sampleFeed()) }
        }
    }

    @Test
    fun putList_cancellationPropagates() {
        val dao = FailingPageCacheDao(failDelete = CancellationException("cancelled"))
        val store = PageCacheStore(dao)

        assertThrows(CancellationException::class.java) {
            runBlocking {
                store.putList(
                    PageCacheStore.categoryKey("featured"),
                    null,
                    CategoryPage(videos = emptyList())
                )
            }
        }
    }

    @Test
    fun putDetail_cancellationPropagates() {
        val dao = FailingPageCacheDao(failUpsert = CancellationException("cancelled"))
        val store = PageCacheStore(dao)

        assertThrows(CancellationException::class.java) {
            runBlocking {
                store.putDetail(
                    videoId = "v1",
                    video = Video(id = "v1", title = "标题", category = ""),
                    related = emptyList()
                )
            }
        }
    }

    @Test
    fun pruneAndClear_cancellationPropagates() {
        val dao = FailingPageCacheDao(
            failAllKeysBeyond = CancellationException("cancelled"),
            failDetailKeysBeyond = CancellationException("cancelled")
        )
        val store = PageCacheStore(dao)

        assertThrows(CancellationException::class.java) {
            runBlocking { store.pruneToLimit(1) }
        }
        assertThrows(CancellationException::class.java) {
            runBlocking { store.pruneDetailCache(1) }
        }

        dao.failAllKeysBeyond = null
        dao.failDetailKeysBeyond = null
        dao.failClear = CancellationException("cancelled")
        assertThrows(CancellationException::class.java) {
            runBlocking { store.clearAll() }
        }
    }

    @Test
    fun getVideo_withFailingCacheWrite_stillReturnsSuccess() = runBlocking {
        val dao = FailingPageCacheDao(failUpsert = RuntimeException("disk full"))
        val dataSource = object : VideoDataSource {
            override suspend fun fetchVideoDetail(reference: Video): VideoDetail = VideoDetail(
                video = Video(id = reference.id, title = "网络详情", category = ""),
                relatedStatic = emptyList()
            )

            override suspend fun fetchHomeFeed(): HomeFeed = throw RuntimeException("no feed in test")

            override suspend fun fetchByCategory(category: String, page: Int): CategoryPage =
                throw NotImplementedError()

            override suspend fun fetchByPath(
                path: String,
                label: String,
                page: Int,
                params: Map<String, String>
            ): CategoryPage = throw NotImplementedError()

            override suspend fun search(keyword: String, page: Int): CategoryPage =
                throw NotImplementedError()

            override suspend fun parseRelatedFromRenderedHtml(
                html: String,
                baseUrlHint: String
            ): List<Video> = throw NotImplementedError()
        }
        val repository = VideoRepository(
            dataSource = dataSource,
            scope = CoroutineScope(Dispatchers.Unconfined),
            errorReporter = ErrorReporter(),
            pageCacheStore = PageCacheStore(dao)
        )

        val result = repository.getVideo("v1")

        assertTrue(result is DetailResult.Success)
        assertEquals("网络详情", (result as DetailResult.Success).video.title)
    }
}
