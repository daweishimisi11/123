package com.av123.video.ui.screens.storage

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.SimpleCache
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.data.playback.KIND_DOWNLOAD
import com.av123.video.data.playback.MediaCache
import com.av123.video.data.playback.MediaCacheVideoMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 一键清理只清自动池：手动下载的分片文件、索引条目与专属列表都必须保留 */
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class OneTapClearSkipsDownloadsTest {

    @Test
    fun oneTapClearRemovesAutoCacheButKeepsManualDownload() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = MediaCache.getIndexStore(context)
        val autoKey = "one-tap-auto#0:/s0.ts"
        val downloadKey = "one-tap-download#0:/s0.ts"

        // 清理上一次运行可能留下的状态。tryClear 会释放自动池，
        // 因此必须在清理之后重新获取 cache 实例，避免使用已释放的 SimpleCache。
        MediaCache.tryClear(context)
        val auto = MediaCache.get(context)
        val offline = MediaCache.getOffline(context)
        store.removeVideo("one-tap-auto")
        store.removeVideo("one-tap-download")
        runCatching { offline.removeResource(downloadKey) }

        writeKey(auto, autoKey, byteArrayOf(1, 2, 3, 4))
        writeKey(offline, downloadKey, byteArrayOf(5, 6, 7, 8, 9))
        store.record(
            cacheKey = autoKey,
            meta = MediaCacheVideoMeta(videoId = "one-tap-auto", episodeIndex = 0, title = "普通缓存")
        )
        store.record(
            cacheKey = downloadKey,
            meta = MediaCacheVideoMeta(
                videoId = "one-tap-download",
                episodeIndex = 0,
                title = "手动下载"
            )
        )
        store.markAsManualDownload("one-tap-download", setOf(0))

        assertTrue(auto.keys.contains(autoKey))
        assertTrue(offline.keys.contains(downloadKey))

        // 一键清理：与存储页「清理全部缓存」走同一入口。
        // tryClear 会再次释放自动池，必须重新获取实例后再断言。
        assertTrue(MediaCache.tryClear(context))
        val clearedAuto = MediaCache.get(context)

        assertFalse(clearedAuto.keys.contains(autoKey))
        assertTrue(offline.keys.contains(downloadKey))
        assertEquals(KIND_DOWNLOAD, store.kindOf("one-tap-download"))
        assertTrue(
            MediaCache.listManualDownloads(context).any { it.videoId == "one-tap-download" }
        )

        // 收尾，避免污染其他仪器测试
        runCatching { offline.removeResource(downloadKey) }
        store.removeVideo("one-tap-download")
    }

    private fun writeKey(cache: SimpleCache, key: String, bytes: ByteArray) {
        val span = cache.startReadWrite(key, 0L, bytes.size.toLong())
        try {
            val file = cache.startFile(key, 0L, bytes.size.toLong())
            file.writeBytes(bytes)
            cache.commitFile(file, bytes.size.toLong())
        } finally {
            cache.releaseHoleSpan(span)
        }
    }
}
