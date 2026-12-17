package com.av123.video.ui.screens.followed

import com.av123.video.ui.components.moveItemInList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class FollowGroupSortSheetTest {

    @Test
    fun `moveItemInList swaps positions and ignores invalid moves`() {
        val original = listOf("A", "B", "C", "D")

        assertEquals(listOf("B", "A", "C", "D"), moveItemInList(original, 0, 1))
        assertEquals(listOf("A", "D", "B", "C"), moveItemInList(original, 3, 1))
        assertEquals(listOf("A", "C", "D", "B"), moveItemInList(original, 1, 3))

        assertSame(original, moveItemInList(original, 1, 1))
        assertSame(original, moveItemInList(original, -1, 1))
        assertSame(original, moveItemInList(original, 0, 4))
        assertEquals(listOf("A", "B", "C", "D"), original)
    }
}
