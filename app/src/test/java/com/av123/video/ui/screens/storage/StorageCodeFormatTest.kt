package com.av123.video.ui.screens.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageCodeFormatTest {

    @Test
    fun `formatCompactCacheCode simplifies uncensored, fc2, and standard codes`() {
        assertEquals(
            "ABC-123",
            formatCompactCacheCode("ABC-123", "ABC-123 — 示例标题", "abc-123")
        )
        assertEquals(
            "CAWB-069-U",
            formatCompactCacheCode(
                "CAWB-069-Uncensored-Leaked",
                "CAWB-069-Uncensored-Leaked — 可爱少女",
                "cawb-069-uncensored-leaked"
            )
        )
        assertEquals(
            "MIDD-771-U",
            formatCompactCacheCode(
                "MIDD-771-Uncensored",
                "MIDD-771-Uncensored — 标题",
                "midd-771-uncensored"
            )
        )
        assertEquals(
            "FC2-5013212",
            formatCompactCacheCode(
                "FC2-PPV-5013212",
                "FC2-PPV-5013212 — 【初体验/首次拍摄】",
                "fc2-ppv-5013212"
            )
        )
        assertEquals(
            "FC2-123456-U",
            formatCompactCacheCode(
                "FC2-PPV-123456-Uncensored-Leaked",
                "",
                "fc2-ppv-123456-uncensored-leaked"
            )
        )
        assertEquals(
            "SSNI-935-L",
            formatCompactCacheCode(
                "SSNI-935-L",
                "SSNI-935-L She Came So Hard",
                "ltxjav:ssni-935"
            )
        )
        assertEquals(
            "SSNI-935-L",
            formatCompactCacheCode(
                "",
                "[LTX ssni-935] She Came So Hard",
                "ltxjav:ssni-935"
            )
        )
        assertEquals(
            "FC2-2744998-L",
            formatCompactCacheCode(
                "FC2-PPV-2744998-L",
                "FC2-PPV-2744998-L Farewell Party",
                "ltxjav:fc2-ppv-2744998"
            )
        )
    }

    @Test
    fun `extractCleanCacheTitle strips leading redundant code prefix`() {
        assertEquals(
            "可爱少女",
            extractCleanCacheTitle("CAWB-069-Uncensored-Leaked — 可爱少女", "CAWB-069-Uncensored-Leaked")
        )
        assertEquals(
            "She Came So Hard",
            extractCleanCacheTitle("[LTX ssni-935] She Came So Hard", "SSNI-935-L")
        )
        assertEquals(
            "【初体验/首次拍摄】",
            extractCleanCacheTitle("FC2-PPV-5013212 — 【初体验/首次拍摄】", "FC2-PPV-5013212")
        )
        assertEquals(
            "纯中文标题",
            extractCleanCacheTitle("纯中文标题", "")
        )
    }

    @Test
    fun `DeviceStorageSpaceInfo flags low space below 1 GB and formats notice`() {
        val low = DeviceStorageSpaceInfo(
            availableBytes = 512L * 1024L * 1024L,
            totalBytes = 64L * 1024L * 1024L * 1024L
        )
        assertTrue(low.isLowSpace)
        assertTrue(formatAvailableSpaceNotice(low).contains("空间不足"))

        val healthy = DeviceStorageSpaceInfo(
            availableBytes = 4L * 1024L * 1024L * 1024L,
            totalBytes = 64L * 1024L * 1024L * 1024L
        )
        assertFalse(healthy.isLowSpace)
        assertTrue(formatAvailableSpaceNotice(healthy).contains("设备可用空间"))
    }
}
