package com.av123.video.ui.screens.followed

import com.av123.video.data.model.Video
import com.av123.video.data.repository.FollowedActress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowedSplitLogicTest {

    private fun actress(path: String, name: String = path, ja: String = "", unread: Boolean = false) =
        FollowedActress(
            path = path,
            name = name,
            japaneseName = ja,
            hasUnreadUpdate = unread
        )

    private fun video(id: String, code: String = "") =
        Video(id = id, title = "Title $id", category = "cat", code = code)

    @Test
    fun `resolveFollowedRailSelection defaults to first actress without unread and AllUpdates with unread`() {
        val a = actress("/a")
        val b = actress("/b")
        val bUnread = actress("/b", unread = true)

        assertNull(resolveFollowedRailSelection(emptyList(), null))
        assertEquals(FollowedRailSelection.Actress("/a"), resolveFollowedRailSelection(listOf(a, b), null))
        assertEquals(FollowedRailSelection.AllUpdates, resolveFollowedRailSelection(listOf(a, bUnread), null))
    }

    @Test
    fun `resolveFollowedRailSelection falls back cleanly when unread cleared or actress removed`() {
        val a = actress("/a")
        val b = actress("/b")
        val bUnread = actress("/b", unread = true)

        // AllUpdates clears down to first actress once no unread remain
        assertEquals(
            FollowedRailSelection.Actress("/a"),
            resolveFollowedRailSelection(listOf(a, b), FollowedRailSelection.AllUpdates)
        )
        // Selected actress removed while unread exists -> AllUpdates
        assertEquals(
            FollowedRailSelection.AllUpdates,
            resolveFollowedRailSelection(listOf(a, bUnread), FollowedRailSelection.Actress("/removed"))
        )
        // Selected actress removed with no unread -> first actress
        assertEquals(
            FollowedRailSelection.Actress("/a"),
            resolveFollowedRailSelection(listOf(a, b), FollowedRailSelection.Actress("/removed"))
        )
        // Valid selection preserved even when unread exists
        assertEquals(
            FollowedRailSelection.Actress("/a"),
            resolveFollowedRailSelection(listOf(a, bUnread), FollowedRailSelection.Actress("/a"))
        )
    }

    @Test
    fun `extractNewVideos detects only genuinely new videos by id and normalized code`() {
        val prev = listOf(video("1", "ABC-123"), video("2", "DEF-456"))
        val curr = listOf(video("3", "abc-123-uncensored"), video("4", "GHI-789"), video("2", "DEF-456"))
        val added = extractNewVideos(prev, curr)
        assertEquals(listOf("4"), added.map { it.id })
        assertTrue(extractNewVideos(curr, emptyList()).isEmpty())
        assertEquals(curr, extractNewVideos(emptyList(), curr))
    }

    @Test
    fun `mergeUniqueVideos preserves order and deduplicates by code`() {
        val existing = listOf(video("1", "ABC-001"), video("2", "DEF-002"))
        val incoming = listOf(video("3", "abc_001"), video("4", "GHI-003"))
        val merged = mergeUniqueVideos(existing, incoming)
        assertEquals(listOf("1", "2", "4"), merged.map { it.id })
    }

    @Test
    fun `buildAllUpdatesFeed prefers session diff, falls back to cached head, deduplicates across actresses`() {
        val a = actress("/a", ja = "三上悠亜", unread = true)
        val b = actress("/b", ja = "森沢カナ", unread = true)
        val c = actress("/c", ja = "橋本ありな", unread = false)

        val feedA = ActressFeedState(videos = listOf(video("a1", "AAA-001"), video("a2", "AAA-002")))
        val feedB = ActressFeedState(
            videos = listOf(
                video("b0", "AAA-001"), // co-starred duplicate
                video("b1", "BBB-001"),
                video("b2", "BBB-002"),
                video("b3", "BBB-003"),
                video("b4", "BBB-004"),
                video("b5", "BBB-005")
            )
        )
        val feedC = ActressFeedState(videos = listOf(video("c1", "CCC-001")))

        val updates = buildAllUpdatesFeed(
            actresses = listOf(a, b, c),
            feeds = mapOf("/a" to feedA, "/b" to feedB, "/c" to feedC),
            newVideosByPath = mapOf("/a" to listOf(video("a1", "AAA-001"))),
            fallbackPerUnread = 4
        )
        // /a uses exact diff (a1); /b uses first 4 cached skipping dup AAA-001 (b1, b2, b3); /c ignored
        assertEquals(listOf("a1", "b1", "b2", "b3"), updates.map { it.video.id })
        assertEquals(listOf("/a", "/b", "/b", "/b"), updates.map { it.actress.path })
    }

    @Test
    fun `resolveFollowedRailName prefers stripped Japanese name and falls back to primary name`() {
        assertEquals("三上悠亜", resolveFollowedRailName(actress("/a", name = "Yua Mikami", ja = "三上悠亜（鬼頭桃菜）")))
        assertEquals("Yua Mikami", resolveFollowedRailName(actress("/b", name = "Yua Mikami", ja = "")))
    }
}
