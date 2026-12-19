package com.av123.video.data.crosssite

import android.graphics.BitmapFactory
import com.av123.video.data.model.Video
import com.av123.video.data.net.HttpClient
import com.av123.video.data.source.VideoCodeNormalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import okio.Buffer
import java.util.concurrent.TimeUnit

/** 手动抓取到的封面结果：最终封面地址与来源标识 */
data class FetchedCover(
    val url: String,
    val source: String
)

/**
 * 手动替换封面抓取器：仅按编号直拼外部封面源候选地址，不解析搜索页。
 * 候选固定先 `-rm.jpg` 后 `{slug}.jpg`（不实现未证实的 `-sub`），
 * 响应按字节解码校验宽高（可能为 WebP 但后缀为 .jpg）。
 */
class HornyjavCoverFetcher(
    private val fetchBytes: suspend (String) -> ByteArray? = { url -> defaultFetchBytes(url) },
    private val decodeBounds: (ByteArray) -> Pair<Int, Int>? = { bytes -> decodeBitmapBounds(bytes) }
) {
    suspend fun fetch(video: Video): FetchedCover? {
        val slug = VideoCodeNormalizer.normalizeSlug(video.code.ifBlank { video.id })
        if (slug.isBlank()) return null
        val candidates = listOf(
            "$IMAGE_BASE_URL/$slug-rm.jpg",
            "$IMAGE_BASE_URL/$slug.jpg"
        )
        for (url in candidates) {
            val bytes = try {
                fetchBytes(url)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            } ?: continue
            if (!isValidImage(bytes)) continue
            return FetchedCover(url = url, source = SOURCE_HORNYJAV)
        }
        return null
    }

    private fun isValidImage(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val (width, height) = try {
            decodeBounds(bytes)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        } ?: return false
        return width >= MIN_WIDTH_PX && height >= MIN_HEIGHT_PX
    }

    companion object {
        const val SOURCE_HORNYJAV = "hornyjav"
        const val SOURCE_HORNYJAV_AUTO = "hornyjav_auto"
        const val SOURCE_LTX_FALLBACK = "ltx_fallback"

        private const val IMAGE_BASE_URL = "https://image.hornyjav.com/image"
        private const val MAX_IMAGE_BYTES = 5L * 1024L * 1024L
        internal const val FETCH_TIMEOUT_SECONDS = 4L
        private const val MIN_WIDTH_PX = 300
        private const val MIN_HEIGHT_PX = 200

        private val client by lazy {
            HttpClient.client.newBuilder()
                .callTimeout(FETCH_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()
        }

        private suspend fun defaultFetchBytes(url: String): ByteArray? = withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder().url(url).get().build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val body = response.body
                    if (body.contentLength() > MAX_IMAGE_BYTES) return@use null
                    val source = body.source()
                    val buffer = Buffer()
                    var total = 0L
                    while (true) {
                        val read = source.read(buffer, 8192)
                        if (read == -1L) break
                        total += read
                        if (total > MAX_IMAGE_BYTES) return@use null
                    }
                    buffer.readByteArray()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        }

        private fun decodeBitmapBounds(bytes: ByteArray): Pair<Int, Int>? {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            if (options.outWidth <= 0 || options.outHeight <= 0) return null
            return options.outWidth to options.outHeight
        }
    }
}
