package com.av123.video.ui.screens.favorites

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FavoritesNavigationTest {

    @Test
    fun noFilter_opensOverview() {
        assertNull(resolveFavoritesFilterFromRoute(null, null))
        assertNull(resolveFavoritesFilterFromRoute("", -1L))
        assertNull(resolveFavoritesFilterFromRoute("unknown", 1L))
    }

    @Test
    fun allAndUngroupedResolveToContentFilters() {
        assertEquals(
            FavoritesFilter.All,
            resolveFavoritesFilterFromRoute("all", null)
        )
        assertEquals(
            FavoritesFilter.Ungrouped,
            resolveFavoritesFilterFromRoute(" UNGROUPED ", -1L)
        )
    }

    @Test
    fun groupFilter_requiresPositiveGroupId() {
        assertEquals(
            FavoritesFilter.Group(42L),
            resolveFavoritesFilterFromRoute("group", 42L)
        )
        assertNull(resolveFavoritesFilterFromRoute("group", null))
        assertNull(resolveFavoritesFilterFromRoute("group", 0L))
        assertNull(resolveFavoritesFilterFromRoute("group", -3L))
    }
}
