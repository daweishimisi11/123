package com.av123.video.data.playback

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil.ImageLoader
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

/** 固定封面请求级参数保护：手动封面跳过 123 替换与离线 123 兜底 */
@RunWith(AndroidJUnit4::class)
class CoverCacheManagerManualCoverTest {

    @Test
    fun manualCoverRequestBypassesSmartCoverReplacementAndOfflineFallback() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var peerLookupCalled = false
        val loader = ImageLoader.Builder(context)
            .okHttpClient(
                OkHttpClient.Builder()
                    .connectTimeout(100, TimeUnit.MILLISECONDS)
                    .readTimeout(100, TimeUnit.MILLISECONDS)
                    .build()
            )
            .components {
                add(
                    CoverCacheManager.SmartCoverInterceptor(context) {
                        peerLookupCalled = true
                        "https://img.example/img2/s800/16/sdab-047/cover.jpg"
                    }
                )
                add(CoverCacheManager.OfflineCoverFallbackInterceptor(context))
            }
            .build()
        try {
            val manualUrl = "http://127.0.0.1:1/manual-sdab-047.jpg"
            val request = CoverCacheManager.buildCardImageRequest(
                context = context,
                rawCoverUrl = manualUrl,
                codeOrId = "SDAB-047",
                isStandard123 = false,
                isManualCover = true
            )

            val result = loader.execute(request)

            assertFalse("固定封面请求不应查询 123 映射", peerLookupCalled)
            assertEquals("固定封面请求应保持原 URL，不被替换", manualUrl, result.request.data)
        } finally {
            loader.shutdown()
        }
    }
}
