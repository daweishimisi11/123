package com.av123.video.ui.screens.favorites

import com.av123.video.data.model.FavoriteRecord
import com.av123.video.data.model.Video
import com.av123.video.data.playback.MediaStorageKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 多选与搜索过滤叠加时的纯逻辑：隐藏的已选项不能被“全选”状态或撤销恢复逻辑吞掉 */
class FavoritesSelectionTest {

    private fun record(id: String) = FavoriteRecord(
        video = Video(id = id, title = id, category = ""),
        favoritedAt = 1L
    )

    private fun key(id: String) = MediaStorageKeys.storageKey("123av", id)

    @Test
    fun `all visible selected ignores hidden selected extras`() {
        val visibleKeys = listOf(key("a"), key("b"))
        assertFalse(allVisibleFavoritesSelected(visibleKeys, setOf(key("a"))))
        assertTrue(allVisibleFavoritesSelected(visibleKeys, setOf(key("a"), key("b"), key("hidden"))))
        assertFalse(allVisibleFavoritesSelected(emptyList(), emptySet()))
    }

    @Test
    fun `toggle select all visible keeps hidden selections and only removes visible when deselecting`() {
        val visibleKeys = listOf(key("a"), key("b"))
        val selected = setOf(key("a"), key("b"), key("hidden"))

        val deselected = toggleSelectAllVisible(visibleKeys, selected)
        assertEquals(setOf(key("hidden")), deselected)

        val reselected = toggleSelectAllVisible(visibleKeys, setOf(key("hidden")))
        assertEquals(setOf(key("a"), key("b"), key("hidden")), reselected)
    }

    @Test
    fun `selected records in scope include hidden by search so undo can restore all`() {
        val a = record("a")
        val b = record("b")
        val hidden = record("hidden")
        val scoped = listOf(a, b, hidden)
        val selected = setOf(key("a"), key("hidden"))

        val deleted = selectedFavoriteRecordsInScope(scoped, selected)
        assertEquals(listOf(a, hidden), deleted)
    }
}
