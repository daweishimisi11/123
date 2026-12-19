package com.av123.video.data.crosssite

import com.av123.video.data.model.Video
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HornyjavCoverFetcherTest {

    private val validJpeg = "JPEG-800x538".toByteArray()
    private val smallJpeg = "JPEG-200x150".toByteArray()
    private val validWebp = "RIFF....WEBP-800x537".toByteArray()

    private fun fakeBounds(bytes: ByteArray): Pair<Int, Int>? = when {
        bytes.contentEquals(validJpeg) -> 800 to 538
        bytes.contentEquals(validWebp) -> 800 to 537
        bytes.contentEquals(smallJpeg) -> 200 to 150
        else -> null
    }

    private fun video(code: String = "SDAB-047", id: String = "sdab-047") = Video(
        id = id,
        title = code,
        category = "",
        code = code
    )

    @Test
    fun `prefers -rm candidate when valid`() = runBlocking {
        val requested = mutableListOf<String>()
        val fetcher = HornyjavCoverFetcher(
            fetchBytes = { url ->
                requested += url
                if (url.endsWith("/sdab-047-rm.jpg")) validJpeg else null
            },
            decodeBounds = ::fakeBounds
        )

        val result = fetcher.fetch(video())

        assertEquals(
            FetchedCover(
                url = "https://image.hornyjav.com/image/sdab-047-rm.jpg",
                source = "hornyjav"
            ),
            result
        )
        assertEquals(listOf("https://image.hornyjav.com/image/sdab-047-rm.jpg"), requested)
    }

    @Test
    fun `falls back to base candidate when -rm returns 404`() = runBlocking {
        val requested = mutableListOf<String>()
        val fetcher = HornyjavCoverFetcher(
            fetchBytes = { url ->
                requested += url
                if (url.endsWith("/snos-520.jpg")) validJpeg else null
            },
            decodeBounds = ::fakeBounds
        )

        val result = fetcher.fetch(video(code = "SNOS-520", id = "snos-520"))

        assertEquals(
            FetchedCover(
                url = "https://image.hornyjav.com/image/snos-520.jpg",
                source = "hornyjav"
            ),
            result
        )
        assertEquals(
            listOf(
                "https://image.hornyjav.com/image/snos-520-rm.jpg",
                "https://image.hornyjav.com/image/snos-520.jpg"
            ),
            requested
        )
    }

    @Test
    fun `falls back to base candidate when -rm image is invalid or too small`() = runBlocking {
        val requested = mutableListOf<String>()
        val fetcher = HornyjavCoverFetcher(
            fetchBytes = { url ->
                requested += url
                when {
                    url.endsWith("-rm.jpg") -> smallJpeg
                    else -> validJpeg
                }
            },
            decodeBounds = ::fakeBounds
        )

        val result = fetcher.fetch(video())

        assertEquals("https://image.hornyjav.com/image/sdab-047.jpg", result?.url)
        assertEquals(2, requested.size)
    }

    @Test
    fun `returns null when both candidates fail`() = runBlocking {
        val requested = mutableListOf<String>()
        val fetcher = HornyjavCoverFetcher(
            fetchBytes = { url ->
                requested += url
                if (url.endsWith("-rm.jpg")) null else smallJpeg
            },
            decodeBounds = ::fakeBounds
        )

        assertNull(fetcher.fetch(video()))
        assertEquals(2, requested.size)
    }

    @Test
    fun `accepts webp bytes served with jpg suffix`() = runBlocking {
        val fetcher = HornyjavCoverFetcher(
            fetchBytes = { url ->
                if (url.endsWith("/sdab-047-rm.jpg")) validWebp else null
            },
            decodeBounds = { bytes ->
                if (bytes.size > 12 &&
                    String(bytes, 0, 4) == "RIFF" &&
                    String(bytes, 8, 4) == "WEBP"
                ) {
                    800 to 537
                } else {
                    null
                }
            }
        )

        val result = fetcher.fetch(video())
        assertEquals("https://image.hornyjav.com/image/sdab-047-rm.jpg", result?.url)
    }

    @Test
    fun `normalizes slug from code and strips version suffix`() = runBlocking {
        val requested = mutableListOf<String>()
        val fetcher = HornyjavCoverFetcher(
            fetchBytes = { url ->
                requested += url
                if (url.endsWith("/ipx-589-rm.jpg")) validJpeg else null
            },
            decodeBounds = ::fakeBounds
        )

        val result = fetcher.fetch(
            Video(
                id = "ipx-589-uncensored-leaked",
                title = "IPX-589",
                category = "",
                code = "IPX-589-uncensored-leaked"
            )
        )

        assertTrue(result != null)
        assertEquals(listOf("https://image.hornyjav.com/image/ipx-589-rm.jpg"), requested)
    }

    @Test
    fun `returns null for blank slug`() = runBlocking {
        val fetcher = HornyjavCoverFetcher(
            fetchBytes = { error("should not fetch") },
            decodeBounds = ::fakeBounds
        )
        assertNull(fetcher.fetch(Video(id = "   ", title = "", category = "", code = "")))
    }

    @Test
    fun `uses 4 second call timeout`() {
        assertEquals(4L, HornyjavCoverFetcher.FETCH_TIMEOUT_SECONDS)
    }
}
