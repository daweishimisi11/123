package com.av123.video.data.diagnostics

import com.av123.video.data.net.AppError
import com.av123.video.data.net.AppErrorKind
import com.av123.video.data.net.HttpRequestException
import com.av123.video.data.net.HttpStatusException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.UnknownHostException

class DiagnosticLogStoreTest {

    @Before
    fun setUp() {
        DiagnosticLogStore.resetForTest()
    }

    @After
    fun tearDown() {
        DiagnosticLogStore.resetForTest()
    }

    @Test
    fun appErrorFrom_preservesHttpStatusUrlAndSnippet() {
        val err = AppError.from(
            HttpStatusException(
                code = 403,
                url = "https://media8.ltxjav.com/videos/snos-461/playlist.m3u8",
                responseSnippet = "Attention Required! | Cloudflare"
            )
        )

        assertEquals(AppErrorKind.HTTP_CLIENT, err.kind)
        assertEquals(403, err.httpCode)
        assertEquals("https://media8.ltxjav.com/videos/snos-461/playlist.m3u8", err.requestUrl)
        assertEquals("Attention Required! | Cloudflare", err.responseSnippet)
        assertEquals("HttpStatusException", err.exceptionName)
    }

    @Test
    fun appErrorFrom_unwrapsHttpRequestExceptionCauseAndKeepsUrl() {
        val err = AppError.from(
            HttpRequestException(
                url = "https://ltxjav.com/video/snos-461",
                cause = UnknownHostException("Unable to resolve host \"ltxjav.com\"")
            )
        )

        assertEquals(AppErrorKind.DNS, err.kind)
        assertEquals("https://ltxjav.com/video/snos-461", err.requestUrl)
        assertEquals("UnknownHostException", err.exceptionName)
        assertTrue(err.detailMessage.orEmpty().contains("ltxjav.com"))
    }

    @Test
    fun recordAndFormatForCopy_includesStageUrlHeadersAndReason() {
        val entry = DiagnosticLogStore.record(
            stage = DiagnosticStage.PLAYBACK_PLAYER,
            summary = "请求被拒绝（HTTP 403）",
            siteId = "ltxjav",
            videoId = "snos-461",
            episodeIndex = 0,
            requestUrl = "https://media8.ltxjav.com/videos/snos-461/playlist.m3u8",
            httpCode = 403,
            errorCodeName = "ERROR_CODE_IO_BAD_HTTP_STATUS (2004)",
            requestHeaders = mapOf(
                "Referer" to "https://ltxjav.com/embed/snos-461",
                "Origin" to "https://ltxjav.com"
            ),
            responseSnippet = "Sorry, you have been blocked",
            networkSummary = "Wi-Fi"
        )

        val text = entry.formatForCopy()
        assertTrue(text.contains("阶段: 播放器起播/解码"))
        assertTrue(text.contains("站点=ltxjav · 视频=snos-461 · 第 1 集"))
        assertTrue(text.contains("HTTP 403"))
        assertTrue(text.contains("https://media8.ltxjav.com/videos/snos-461/playlist.m3u8"))
        assertTrue(text.contains("Referer: https://ltxjav.com/embed/snos-461"))
        assertTrue(text.contains("Sorry, you have been blocked"))
        assertNotNull(DiagnosticLogStore.latestFor(stage = DiagnosticStage.PLAYBACK_PLAYER, videoId = "snos-461"))
    }

    @Test
    fun recordAndFormatForCopy_redactsSensitiveHeadersAndQueryParams() {
        val entry = DiagnosticLogStore.record(
            stage = DiagnosticStage.PLAYBACK_PLAYER,
            summary = "请求被拒绝",
            requestUrl = "https://media.example/video.m3u8?token=secret-token&foo=bar&auth=secret-auth",
            requestHeaders = mapOf(
                "Referer" to "https://ltxjav.com/embed/snos-461",
                "Cookie" to "session=secret-cookie",
                "Authorization" to "Bearer secret-jwt",
                "X-Api-Key" to "secret-api-key"
            )
        )

        val text = entry.formatForCopy()
        assertTrue(text.contains("Referer: https://ltxjav.com/embed/snos-461"))
        assertTrue(text.contains("foo=bar"))
        assertTrue(text.contains("token=***"))
        assertFalse(text.contains("secret-token"))
        assertFalse(text.contains("secret-auth"))
        assertFalse(text.contains("secret-cookie"))
        assertFalse(text.contains("secret-jwt"))
        assertFalse(text.contains("secret-api-key"))
        assertFalse(entry.requestHeaders.values.any { it.contains("secret") })
    }

    @Test
    fun store_capsEntriesAtThirty() {
        repeat(35) { i ->
            DiagnosticLogStore.record(
                stage = DiagnosticStage.NETWORK_REQUEST,
                summary = "error-$i"
            )
        }
        val entries = DiagnosticLogStore.entries.value
        assertEquals(30, entries.size)
        assertEquals("error-34", entries.first().summary)
        assertEquals("error-5", entries.last().summary)
    }
}
