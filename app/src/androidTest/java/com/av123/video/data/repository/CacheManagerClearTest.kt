package com.av123.video.data.repository

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.data.db.ActressAvatarNegativeEntity
import com.av123.video.data.db.PageCacheEntity
import com.av123.video.data.db.PeerVideoHintEntity
import com.av123.video.data.db.VideoHubDatabase
import com.av123.video.data.model.DEFAULT_SITE_ID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 端到端验证 `CacheKind.PAGE` 清理同时清空 page_cache 与派生的 peer_video_hints / actress_avatar_negatives */
@RunWith(AndroidJUnit4::class)
class CacheManagerClearTest {

    private lateinit var context: Context
    private var database: VideoHubDatabase? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(TEST_DB)
    }

    @After
    fun tearDown() {
        database?.close()
        context.deleteDatabase(TEST_DB)
    }

    @Test
    fun clearPageKindClearsPageCacheAndPeerVideoHints() = runBlocking {
        val db = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        db.pageCacheDao().upsert(
            PageCacheEntity(
                cacheKey = "det:123av:snos-461",
                payloadJson = "{}",
                cachedAt = 100L
            )
        )
        db.peerVideoHintDao().upsert(
            PeerVideoHintEntity(
                normalizedCode = "SNOS-461",
                peerSiteId = DEFAULT_SITE_ID,
                status = "hit",
                hasDetailFields = true,
                peerVideoId = "snos-461",
                peerDetailPath = "/cn/v/snos-461",
                peerCode = "SNOS-461",
                synopsis = "简介",
                releaseDateLabel = "发布日期",
                releaseDateValue = "2024-05-01",
                expiresAt = Long.MAX_VALUE,
                updatedAt = 100L
            )
        )
        assertEquals(1, db.pageCacheDao().getAll().size)
        assertTrue(db.peerVideoHintDao().get("SNOS-461", DEFAULT_SITE_ID) != null)
        db.actressAvatarNegativeDao().upsert(
            ActressAvatarNegativeEntity(
                path = "/cn/actresses/yua-mikami",
                expiresAt = Long.MAX_VALUE,
                updatedAt = 100L
            )
        )
        assertTrue(db.actressAvatarNegativeDao().get("/cn/actresses/yua-mikami") != null)

        val manager = CacheManager(
            context = context,
            pageCacheStore = PageCacheStore(db.pageCacheDao()),
            peerVideoHintDao = db.peerVideoHintDao(),
            actressAvatarNegativeDao = db.actressAvatarNegativeDao()
        )
        manager.clear(setOf(CacheKind.PAGE))

        assertTrue(db.pageCacheDao().getAll().isEmpty())
        assertNull(db.peerVideoHintDao().get("SNOS-461", DEFAULT_SITE_ID))
        assertNull(db.actressAvatarNegativeDao().get("/cn/actresses/yua-mikami"))
    }

    private companion object {
        const val TEST_DB = "videohub-cache-clear-test.db"
    }
}
