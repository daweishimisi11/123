package com.av123.video.ui.screens.storage

import org.junit.Assert.assertEquals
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
    }

    @Test
    fun `extractCleanCacheTitle strips leading redundant code prefix`() {
        assertEquals(
            "可爱少女",
            extractCleanCacheTitle("CAWB-069-Uncensored-Leaked — 可爱少女", "CAWB-069-Uncensored-Leaked")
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
}
