package com.av123.video.data.prefs

import org.junit.Assert.assertEquals
import org.junit.Test

class BottomBarConfigTest {

    @Test
    fun `default config is 3 tabs with followed in middle`() {
        val config = DEFAULT_BOTTOM_BAR_CONFIG
        assertEquals(3, config.tabCount)
        assertEquals(listOf(BottomBarMiddleItem.FOLLOWED), config.middleItems)
    }

    @Test
    fun `parse and serialize round-trip for 3 and 4 tabs`() {
        val three = BottomBarConfig(
            tabCount = 3,
            primaryMiddle = BottomBarMiddleItem.HISTORY
        )
        assertEquals("3:history", serializeBottomBarConfig(three))
        val parsedThree = parseBottomBarConfig("3:history")
        assertEquals(3, parsedThree.tabCount)
        assertEquals(listOf(BottomBarMiddleItem.HISTORY), parsedThree.middleItems)

        val four = BottomBarConfig(
            tabCount = 4,
            primaryMiddle = BottomBarMiddleItem.FAVORITES,
            secondaryMiddle = BottomBarMiddleItem.FOLLOWED
        )
        assertEquals("4:favorites,followed", serializeBottomBarConfig(four))
        val parsedFour = parseBottomBarConfig("4:favorites,followed")
        assertEquals(4, parsedFour.tabCount)
        assertEquals(
            listOf(BottomBarMiddleItem.FAVORITES, BottomBarMiddleItem.FOLLOWED),
            parsedFour.middleItems
        )
    }

    @Test
    fun `parse falls back cleanly on blank, malformed, or duplicate inputs`() {
        assertEquals(DEFAULT_BOTTOM_BAR_CONFIG, parseBottomBarConfig(null))
        assertEquals(DEFAULT_BOTTOM_BAR_CONFIG, parseBottomBarConfig("   "))
        assertEquals(DEFAULT_BOTTOM_BAR_CONFIG, parseBottomBarConfig("bad"))
        assertEquals(DEFAULT_BOTTOM_BAR_CONFIG, parseBottomBarConfig("5:followed"))

        val deduped = parseBottomBarConfig("4:history,history")
        assertEquals(4, deduped.tabCount)
        assertEquals(
            listOf(BottomBarMiddleItem.HISTORY, BottomBarMiddleItem.FOLLOWED),
            deduped.middleItems
        )

        val missingSecond = parseBottomBarConfig("4:favorites")
        assertEquals(4, missingSecond.tabCount)
        assertEquals(
            listOf(BottomBarMiddleItem.FAVORITES, BottomBarMiddleItem.FOLLOWED),
            missingSecond.middleItems
        )
    }

    @Test
    fun `selecting duplicate middle item in 4-tab mode swaps order`() {
        val initial = BottomBarConfig(
            tabCount = 4,
            primaryMiddle = BottomBarMiddleItem.FOLLOWED,
            secondaryMiddle = BottomBarMiddleItem.HISTORY
        )
        val swappedByPrimary = initial.withPrimaryMiddle(BottomBarMiddleItem.HISTORY)
        assertEquals(
            listOf(BottomBarMiddleItem.HISTORY, BottomBarMiddleItem.FOLLOWED),
            swappedByPrimary.middleItems
        )
        val swappedBySecondary = initial.withSecondaryMiddle(BottomBarMiddleItem.FOLLOWED)
        assertEquals(
            listOf(BottomBarMiddleItem.HISTORY, BottomBarMiddleItem.FOLLOWED),
            swappedBySecondary.middleItems
        )
        assertEquals(
            listOf(BottomBarMiddleItem.HISTORY, BottomBarMiddleItem.FOLLOWED),
            initial.swapMiddleItems().middleItems
        )
    }
}
