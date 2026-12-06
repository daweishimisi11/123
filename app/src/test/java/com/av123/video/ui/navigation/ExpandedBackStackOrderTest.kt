package com.av123.video.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpandedBackStackOrderTest {

    @Test
    fun syncExpandedPaneEntry_preservesCrossPanePushAndPopOrder() {
        var order = emptyList<PaneBackEntry>()

        order = syncExpandedPaneEntry(order, ExpandedPane.DETAIL, "detail-a")
        assertEquals(
            listOf(PaneBackEntry(ExpandedPane.DETAIL, "detail-a")),
            order
        )

        order = syncExpandedPaneEntry(order, ExpandedPane.LIST, "channel-actress")
        assertEquals(
            listOf(
                PaneBackEntry(ExpandedPane.DETAIL, "detail-a"),
                PaneBackEntry(ExpandedPane.LIST, "channel-actress")
            ),
            order
        )

        order = syncExpandedPaneEntry(order, ExpandedPane.DETAIL, "detail-b")
        assertEquals(
            listOf(
                PaneBackEntry(ExpandedPane.DETAIL, "detail-a"),
                PaneBackEntry(ExpandedPane.LIST, "channel-actress"),
                PaneBackEntry(ExpandedPane.DETAIL, "detail-b")
            ),
            order
        )

        // 从 detail-b 返回到 detail-a，仅弹出 detail-b，保留左侧 channel-actress 相对顺序
        order = syncExpandedPaneEntry(order, ExpandedPane.DETAIL, "detail-a")
        assertEquals(
            listOf(
                PaneBackEntry(ExpandedPane.DETAIL, "detail-a"),
                PaneBackEntry(ExpandedPane.LIST, "channel-actress")
            ),
            order
        )
    }

    @Test
    fun syncExpandedPaneEntry_prunesPoppedEntriesAndClearsOnTopLevelOrEmpty() {
        val initial = listOf(
            PaneBackEntry(ExpandedPane.LIST, "channel-1"),
            PaneBackEntry(ExpandedPane.DETAIL, "detail-a"),
            PaneBackEntry(ExpandedPane.LIST, "channel-2")
        )

        val poppedListToFirst = syncExpandedPaneEntry(initial, ExpandedPane.LIST, "channel-1")
        assertEquals(
            listOf(
                PaneBackEntry(ExpandedPane.LIST, "channel-1"),
                PaneBackEntry(ExpandedPane.DETAIL, "detail-a")
            ),
            poppedListToFirst
        )

        val backToTopLevel = syncExpandedPaneEntry(poppedListToFirst, ExpandedPane.LIST, null)
        assertEquals(
            listOf(PaneBackEntry(ExpandedPane.DETAIL, "detail-a")),
            backToTopLevel
        )

        val detailClosed = syncExpandedPaneEntry(backToTopLevel, ExpandedPane.DETAIL, null)
        assertTrue(detailClosed.isEmpty())
    }

    @Test
    fun shouldShowPaneCloseButton_onlyTrueWhenPreviousIsPaneEmpty() {
        assertTrue(shouldShowPaneCloseButton(Routes.PANE_EMPTY))
        assertFalse(shouldShowPaneCloseButton(Routes.DETAIL))
        assertFalse(shouldShowPaneCloseButton(null))
    }
}
