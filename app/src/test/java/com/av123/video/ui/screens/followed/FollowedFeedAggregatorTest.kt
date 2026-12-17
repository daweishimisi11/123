package com.av123.video.ui.screens.followed

import com.av123.video.data.model.Video
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

class FollowedFeedAggregatorTest {

    private fun video(id: String, code: String = ""): Video =
        Video(id = id, code = code, title = id, category = "")

    @Test
    fun `dual paths deduplicate by normalized code and keep preferred order first`() = runBlocking {
        val requested = Collections.synchronizedList(mutableListOf<String>())
        val result = aggregateSiteFeeds(
            paths = listOf("/idol/alias/", "/idol/preferred?page=2"),
            preferredPath = "/idol/preferred?page=2"
        ) { path ->
            requested += path
            when (path) {
                "/idol/preferred" -> AliasPathFetchOutcome.Success(
                    listOf(video("p1", "ABC-001"), video("p2", "ABC-002"))
                )
                "/idol/alias" -> AliasPathFetchOutcome.Success(
                    listOf(
                        video("a1", "abc-001"),
                        video("a2", "abc-003"),
                        video("raw-id", "")
                    )
                )
                else -> AliasPathFetchOutcome.TransientError
            }
        }

        assertEquals(setOf("/idol/preferred", "/idol/alias"), requested.toSet())
        assertEquals(listOf("/idol/preferred", "/idol/alias"), result.successfulPaths)
        assertEquals(listOf("p1", "p2", "a2", "raw-id"), result.videos.map { it.id })
        assertTrue(result.succeeded)
        assertFalse(result.allNotFound)
        assertFalse(result.allTransientFailed)
        assertTrue(result.deadPaths.isEmpty())
        assertTrue(result.redirectedPaths.isEmpty())
        assertNull(result.nonEmptyPreferredCandidate)
    }

    @Test
    fun `not found alias records dead path while preferred success keeps feed`() = runBlocking {
        val result = aggregateSiteFeeds(
            paths = listOf("/idol/preferred", "/idol/dead"),
            preferredPath = "/idol/preferred"
        ) { path ->
            when (path) {
                "/idol/preferred" -> AliasPathFetchOutcome.Success(listOf(video("v1", "V-001")))
                "/idol/dead" -> AliasPathFetchOutcome.NotFound
                else -> AliasPathFetchOutcome.TransientError
            }
        }

        assertTrue(result.succeeded)
        assertEquals(listOf("/idol/dead"), result.deadPaths)
        assertFalse(result.allNotFound)
        assertEquals(listOf("v1"), result.videos.map { it.id })
        assertEquals(listOf("/idol/preferred"), result.successfulPaths)
    }

    @Test
    fun `all paths not found marks allNotFound and returns no videos`() = runBlocking {
        val result = aggregateSiteFeeds(
            paths = listOf("/idol/a", "/idol/b"),
            preferredPath = "/idol/a"
        ) { AliasPathFetchOutcome.NotFound }

        assertFalse(result.succeeded)
        assertTrue(result.allNotFound)
        assertFalse(result.allTransientFailed)
        assertEquals(listOf("/idol/a", "/idol/b"), result.deadPaths)
        assertTrue(result.videos.isEmpty())
    }

    @Test
    fun `all transient errors mark allTransientFailed and never mark dead paths`() = runBlocking {
        val result = aggregateSiteFeeds(
            paths = listOf("/idol/a", "/idol/b"),
            preferredPath = "/idol/a"
        ) { path ->
            if (path == "/idol/a") {
                AliasPathFetchOutcome.TransientError
            } else {
                throw IllegalStateException("parse failure")
            }
        }

        assertFalse(result.succeeded)
        assertTrue(result.allTransientFailed)
        assertFalse(result.allNotFound)
        assertTrue(result.deadPaths.isEmpty())
        assertTrue(result.videos.isEmpty())
    }

    @Test
    fun `redirected final path is recorded only when normalized path differs`() = runBlocking {
        val result = aggregateSiteFeeds(
            paths = listOf("/idol/old", "/idol/same"),
            preferredPath = "/idol/old"
        ) { path ->
            when (path) {
                "/idol/old" -> AliasPathFetchOutcome.Success(
                    videos = listOf(video("v1", "V-001")),
                    finalRelativePath = "/idol/new/?from=old"
                )
                "/idol/same" -> AliasPathFetchOutcome.Success(
                    videos = listOf(video("v2", "V-002")),
                    finalRelativePath = "/idol/same"
                )
                else -> AliasPathFetchOutcome.TransientError
            }
        }

        assertEquals(mapOf("/idol/old" to "/idol/new"), result.redirectedPaths)
        assertTrue(result.succeeded)
    }

    @Test
    fun `empty preferred shell promotes first non empty alias candidate`() = runBlocking {
        val result = aggregateSiteFeeds(
            paths = listOf("/idol/shell", "/idol/empty-alias", "/idol/real"),
            preferredPath = "/idol/shell"
        ) { path ->
            when (path) {
                "/idol/shell" -> AliasPathFetchOutcome.Success(emptyList(), "/idol/shell")
                "/idol/empty-alias" -> AliasPathFetchOutcome.Success(emptyList(), "/idol/empty-alias")
                "/idol/real" -> AliasPathFetchOutcome.Success(listOf(video("v1", "V-001")), "/idol/real")
                else -> AliasPathFetchOutcome.TransientError
            }
        }

        assertTrue(result.succeeded)
        assertEquals("/idol/real", result.nonEmptyPreferredCandidate)
        assertEquals(listOf("v1"), result.videos.map { it.id })
        assertTrue(result.deadPaths.isEmpty())
    }

    @Test
    fun `non empty preferred does not produce promotion candidate`() = runBlocking {
        val result = aggregateSiteFeeds(
            paths = listOf("/idol/preferred", "/idol/alias"),
            preferredPath = "/idol/preferred"
        ) { path ->
            when (path) {
                "/idol/preferred" -> AliasPathFetchOutcome.Success(listOf(video("v1", "V-001")))
                "/idol/alias" -> AliasPathFetchOutcome.Success(listOf(video("v2", "V-002")))
                else -> AliasPathFetchOutcome.TransientError
            }
        }

        assertNull(result.nonEmptyPreferredCandidate)
    }

    @Test
    fun `single creator aliases are limited to two concurrent fetches`() = runBlocking {
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        val result = aggregateSiteFeeds(
            paths = listOf("/idol/0", "/idol/1", "/idol/2", "/idol/3"),
            preferredPath = "/idol/0"
        ) { path ->
            val now = active.incrementAndGet()
            maxActive.updateAndGet { maxOf(it, now) }
            delay(20)
            active.decrementAndGet()
            AliasPathFetchOutcome.Success(listOf(video("v-$path", "CODE-${path.substringAfterLast('/')}")))
        }

        assertTrue(result.succeeded)
        assertEquals(4, result.videos.size)
        assertTrue("maxActive=${maxActive.get()}", maxActive.get() <= 2)
    }
}
