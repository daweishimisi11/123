package com.av123.video.ui.screens.followed

import com.av123.video.data.repository.FollowedActress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowedMergeSheetTest {

    private fun actress(
        path: String,
        name: String = "Demo",
        japaneseName: String = "",
        primarySiteId: String = "123av",
        sitePaths: Map<String, String> = emptyMap(),
        siteAliasPaths: Map<String, List<String>> = emptyMap(),
        retiredPaths: Set<String> = emptySet()
    ) = FollowedActress(
        path = path,
        name = name,
        primarySiteId = primarySiteId,
        japaneseName = japaneseName,
        sitePaths = sitePaths,
        siteAliasPaths = siteAliasPaths,
        retiredPaths = retiredPaths
    )

    @Test
    fun `buildFollowedAliasEntries marks preferred and current page with preferred first`() {
        val target = actress(
            path = "/idol/suzu-mitake",
            primarySiteId = "ltxjav",
            sitePaths = mapOf("ltxjav" to "/idol/suzu-mitake"),
            siteAliasPaths = mapOf(
                "ltxjav" to listOf("/idol/nao-suzu-mitake", "/idol/suzu-mitake")
            )
        )

        val entries = buildFollowedAliasEntries(
            actress = target,
            siteId = "ltxjav",
            currentPath = "/idol/nao-suzu-mitake?page=2"
        )

        assertEquals(
            listOf("/idol/suzu-mitake", "/idol/nao-suzu-mitake"),
            entries.map { it.path }
        )
        assertTrue(entries[0].isPreferred)
        assertFalse(entries[0].isCurrentPage)
        assertFalse(entries[1].isPreferred)
        assertTrue(entries[1].isCurrentPage)
    }

    @Test
    fun `buildFollowedAliasEntries excludes retired paths and keeps single path neutral`() {
        val target = actress(
            path = "/idol/suzu-mitake",
            primarySiteId = "ltxjav",
            sitePaths = mapOf("ltxjav" to "/idol/suzu-mitake"),
            siteAliasPaths = mapOf(
                "ltxjav" to listOf("/idol/old-dead", "/idol/suzu-mitake")
            ),
            retiredPaths = setOf("/idol/old-dead")
        )

        val entries = buildFollowedAliasEntries(target, "ltxjav", null)

        assertEquals(listOf("/idol/suzu-mitake"), entries.map { it.path })
        assertTrue(entries.single().isPreferred)
        assertFalse(entries.single().isCurrentPage)
    }

    @Test
    fun `pickAliasSiteId returns first site with at least two live paths`() {
        val multi = actress(
            path = "/idol/suzu-mitake",
            primarySiteId = "ltxjav",
            sitePaths = mapOf("ltxjav" to "/idol/suzu-mitake"),
            siteAliasPaths = mapOf(
                "ltxjav" to listOf("/idol/suzu-mitake", "/idol/nao-suzu-mitake")
            )
        )
        assertEquals("ltxjav", pickAliasSiteId(multi))

        val single = actress(
            path = "/idol/suzu-mitake",
            primarySiteId = "ltxjav",
            sitePaths = mapOf("ltxjav" to "/idol/suzu-mitake")
        )
        assertNull(pickAliasSiteId(single))
    }

    @Test
    fun `filterMergeTargetActresses excludes source and filters by name japanese name or path`() {
        val source = actress(path = "/cn/actresses/a", name = "Alice")
        val bob = actress(path = "/cn/actresses/b", name = "Bob", japaneseName = "ボブ")
        val carol = actress(path = "/idol/carol", name = "Carol", primarySiteId = "ltxjav")
        val all = listOf(source, bob, carol)

        assertEquals(listOf(bob, carol), filterMergeTargetActresses(all, source.path, ""))
        assertEquals(listOf(bob), filterMergeTargetActresses(all, source.path, "ボブ"))
        assertEquals(listOf(carol), filterMergeTargetActresses(all, source.path, "IDOL/CAROL"))
        assertTrue(filterMergeTargetActresses(listOf(source), source.path, "").isEmpty())
    }
}
