package com.av123.video.data.importing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FavoriteImportCodeParserTest {

    @Test
    fun `extracts standard codes strips suffixes deduplicates and preserves order`() {
        val raw = """
            # 注释行应当忽略
            // 双斜杠注释也忽略
            1. SSIS-123-uncensored-leaked 某标题说明
            [LTX ipx-589] 示例标题
            ABW-001-U, ssis-123, T28_555
            https://example.com/cn/v/snos-461-uncensored?ref=1
            https://example.com/video/ipx-589-L
            这一行没有编号
        """.trimIndent()

        val result = FavoriteImportCodeParser.parse(raw)

        assertEquals(
            listOf("SSIS-123", "IPX-589", "ABW-001", "T28-555", "SNOS-461"),
            result.codes
        )
        assertEquals(2, result.duplicateCount)
        assertEquals(listOf("这一行没有编号"), result.ignoredLines)
    }

    @Test
    fun `normalizes fc2 variants into canonical fc2-ppv format`() {
        val raw = """
            FC2-PPV-4025269
            fc2_4025270
            FC2 4025269
            FC2-PPV-1234567
        """.trimIndent()

        val result = FavoriteImportCodeParser.parse(raw)

        assertEquals(
            listOf("FC2-PPV-4025269", "FC2-PPV-4025270", "FC2-PPV-1234567"),
            result.codes
        )
        assertEquals(1, result.duplicateCount)
        assertTrue(result.ignoredLines.isEmpty())
    }

    @Test
    fun `blank input returns empty result`() {
        val result = FavoriteImportCodeParser.parse("   \n\t\n")
        assertTrue(result.codes.isEmpty())
        assertEquals(0, result.duplicateCount)
        assertTrue(result.ignoredLines.isEmpty())
    }
}
