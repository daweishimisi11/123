package com.av123.video.data.repository

import com.av123.video.data.model.Video
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 单影片清理路由：手动下载与钉住/离线保护内容必须走可真正删除离线池的专属路径 */
class CacheManagerClearRouteTest {

    @Test
    fun `manual download always routes to download delete`() {
        assertEquals(
            MediaClearAction.DELETE_DOWNLOAD,
            resolveMediaClearAction(isManualDownload = true, isPinned = false)
        )
        assertEquals(
            MediaClearAction.DELETE_DOWNLOAD,
            resolveMediaClearAction(isManualDownload = true, isPinned = true)
        )
    }

    @Test
    fun `pinned cache routes to offline-capable delete instead of auto-only clear`() {
        assertEquals(
            MediaClearAction.DELETE_PINNED_OFFLINE,
            resolveMediaClearAction(isManualDownload = false, isPinned = true)
        )
    }

    @Test
    fun `plain cache routes to auto pool clear`() {
        assertEquals(
            MediaClearAction.CLEAR_AUTO,
            resolveMediaClearAction(isManualDownload = false, isPinned = false)
        )
    }

    @Test
    fun `PAGE clear route also clears peer video hints and actress avatar negatives without touching other partitions`() {
        val route = resolveCacheClearRoute(setOf(CacheKind.PAGE))
        assertTrue(route.clearPage)
        assertTrue(route.clearPeerVideoHints)
        assertTrue(route.clearActressAvatarNegatives)
        assertFalse(route.clearImage)
        assertFalse(route.clearMedia)
        assertFalse(route.clearOther)
    }

    @Test
    fun `MEDIA IMAGE OTHER clear routes never clear peer video hints or actress avatar negatives`() {
        val media = resolveCacheClearRoute(setOf(CacheKind.MEDIA))
        assertTrue(media.clearMedia)
        assertFalse(media.clearPage)
        assertFalse(media.clearPeerVideoHints)
        assertFalse(media.clearActressAvatarNegatives)
        assertFalse(media.clearImage)
        assertFalse(media.clearOther)

        val image = resolveCacheClearRoute(setOf(CacheKind.IMAGE))
        assertTrue(image.clearImage)
        assertFalse(image.clearPage)
        assertFalse(image.clearPeerVideoHints)
        assertFalse(image.clearActressAvatarNegatives)
        assertFalse(image.clearMedia)
        assertFalse(image.clearOther)

        val other = resolveCacheClearRoute(setOf(CacheKind.OTHER))
        assertTrue(other.clearOther)
        assertFalse(other.clearPage)
        assertFalse(other.clearPeerVideoHints)
        assertFalse(other.clearActressAvatarNegatives)
        assertFalse(other.clearImage)
        assertFalse(other.clearMedia)
        assertFalse(other.clearMp4Range)

        val mp4Range = resolveCacheClearRoute(setOf(CacheKind.MP4_RANGE))
        assertTrue(mp4Range.clearMp4Range)
        assertFalse(mp4Range.clearMedia)
        assertFalse(mp4Range.clearImage)
        assertFalse(mp4Range.clearPage)
        assertFalse(mp4Range.clearPeerVideoHints)
        assertFalse(mp4Range.clearActressAvatarNegatives)
        assertFalse(mp4Range.clearOther)
    }

    @Test
    fun `clearPagePartition clears page cache and triggers hint cleanup silently`() = runBlocking {
        val dao = VersionDedupTestFixtures.InMemoryPageCacheDao()
        val store = PageCacheStore(dao)
        store.putDetail(
            videoId = "snos-461",
            video = Video(
                id = "snos-461",
                title = "SNOS-461",
                category = "",
                detailPath = "/cn/v/snos-461"
            ),
            related = emptyList()
        )
        var hintsCleared = 0
        var negativesCleared = 0
        CacheManager.clearPagePartition(
            store,
            onClearPageHints = { hintsCleared += 1 },
            onClearActressAvatarNegatives = { negativesCleared += 1 }
        )

        assertTrue(dao.entries.isEmpty())
        assertEquals(1, hintsCleared)
        assertEquals(1, negativesCleared)

        // 提示清理失败必须静默，不影响页面缓存主清理流程
        store.putDetail(
            videoId = "ipx-589",
            video = Video(id = "ipx-589", title = "IPX-589", category = ""),
            related = emptyList()
        )
        CacheManager.clearPagePartition(
            store,
            onClearPageHints = { error("hint clear failure") },
            onClearActressAvatarNegatives = { error("negative clear failure") }
        )
        assertTrue(dao.entries.isEmpty())
    }
}
