package com.av123.video.data.tpdb

import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import org.junit.Assert.assertEquals
import org.junit.Test

class PerformanceAgeCalculatorTest {

    @Test
    fun computeAgeLabel_exactDatesBeforeAndOnBirthday() {
        assertEquals("25岁", PerformanceAgeCalculator.computeAgeLabel("1995-08-15", "2021-08-14"))
        assertEquals("26岁", PerformanceAgeCalculator.computeAgeLabel("1995-08-15", "2021-08-15"))
        assertEquals("26岁", PerformanceAgeCalculator.computeAgeLabel("1995-08-15", "2021-08-16"))
    }

    @Test
    fun computeAgeLabel_supportsSlashIsoMonthAndYearOnlyWithoutApproxSymbol() {
        assertEquals("26岁", PerformanceAgeCalculator.computeAgeLabel("1995-08-15", "2021/09/01"))
        assertEquals("26岁", PerformanceAgeCalculator.computeAgeLabel("1995-08-15", "2021-09-01T12:34:56Z"))
        assertEquals("26岁", PerformanceAgeCalculator.computeAgeLabel("1995-08-15", "2021-09"))
        assertEquals("25岁", PerformanceAgeCalculator.computeAgeLabel("1995-08-15", "2021-07"))
        assertEquals("26岁", PerformanceAgeCalculator.computeAgeLabel("1995-08-15", "2021"))
        assertEquals("26岁", PerformanceAgeCalculator.computeAgeLabel("1995", "2021-03-01"))
    }

    @Test
    fun computeAgeLabel_filtersOutOfRangeAndInvalid() {
        assertEquals("", PerformanceAgeCalculator.computeAgeLabel("2010-01-01", "2025-01-01"))
        assertEquals("", PerformanceAgeCalculator.computeAgeLabel("1920-01-01", "2025-01-01"))
        assertEquals("", PerformanceAgeCalculator.computeAgeLabel("", "2025-01-01"))
        assertEquals("", PerformanceAgeCalculator.computeAgeLabel("1995-01-01", ""))
        assertEquals("", PerformanceAgeCalculator.computeAgeLabel("bad", "2025-01-01"))
    }

    @Test
    fun extractVideoDateRaw_handlesUnifiedAndLegacyLabels() {
        val v1 = Video(
            id = "1",
            title = "t",
            category = "c",
            infoRows = listOf(VideoInfoRow("日期", "2024-05-01"))
        )
        val v2 = Video(
            id = "2",
            title = "t",
            category = "c",
            infoRows = listOf(VideoInfoRow("发布日期", "2023-11-02"))
        )
        val v3 = Video(
            id = "3",
            title = "t",
            category = "c",
            infoRows = listOf(VideoInfoRow("發布日期", "2022-03-14"))
        )
        assertEquals("2024-05-01", PerformanceAgeCalculator.extractVideoDateRaw(v1))
        assertEquals("2023-11-02", PerformanceAgeCalculator.extractVideoDateRaw(v2))
        assertEquals("2022-03-14", PerformanceAgeCalculator.extractVideoDateRaw(v3))
    }
}
