package com.av123.video.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.data.db.PageCacheEntity
import com.av123.video.data.db.VideoHubDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PageCacheStoreTest {

    private lateinit var database: VideoHubDatabase
    private lateinit var store: PageCacheStore

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(
            context,
            VideoHubDatabase::class.java
        ).build()
        store = PageCacheStore(database.pageCacheDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun hydrationExcludesDetailAndPruneKeepsNewest() = runBlocking {
        val dao = database.pageCacheDao()
        // 首页缓存必须携带当前 parserVersion 的信封，否则水合时按旧版本缓存丢弃
        dao.upsert(
            PageCacheEntity(
                PageCacheStore.FEED_KEY,
                """{"parserVersion":1,"feed":{"categories":[],"featured":[],"hot":[],"latest":[],"byCategory":{}}}""",
                1
            )
        )
        repeat(5) { i ->
            val key = PageCacheStore.detailKey("v$i")
            dao.upsert(PageCacheEntity(key, "{}", i.toLong()))
        }

        val hydrated = store.getForHydration()
        assertEquals(1, hydrated.size)
        assertTrue(hydrated.none { PageCacheStore.isDetailKey(it.cacheKey) })

        store.pruneDetailCache(3)

        val detailKeys = dao.getAll()
            .map { it.cacheKey }
            .filter { PageCacheStore.isDetailKey(it) }
        assertEquals(3, detailKeys.size)
        assertTrue(detailKeys.contains(PageCacheStore.detailKey("v4")))
        assertFalse(detailKeys.contains(PageCacheStore.detailKey("v0")))
    }

    @Test
    fun totalBytes_countsUtf8BytesNotCharacters() = runBlocking {
        database.pageCacheDao().upsert(PageCacheEntity("utf8", "中文", 0L))

        assertEquals(6L, store.totalBytes())
    }

    @Test
    fun pruneToLimit_keepsNewestEntriesAcrossAllPageTypes() = runBlocking {
        val dao = database.pageCacheDao()
        dao.upsert(PageCacheEntity(PageCacheStore.feedKey(), "{}", 10L))
        dao.upsert(PageCacheEntity(PageCacheStore.categoryKey("censored"), "{}", 20L))
        dao.upsert(PageCacheEntity(PageCacheStore.detailKey("d1"), "{}", 30L))
        dao.upsert(PageCacheEntity(PageCacheStore.detailKey("d2"), "{}", 40L))

        val evicted = store.pruneToLimit(2)

        assertEquals(2, evicted)
        val remaining = dao.getAll().map { it.cacheKey }.toSet()
        assertEquals(
            setOf(PageCacheStore.detailKey("d1"), PageCacheStore.detailKey("d2")),
            remaining
        )
    }
}
