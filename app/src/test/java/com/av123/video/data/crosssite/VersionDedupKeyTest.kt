package com.av123.video.data.crosssite

import com.av123.video.data.model.DEFAULT_SITE_ID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/** 07-version-dedup：in-flight key 与缓存 key 同构，方向无关且并发只跑一次 */
@OptIn(ExperimentalCoroutinesApi::class)
class VersionDedupKeyTest {

    @Test
    fun `dedup key contains peer and video id only`() {
        val key = CrossSiteVersionResolver.versionProbeDedupKey(DEFAULT_SITE_ID, "snos-461")
        assertEquals("version:123av:snos-461", key)
        assertTrue(!key.contains("ltxjav"))
        assertTrue(key == CrossSiteVersionResolver.versionProbeDedupKey(DEFAULT_SITE_ID, "snos-461"))
    }

    @Test
    fun `concurrent probes with same peer and video id execute only once`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val limiter = CrossSiteRateLimiter(maxConcurrency = 3, minIntervalMs = 0L, scope = scope)
            val blockStarted = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val executions = AtomicInteger(0)

            val jobs = listOf("A→B", "B→A").map { direction ->
                async {
                    limiter.singleFlight(
                        CrossSiteVersionResolver.versionProbeDedupKey(DEFAULT_SITE_ID, "snos-461")
                    ) {
                        executions.incrementAndGet()
                        blockStarted.complete(Unit)
                        release.await()
                        direction
                    }
                }
            }
            // 先调度两个并发协程进入 singleFlight（第 2 个挂起在 inFlight.await）及首个后台块启动，再放行
            runCurrent()
            withTimeout(5_000L) { blockStarted.await() }
            release.complete(Unit)
            val results = jobs.awaitAll()

            assertEquals(1, executions.get())
            assertEquals(listOf("A→B", "A→B"), results)
            assertTrue("A→B" in results || "B→A" in results)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `sequential singleFlight after completion or failure does not reuse completed slot`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val key = CrossSiteVersionResolver.versionProbeDedupKey(DEFAULT_SITE_ID, "snos-461")
            repeat(100) { round ->
                val failResult = runCatching {
                    limiter.singleFlight(key) {
                        throw IOException("transient-$round")
                    }
                }
                assertTrue("第 $round 轮失败应透传最新异常", failResult.isFailure)

                val ok = limiter.singleFlight(key) { "ok-$round" }
                assertEquals("第 $round 轮异常后的重试不得命中已失效 inFlight 槽位", "ok-$round", ok)
            }
        } finally {
            scope.cancel()
        }
    }
}
