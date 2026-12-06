package com.av123.video.data.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsStoreCacheLimitsTest {

    @Test
    fun `default category limits and presets match expected specifications`() {
        val defaults = AppSettings()
        assertEquals(DEFAULT_MEDIA_CACHE_BYTES, defaults.mediaCacheLimitBytes)
        assertEquals(DEFAULT_IMAGE_CACHE_MB, defaults.imageCacheLimitMb)
        assertEquals(DEFAULT_IMAGE_CACHE_BYTES, defaults.imageCacheLimitBytes)
        assertEquals(DEFAULT_PAGE_CACHE_ENTRIES, defaults.pageCacheMaxEntries)

        assertEquals(listOf(0.5, 1.0, 2.0, 4.0), MEDIA_CACHE_LIMIT_PRESETS_GB)
        assertEquals(listOf(100, 256, 512), IMAGE_CACHE_LIMIT_PRESETS_MB)
        assertEquals(listOf(100, 300, 500), PAGE_CACHE_LIMIT_PRESETS)
    }

    @Test
    fun `media GB formatting strips unnecessary decimals cleanly`() {
        assertEquals("0.5 GB", formatMediaCacheLimitGb(gbToBytes(0.5)))
        assertEquals("1 GB", formatMediaCacheLimitGb(gbToBytes(1.0)))
        assertEquals("1.5 GB", formatMediaCacheLimitGb(gbToBytes(1.5)))
        assertEquals("1.25 GB", formatMediaCacheLimitGb(gbToBytes(1.25)))
        assertEquals("0.5", formatMediaCacheInputGb(gbToBytes(0.5)))
        assertEquals("2", formatMediaCacheInputGb(gbToBytes(2.0)))
        assertEquals("256 MB", formatImageCacheLimitMb(256))
    }

    @Test
    fun `parseMediaCacheLimitGbInput validates format and bounds`() {
        val halfGig = parseMediaCacheLimitGbInput(" 0.5 ")
        assertTrue(halfGig is CacheLimitParseResult.Valid)
        assertEquals(512L * BYTES_PER_MB, (halfGig as CacheLimitParseResult.Valid).value)

        val minBoundary = parseMediaCacheLimitGbInput("0.1")
        assertTrue(minBoundary is CacheLimitParseResult.Valid)

        val maxBoundary = parseMediaCacheLimitGbInput("64")
        assertTrue(maxBoundary is CacheLimitParseResult.Valid)
        assertEquals(MAX_MEDIA_CACHE_BYTES, (maxBoundary as CacheLimitParseResult.Valid).value)

        assertEquals(CacheLimitParseResult.InvalidFormat, parseMediaCacheLimitGbInput(""))
        assertEquals(CacheLimitParseResult.InvalidFormat, parseMediaCacheLimitGbInput("abc"))
        assertEquals(CacheLimitParseResult.InvalidFormat, parseMediaCacheLimitGbInput("NaN"))
        assertEquals(CacheLimitParseResult.OutOfRange, parseMediaCacheLimitGbInput("0.05"))
        assertEquals(CacheLimitParseResult.OutOfRange, parseMediaCacheLimitGbInput("-1"))
        assertEquals(CacheLimitParseResult.OutOfRange, parseMediaCacheLimitGbInput("64.1"))
    }

    @Test
    fun `parseImageCacheLimitMbInput validates integer MB format and bounds`() {
        assertEquals(CacheLimitParseResult.Valid(32), parseImageCacheLimitMbInput("32"))
        assertEquals(CacheLimitParseResult.Valid(512), parseImageCacheLimitMbInput(" 512 "))
        assertEquals(CacheLimitParseResult.Valid(4096), parseImageCacheLimitMbInput("4096"))

        assertEquals(CacheLimitParseResult.InvalidFormat, parseImageCacheLimitMbInput(""))
        assertEquals(CacheLimitParseResult.InvalidFormat, parseImageCacheLimitMbInput("128.5"))
        assertEquals(CacheLimitParseResult.OutOfRange, parseImageCacheLimitMbInput("31"))
        assertEquals(CacheLimitParseResult.OutOfRange, parseImageCacheLimitMbInput("4097"))
    }

    @Test
    fun `parsePageCacheEntriesInput validates integer count format and bounds`() {
        assertEquals(CacheLimitParseResult.Valid(20), parsePageCacheEntriesInput("20"))
        assertEquals(CacheLimitParseResult.Valid(300), parsePageCacheEntriesInput(" 300 "))
        assertEquals(CacheLimitParseResult.Valid(5000), parsePageCacheEntriesInput("5000"))

        assertEquals(CacheLimitParseResult.InvalidFormat, parsePageCacheEntriesInput(" "))
        assertEquals(CacheLimitParseResult.InvalidFormat, parsePageCacheEntriesInput("100.5"))
        assertEquals(CacheLimitParseResult.OutOfRange, parsePageCacheEntriesInput("19"))
        assertEquals(CacheLimitParseResult.OutOfRange, parsePageCacheEntriesInput("5001"))
    }

    @Test
    fun `clamping and legacy preset migration enforce valid ranges`() {
        assertEquals(MIN_MEDIA_CACHE_BYTES, clampMediaCacheLimitBytes(1L))
        assertEquals(MAX_MEDIA_CACHE_BYTES, clampMediaCacheLimitBytes(Long.MAX_VALUE))
        assertEquals(MIN_IMAGE_CACHE_MB, clampImageCacheLimitMb(1))
        assertEquals(MAX_IMAGE_CACHE_MB, clampImageCacheLimitMb(99_999))
        assertEquals(MIN_PAGE_CACHE_ENTRIES, clampPageCacheMaxEntries(0))
        assertEquals(MAX_PAGE_CACHE_ENTRIES, clampPageCacheMaxEntries(99_999))

        assertEquals(512L * BYTES_PER_MB, resolveLegacyMediaLimitBytes("MB_512"))
        assertEquals(2L * BYTES_PER_GB, resolveLegacyMediaLimitBytes("GB_2"))
        assertEquals(8L * BYTES_PER_GB, resolveLegacyMediaLimitBytes("GB_8"))
        assertNull(resolveLegacyMediaLimitBytes(null))
        assertNull(resolveLegacyMediaLimitBytes("UNKNOWN"))
    }
}
