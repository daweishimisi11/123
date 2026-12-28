package com.av123.video.ui.screens.profile

import com.av123.video.data.playback.OfflineDownloadStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileQuickLogicTest {

    @Test
    fun resolveDownloadsBadge_onlyShowsForActiveOrFailedTasks() {
        val idleBadge = resolveDownloadsBadge(emptyList())
        assertEquals(DownloadsBadgeKind.NONE, idleBadge.kind)
        assertFalse(idleBadge.isVisible)

        val passiveTasks = listOf(
            OfflineDownloadStatus.PAUSED,
            OfflineDownloadStatus.COMPLETED,
            OfflineDownloadStatus.CANCELLED
        )
        val passiveBadge = resolveDownloadsBadge(passiveTasks)
        assertEquals(DownloadsBadgeKind.NONE, passiveBadge.kind)
        assertFalse(passiveBadge.isVisible)
    }

    @Test
    fun resolveDownloadsBadge_prioritizesDownloadingCountThenFailedCount() {
        val downloading = resolveDownloadsBadge(
            listOf(
                OfflineDownloadStatus.DOWNLOADING,
                OfflineDownloadStatus.FAILED,
                OfflineDownloadStatus.DOWNLOADING,
                OfflineDownloadStatus.PAUSED
            )
        )
        assertEquals(DownloadsBadge(DownloadsBadgeKind.IN_PROGRESS, 2), downloading)
        assertTrue(downloading.isVisible)

        val failedOnly = resolveDownloadsBadge(
            listOf(OfflineDownloadStatus.FAILED, OfflineDownloadStatus.COMPLETED)
        )
        assertEquals(DownloadsBadge(DownloadsBadgeKind.FAILED, 1), failedOnly)
        assertTrue(failedOnly.isVisible)
    }

    @Test
    fun formatQuickBadgeCount_formatsBoundariesCleanly() {
        assertEquals("", formatQuickBadgeCount(0))
        assertEquals("", formatQuickBadgeCount(-5))
        assertEquals("1", formatQuickBadgeCount(1))
        assertEquals("99", formatQuickBadgeCount(99))
        assertEquals("99+", formatQuickBadgeCount(100))
        assertEquals("100+", formatQuickBadgeCount(150, maxCount = 100))
    }
}
