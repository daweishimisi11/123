package com.av123.video.ui.screens.profile

import org.junit.Assert.assertEquals
import org.junit.Test

class FavoritesStripLayoutTest {

    @Test
    fun noContent_showsEmptyCard() {
        assertEquals(
            FavoritesStripLayout.EMPTY,
            resolveFavoritesStripLayout(totalCards = 1, hasAnyContent = false)
        )
    }

    @Test
    fun onlyAllCard_fillsFullWidth() {
        assertEquals(
            FavoritesStripLayout.SINGLE_FULL_WIDTH,
            resolveFavoritesStripLayout(totalCards = 1, hasAnyContent = true)
        )
    }

    @Test
    fun oneGroup_usesTwoEqualColumns() {
        assertEquals(
            FavoritesStripLayout.TWO_COLUMN,
            resolveFavoritesStripLayout(totalCards = 2, hasAnyContent = true)
        )
    }

    @Test
    fun multipleGroups_scrollHorizontally() {
        assertEquals(
            FavoritesStripLayout.HORIZONTAL_ROW,
            resolveFavoritesStripLayout(totalCards = 3, hasAnyContent = true)
        )
        assertEquals(
            FavoritesStripLayout.HORIZONTAL_ROW,
            resolveFavoritesStripLayout(totalCards = 12, hasAnyContent = true)
        )
    }

    @Test
    fun downloadBadge_onlyShownWhenActiveOrFailed() {
        val idle = ProfileDownloadBadge(activeCount = 0, failedCount = 0)
        assertEquals(false, idle.hasBadge)
        assertEquals(false, idle.hasFailure)

        val active = ProfileDownloadBadge(activeCount = 2, failedCount = 0)
        assertEquals(true, active.hasBadge)
        assertEquals(2, active.total)
        assertEquals(false, active.hasFailure)

        val failed = ProfileDownloadBadge(activeCount = 1, failedCount = 1)
        assertEquals(2, failed.total)
        assertEquals(true, failed.hasFailure)
    }
}
