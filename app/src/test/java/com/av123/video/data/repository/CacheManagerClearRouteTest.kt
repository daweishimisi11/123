package com.av123.video.data.repository

import org.junit.Assert.assertEquals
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
}
