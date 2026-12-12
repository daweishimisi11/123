package com.av123.video.data.crosssite

import com.av123.video.data.model.DEFAULT_SITE_ID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 07-version-dedup：in-flight key 与缓存 key 同构，方向无关且并发只跑一次 */
class VersionDedupKeyTest {

    @Test
    fun `dedup key contains peer and video id only`() {
        val key = CrossSiteVersionResolver.versionProbeDedupKey(DEFAULT_SITE_ID, "snos-461")
        assertEquals("version:123av:snos-461", key)
        assertTrue(!key.contains("ltxjav"))
        assertTrue(key == CrossSiteVersionResolver.versionProbeDedupKey(DEFAULT_SITE_ID, "snos-461"))
    }

    @Test
    fun `concurrent probes with same peer and video id execute only once`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val limiter = CrossSiteRateLimiter(maxConcurrency = 3, minIntervalMs = 0L, scope = scope)
            val blockStarted = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            var executions = 0

            val jobs = listOf("A→B", "B→A").map { direction ->
                async(Dispatchers.Default) {
                    limiter.dedup(
                        CrossSiteVersionResolver.versionProbeDedupKey(DEFAULT_SITE_ID, "snos-461")
                    ) {
                        executions += 1
                        blockStarted.complete(Unit)
                        release.await()
                        direction
                    }
                }
            }
            withTimeout(5_000L) { blockStarted.await() }
            release.complete(Unit)
            val results = jobs.awaitAll()

            assertEquals(1, executions)
            assertTrue("A→B" in results || "B→A" in results)
        } finally {
            scope.cancel()
        }
    }
}
