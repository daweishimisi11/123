package com.av123.video.ui.screens.favorites

import org.junit.Assert.assertEquals
import org.junit.Test

class FavoritesRouteFilterTest {

    @Test
    fun parse_nullOrBlankWithoutGroup_returnsNullOverview() {
        assertEquals(null, parseFavoritesRouteFilter(null, null))
        assertEquals(null, parseFavoritesRouteFilter("", null))
        assertEquals(null, parseFavoritesRouteFilter("   ", null))
        assertEquals(FavoritesDestination.Overview, initialFavoritesDestination(null, null))
        assertEquals(FavoritesDestination.Overview, initialFavoritesDestination("", null))
    }

    @Test
    fun parse_knownFilters_mapsToMatchingContentDestination() {
        assertEquals(FavoritesFilter.All, parseFavoritesRouteFilter("all", null))
        assertEquals(FavoritesFilter.Ungrouped, parseFavoritesRouteFilter("ungrouped", null))
        assertEquals(
            FavoritesFilter.Group(42L),
            parseFavoritesRouteFilter("group", 42L)
        )
        assertEquals(
            FavoritesDestination.Content(FavoritesFilter.Group(42L)),
            initialFavoritesDestination("group", 42L)
        )
    }

    @Test
    fun parse_groupIdAloneOrCaseWhitespaceStillResolves() {
        assertEquals(FavoritesFilter.Group(7L), parseFavoritesRouteFilter(null, 7L))
        assertEquals(FavoritesFilter.Group(8L), parseFavoritesRouteFilter(" GROUP ", 8L))
        assertEquals(FavoritesFilter.All, parseFavoritesRouteFilter("ALL", null))
    }

    @Test
    fun parse_invalidGroupOrUnknownFilter_fallsBackSafely() {
        assertEquals(null, parseFavoritesRouteFilter("group", null))
        assertEquals(null, parseFavoritesRouteFilter("group", 0L))
        assertEquals(null, parseFavoritesRouteFilter("group", -3L))
        assertEquals(null, parseFavoritesRouteFilter("unknown_filter", 99L))
        assertEquals(FavoritesDestination.Overview, initialFavoritesDestination("group", 0L))
        assertEquals(FavoritesDestination.Overview, initialFavoritesDestination("bad", 99L))
    }

    @Test
    fun encodeAndParse_roundTripPreservesFilter() {
        val cases = listOf<FavoritesFilter?>(
            null,
            FavoritesFilter.All,
            FavoritesFilter.Ungrouped,
            FavoritesFilter.Group(123L)
        )
        cases.forEach { filter ->
            val parsed = parseFavoritesRouteFilter(
                filter = encodeFavoritesRouteFilter(filter),
                groupId = encodeFavoritesRouteGroupId(filter).toLongOrNull()
            )
            assertEquals(filter, parsed)
        }
    }
}
