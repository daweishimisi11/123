package com.av123.video.data.net

import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.GuruParsers
import com.av123.video.data.source.StreamProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.TimeUnit

/** 播放地址轻量校验结果 */
enum class PlaybackValidationResult {
    PLAYABLE,
    UNPLAYABLE,
    FORBIDDEN_403,
    WRONG_IP
}

/**
 * 播放地址的轻量校验：
 * - [StreamProtocol.HLS]：取清单前 2KB，确认 HTTP 成功且以 `#EXTM3U` 开头；
 * - [StreamProtocol.PROGRESSIVE_MP4]：携带 `Range: bytes=0-2047`，确认 HTTP 200/206 且满足
 *   `Content-Type: video/mp4` / `Content-Range` / 文件头 `ftyp` 签名之一；
 * - HTTP 403 且响应体包含 `'Wrong IP'` 时返回 [PlaybackValidationResult.WRONG_IP] 供上层熔断。
 */
object PlaybackValidator {

    private val client: OkHttpClient by lazy {
        HttpClient.client.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    suspend fun isPlayable(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Long = DEFAULT_VALIDATION_TIMEOUT_MS,
        streamProtocol: StreamProtocol = StreamProtocol.HLS
    ): Boolean = validate(
        url = url,
        headers = headers,
        timeoutMs = timeoutMs,
        streamProtocol = streamProtocol
    ) == PlaybackValidationResult.PLAYABLE

    suspend fun validate(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Long = DEFAULT_VALIDATION_TIMEOUT_MS,
        streamProtocol: StreamProtocol = StreamProtocol.HLS
    ): PlaybackValidationResult =
        withContext(Dispatchers.IO) {
            runCatchingCancellable {
                val effectiveClient = if (timeoutMs == DEFAULT_VALIDATION_TIMEOUT_MS) {
                    client
                } else {
                    val safeSec = (timeoutMs / 1000L).coerceAtLeast(2L)
                    client.newBuilder()
                        .connectTimeout(safeSec, TimeUnit.SECONDS)
                        .readTimeout(safeSec, TimeUnit.SECONDS)
                        .callTimeout(safeSec + 1L, TimeUnit.SECONDS)
                        .build()
                }
                val builder = Request.Builder().url(url).get()
                headers.forEach { (key, value) -> builder.header(key, value) }
                if (streamProtocol == StreamProtocol.PROGRESSIVE_MP4 &&
                    headers.keys.none { it.equals("Range", ignoreCase = true) }
                ) {
                    builder.header("Range", "bytes=0-${PEEK_BYTES - 1}")
                }
                effectiveClient.newCall(builder.build()).awaitResponse().use { response ->
                    if (response.code == 403) {
                        val bodyPreview = runCatching {
                            response.peekBody(PEEK_BYTES).string()
                        }.getOrDefault("")
                        return@use if (GuruParsers.isWrongIpResponse(403, bodyPreview)) {
                            PlaybackValidationResult.WRONG_IP
                        } else {
                            PlaybackValidationResult.FORBIDDEN_403
                        }
                    }
                    when (streamProtocol) {
                        StreamProtocol.HLS -> {
                            if (!response.isSuccessful) return@use PlaybackValidationResult.UNPLAYABLE
                            val head = response.peekBody(PEEK_BYTES).string().trimStart()
                            if (head.startsWith("#EXTM3U")) {
                                PlaybackValidationResult.PLAYABLE
                            } else {
                                PlaybackValidationResult.UNPLAYABLE
                            }
                        }
                        StreamProtocol.PROGRESSIVE_MP4 -> {
                            val bytes = runCatching {
                                response.peekBody(PEEK_BYTES).bytes()
                            }.getOrDefault(ByteArray(0))
                            classifyMp4Response(
                                statusCode = response.code,
                                contentType = response.header("Content-Type"),
                                contentRange = response.header("Content-Range"),
                                headBytes = bytes
                            )
                        }
                    }
                }
            }.getOrDefault(PlaybackValidationResult.UNPLAYABLE)
        }

    internal fun classifyMp4Response(
        statusCode: Int,
        contentType: String?,
        contentRange: String?,
        headBytes: ByteArray
    ): PlaybackValidationResult {
        if (statusCode == 403) {
            val preview = headBytes.toString(Charsets.UTF_8)
            return if (GuruParsers.isWrongIpResponse(403, preview)) {
                PlaybackValidationResult.WRONG_IP
            } else {
                PlaybackValidationResult.FORBIDDEN_403
            }
        }
        if (statusCode != 200 && statusCode != 206) {
            return PlaybackValidationResult.UNPLAYABLE
        }
        val lowerType = contentType?.lowercase(Locale.ROOT).orEmpty()
        val hasMp4Type = lowerType.contains("video/mp4") || lowerType.contains("video/quicktime")
        val hasContentRange = !contentRange.isNullOrBlank()
        val hasFtyp = hasMp4FtypSignature(headBytes)
        return if (hasMp4Type || hasFtyp || (statusCode == 206 && hasContentRange && !lowerType.startsWith("text/"))) {
            PlaybackValidationResult.PLAYABLE
        } else {
            PlaybackValidationResult.UNPLAYABLE
        }
    }

    internal fun hasMp4FtypSignature(bytes: ByteArray): Boolean {
        if (bytes.size < 8) return false
        return bytes[4] == 'f'.code.toByte() &&
            bytes[5] == 't'.code.toByte() &&
            bytes[6] == 'y'.code.toByte() &&
            bytes[7] == 'p'.code.toByte()
    }

    private const val DEFAULT_VALIDATION_TIMEOUT_MS = 6_000L
    private const val PEEK_BYTES = 2048L
}
