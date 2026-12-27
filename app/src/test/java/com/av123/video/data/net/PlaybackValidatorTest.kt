package com.av123.video.data.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackValidatorTest {

    private val ftypBytes = byteArrayOf(
        0x00, 0x00, 0x00, 0x20,
        'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
        'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte()
    )

    @Test
    fun `hasMp4FtypSignature detects valid ftyp header and rejects html`() {
        assertTrue(PlaybackValidator.hasMp4FtypSignature(ftypBytes))
        assertFalse(PlaybackValidator.hasMp4FtypSignature("#EXTM3U\n".toByteArray()))
        assertFalse(PlaybackValidator.hasMp4FtypSignature(ByteArray(4)))
    }

    @Test
    fun `classifyMp4Response accepts 206 video_mp4, ftyp bytes, and non-text Content-Range`() {
        assertEquals(
            PlaybackValidationResult.PLAYABLE,
            PlaybackValidator.classifyMp4Response(
                statusCode = 206,
                contentType = "video/mp4",
                contentRange = "bytes 0-2047/100000",
                headBytes = ByteArray(0)
            )
        )
        assertEquals(
            PlaybackValidationResult.PLAYABLE,
            PlaybackValidator.classifyMp4Response(
                statusCode = 200,
                contentType = "application/octet-stream",
                contentRange = null,
                headBytes = ftypBytes
            )
        )
        assertEquals(
            PlaybackValidationResult.PLAYABLE,
            PlaybackValidator.classifyMp4Response(
                statusCode = 206,
                contentType = "application/octet-stream",
                contentRange = "bytes 0-2047/100000",
                headBytes = ByteArray(16)
            )
        )
    }

    @Test
    fun `classifyMp4Response rejects html, 404, and distinguishes 403 Wrong IP`() {
        assertEquals(
            PlaybackValidationResult.UNPLAYABLE,
            PlaybackValidator.classifyMp4Response(
                statusCode = 206,
                contentType = "text/html; charset=utf-8",
                contentRange = "bytes 0-100/100",
                headBytes = "<html>error</html>".toByteArray()
            )
        )
        assertEquals(
            PlaybackValidationResult.UNPLAYABLE,
            PlaybackValidator.classifyMp4Response(
                statusCode = 404,
                contentType = "text/html",
                contentRange = null,
                headBytes = ByteArray(0)
            )
        )
        assertEquals(
            PlaybackValidationResult.FORBIDDEN_403,
            PlaybackValidator.classifyMp4Response(
                statusCode = 403,
                contentType = "text/plain",
                contentRange = null,
                headBytes = "Forbidden".toByteArray()
            )
        )
        assertEquals(
            PlaybackValidationResult.WRONG_IP,
            PlaybackValidator.classifyMp4Response(
                statusCode = 403,
                contentType = "text/plain",
                contentRange = null,
                headBytes = "Wrong IP\n".toByteArray()
            )
        )
    }
}
