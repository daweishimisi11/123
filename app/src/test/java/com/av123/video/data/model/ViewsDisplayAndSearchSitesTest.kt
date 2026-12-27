package com.av123.video.data.model

import com.av123.video.data.repository.SearchHistoryRepository
import com.av123.video.data.source.GURU_SITE_ID
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.ui.screens.search.resolveVisibleSearchSites
import org.junit.Assert.assertEquals
import org.junit.Test

class ViewsDisplayAndSearchSitesTest {

    @Test
    fun formatViewsDisplay_appendsChineseUnitWhenMissing() {
        assertEquals("", formatViewsDisplay("", 0L))
        assertEquals("340 次观看", formatViewsDisplay("340", 340L))
        assertEquals("20K 次观看", formatViewsDisplay("20K", 20_000L))
        assertEquals("98.4K 次观看", formatViewsDisplay("98.4K views", 98_400L))
        assertEquals("1,234 次观看", formatViewsDisplay("1,234 次观看", 1234L))
        assertEquals("1.5M 次观看", formatViewsDisplay("", 1_500_000L))
        assertEquals("1,234次观看", formatViewsDisplay("1,234次观看", 1234L))
    }

    @Test
    fun formatViewsCompact_stripsChineseAndEnglishUnitSuffixes() {
        assertEquals("", formatViewsCompact("", 0L))
        assertEquals("340", formatViewsCompact("340", 340L))
        assertEquals("20K", formatViewsCompact("20K", 20_000L))
        assertEquals("98.4K", formatViewsCompact("98.4K views", 98_400L))
        assertEquals("1,234", formatViewsCompact("1,234 次观看", 1234L))
        assertEquals("1,234", formatViewsCompact("1,234次观看", 1234L))
        assertEquals("5.8K", formatViewsCompact("5.8K 觀看", 5800L))
        assertEquals("1.5M", formatViewsCompact("", 1_500_000L))
    }

    @Test
    fun searchHistoryLimit_isExpandedTo100() {
        assertEquals(100, SearchHistoryRepository.MAX_HISTORY)
    }

    @Test
    fun resolveVisibleSearchSites_allowsAllBeforeSearchAndRestrictsAfterSearch() {
        val site123 = JsoupSiteConfig(id = DEFAULT_SITE_ID, displayName = "123av", shortBadge = "123")
        val siteLtx = JsoupSiteConfig(id = LTXJAV_SITE_ID, displayName = "LtxJav", shortBadge = "LTX")
        val siteGuru = JsoupSiteConfig(id = GURU_SITE_ID, displayName = "Guru", shortBadge = "Guru")
        val all = listOf(site123, siteLtx, siteGuru)

        // 搜索前：全部三站可切换
        assertEquals(
            listOf(DEFAULT_SITE_ID, LTXJAV_SITE_ID, GURU_SITE_ID),
            resolveVisibleSearchSites(all, GURU_SITE_ID, hasActiveQuery = false).map { it.id }
        )
        // 搜索后（123 / LTX）：仅保留默认聚类内部切换
        assertEquals(
            listOf(DEFAULT_SITE_ID, LTXJAV_SITE_ID),
            resolveVisibleSearchSites(all, DEFAULT_SITE_ID, hasActiveQuery = true).map { it.id }
        )
        assertEquals(
            listOf(DEFAULT_SITE_ID, LTXJAV_SITE_ID),
            resolveVisibleSearchSites(all, LTXJAV_SITE_ID, hasActiveQuery = true).map { it.id }
        )
        // 搜索后（Guru）：仅保留自身，禁止跨无重合站点切换
        assertEquals(
            listOf(GURU_SITE_ID),
            resolveVisibleSearchSites(all, GURU_SITE_ID, hasActiveQuery = true).map { it.id }
        )
    }
}
