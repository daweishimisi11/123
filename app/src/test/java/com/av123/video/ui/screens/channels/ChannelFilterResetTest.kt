package com.av123.video.ui.screens.channels

import com.av123.video.data.model.FilterGroup
import com.av123.video.data.model.FilterOption
import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelFilterResetTest {

    private val filters = listOf(
        FilterGroup(
            key = "type",
            label = "类型",
            options = listOf(FilterOption("", "全部"), FilterOption("censored", "有码"))
        ),
        FilterGroup(
            key = "sort",
            label = "排序",
            options = listOf(
                FilterOption("release_date", "发布日期"),
                FilterOption("hot", "热门")
            ),
            selectedValue = "release_date"
        )
    )

    @Test
    fun buildResetFilterSelections_resetsFiltersButKeepsCurrentSort() {
        val result = buildResetFilterSelections(
            filters = filters,
            currentSelections = mapOf("type" to "censored", "sort" to "hot", "q" to "abc"),
            searchKey = "q"
        )
        assertEquals("", result["type"])
        assertEquals("hot", result["sort"])
        assertEquals("", result["q"])
    }

    @Test
    fun buildResetFilterSelections_keepsSortDefaultWhenNotSelected() {
        val result = buildResetFilterSelections(
            filters = filters,
            currentSelections = emptyMap(),
            searchKey = null
        )
        assertEquals("", result["type"])
        assertEquals("release_date", result["sort"])
    }
}
