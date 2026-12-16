package com.av123.video.data.playback

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class OfflineCoverFetchBoundsTest {

    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `hard limit constant is 8MB`() {
        assertEquals(8 * 1024 * 1024, OfflineCoverStore.MAX_COVER_BYTES)
    }

    @Test
    fun `limited stream read rejects empty and over limit payloads`() {
        val small = ByteArray(16) { it.toByte() }
        assertArrayEquals(small, OfflineCoverStore.readLimitedBytes(ByteArrayInputStream(small), 16))
        assertNull(OfflineCoverStore.readLimitedBytes(ByteArrayInputStream(small), 15))
        assertNull(OfflineCoverStore.readLimitedBytes(ByteArrayInputStream(small), 0))
        assertNull(OfflineCoverStore.readLimitedBytes(ByteArrayInputStream(small), -1))
        assertNull(OfflineCoverStore.readLimitedBytes(ByteArrayInputStream(ByteArray(0)), 16))
        // maxBytes = Int.MAX_VALUE 时 total + read 不得发生整型溢出
        assertArrayEquals(small, OfflineCoverStore.readLimitedBytes(ByteArrayInputStream(small), Int.MAX_VALUE))
    }

    @Test
    fun `local cover file over hard limit and empty file are rejected before read`() {
        val dir = Files.createTempDirectory("offline-cover-bounds").toFile()
        try {
            val oversized = File(dir, "oversized.img")
            RandomAccessFile(oversized, "rw").use { it.setLength(OfflineCoverStore.MAX_COVER_BYTES + 1L) }
            assertNull(OfflineCoverStore.readLimitedCoverFile(oversized))

            val exactLimit = File(dir, "exact-limit.img")
            RandomAccessFile(exactLimit, "rw").use { it.setLength(OfflineCoverStore.MAX_COVER_BYTES.toLong()) }
            assertEquals(OfflineCoverStore.MAX_COVER_BYTES, OfflineCoverStore.readLimitedCoverFile(exactLimit)?.size)

            val empty = File(dir, "empty.img")
            empty.writeBytes(ByteArray(0))
            assertNull(OfflineCoverStore.readLimitedCoverFile(empty))

            val small = File(dir, "small.jpg")
            val smallBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
            small.writeBytes(smallBytes)
            assertArrayEquals(smallBytes, OfflineCoverStore.readLimitedCoverFile(small))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `http response with content-length over limit returns null`() {
        val payload = ByteArray(OfflineCoverStore.MAX_COVER_BYTES + 1)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Length", payload.size.toString())
                .setBody(Buffer().write(payload))
        )

        val result = OfflineCoverStore.fetchCoverBytesFromHttp(
            coverUrl = server.url("/big-with-length.jpg").toString(),
            client = client
        )

        assertNull(result)
        assertEquals("/big-with-length.jpg", server.takeRequest().path)
    }

    @Test
    fun `http response without content-length over limit returns null`() {
        val payload = ByteArray(OfflineCoverStore.MAX_COVER_BYTES + 1)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setChunkedBody(Buffer().write(payload), 8192)
        )

        val result = OfflineCoverStore.fetchCoverBytesFromHttp(
            coverUrl = server.url("/big-chunked.jpg").toString(),
            client = client
        )

        assertNull(result)
        assertNull(server.takeRequest().getHeader("Content-Length"))
    }

    @Test
    fun `http response within limit returns bytes`() {
        val payload = ByteArray(64) { (it + 1).toByte() }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(Buffer().write(payload))
        )

        val result = OfflineCoverStore.fetchCoverBytesFromHttp(
            coverUrl = server.url("/small.jpg").toString(),
            client = client
        )

        assertArrayEquals(payload, result)
    }

    @Test
    fun `non image html payload is rejected by bounds validation`() {
        val html = "<html><body>not an image</body></html>".toByteArray()
        val pngSignatureDecoder: (ByteArray) -> OfflineCoverStore.ImageBounds? = { bytes ->
            if (bytes.size >= 4 &&
                bytes[0] == 0x89.toByte() &&
                bytes[1] == 'P'.code.toByte() &&
                bytes[2] == 'N'.code.toByte() &&
                bytes[3] == 'G'.code.toByte()
            ) {
                OfflineCoverStore.ImageBounds(640, 640)
            } else {
                null
            }
        }

        assertNull(OfflineCoverStore.validateCoverImageBytes(html, decodeBounds = pngSignatureDecoder))

        server.enqueue(MockResponse().setResponseCode(200).setBody("<html>error page</html>"))
        assertNull(
            OfflineCoverStore.fetchValidatedCoverFromHttp(
                coverUrl = server.url("/not-image").toString(),
                client = client,
                decodeBounds = pngSignatureDecoder
            )
        )
    }

    @Test
    fun `valid small image passes bounds validation and invalid bounds are rejected`() {
        val png = byteArrayOf(
            0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(),
            1, 2, 3, 4
        )
        val validDecoder: (ByteArray) -> OfflineCoverStore.ImageBounds? = {
            OfflineCoverStore.ImageBounds(640, 480)
        }

        assertArrayEquals(png, OfflineCoverStore.validateCoverImageBytes(png, decodeBounds = validDecoder))
        assertNull(
            OfflineCoverStore.validateCoverImageBytes(png, decodeBounds = {
                OfflineCoverStore.ImageBounds(0, 480)
            })
        )
        assertNull(
            OfflineCoverStore.validateCoverImageBytes(png, decodeBounds = {
                OfflineCoverStore.ImageBounds(640, 0)
            })
        )
        assertNull(
            OfflineCoverStore.validateCoverImageBytes(png, decodeBounds = {
                OfflineCoverStore.ImageBounds(OfflineCoverStore.MAX_COVER_EDGE_PX + 1, 480)
            })
        )
        assertNull(OfflineCoverStore.validateCoverImageBytes(ByteArray(0), decodeBounds = validDecoder))
        assertNull(OfflineCoverStore.validateCoverImageBytes(null, decodeBounds = validDecoder))
    }

    @Test
    fun `http non-2xx and zero content-length responses return null`() {
        server.enqueue(MockResponse().setResponseCode(404).setBody("not found"))
        assertNull(
            OfflineCoverStore.fetchCoverBytesFromHttp(
                coverUrl = server.url("/missing.jpg").toString(),
                client = client
            )
        )

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Length", "0")
        )
        assertNull(
            OfflineCoverStore.fetchCoverBytesFromHttp(
                coverUrl = server.url("/empty.jpg").toString(),
                client = client
            )
        )
    }

    @Test
    fun `ensureCachedInDir without code cleans temp files and stores payload cleanly`() {
        val dir = Files.createTempDirectory("offline-cover-nocode").toFile()
        try {
            val url = "https://cdn.example/no-code-cover.jpg"
            val payload = byteArrayOf(1, 2, 3, 4, 5)
            assertTrue(
                OfflineCoverStore.ensureCachedInDir(
                    dir = dir,
                    coverUrl = url,
                    codeOrId = "",
                    byteFetcher = { payload }
                )
            )
            val saved = OfflineCoverStore.coverFileForUrl(dir, url)
            assertTrue(saved.isFile)
            assertArrayEquals(payload, saved.readBytes())
            val leftoverTmps = dir.listFiles { _, name -> name.endsWith(".tmp") }.orEmpty()
            assertTrue("unexpected temp files: ${leftoverTmps.toList()}", leftoverTmps.isEmpty())
            assertFalse(OfflineCoverStore.ensureCachedInDir(dir = dir, coverUrl = "", byteFetcher = { payload }))
        } finally {
            dir.deleteRecursively()
        }
    }
}
