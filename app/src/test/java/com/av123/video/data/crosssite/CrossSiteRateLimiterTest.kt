package com.av123.video.data.crosssite

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class CrossSiteRateLimiterTest {

    @Test
    fun `dedup does not hang when limiter scope is already cancelled`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        scope.cancel()
        val limiter = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope)

        val outcome = runCatching {
            withTimeout(1_000L) {
                limiter.dedup("cover:k") { "value" }
            }
        }

        val error = outcome.exceptionOrNull()
        assertTrue("应快速失败而不是等待超时: $error", error != null)
        assertTrue(error is CancellationException)
        assertFalse(error is kotlinx.coroutines.TimeoutCancellationException)
    }

    @Test
    fun `singleFlight does not hang when limiter scope is already cancelled`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        scope.cancel()
        val limiter = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope)

        val outcome = runCatching {
            withTimeout(1_000L) {
                limiter.singleFlight("peer-detail:123av:SNOS-461") { "value" }
            }
        }

        val error = outcome.exceptionOrNull()
        assertTrue("应快速失败而不是等待超时: $error", error != null)
        assertTrue(error is CancellationException)
        assertFalse(error is kotlinx.coroutines.TimeoutCancellationException)
    }

    @Test
    fun `singleFlight merges concurrent calls without occupying concurrency permit`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            // maxConcurrency = 1：若 singleFlight 占用并发许可，下面的 pace 会一直阻塞直到放行
            val limiter = CrossSiteRateLimiter(maxConcurrency = 1, minIntervalMs = 0L, scope = scope)
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val executions = AtomicInteger(0)
            val flight = async(Dispatchers.Default) {
                limiter.singleFlight("flight") {
                    executions.incrementAndGet()
                    started.complete(Unit)
                    release.await()
                    "flight-result"
                }
            }
            withTimeout(3_000L) { started.await() }

            val paced = withTimeout(2_000L) { limiter.pace { "paced-result" } }
            assertEquals("paced-result", paced)

            val second = async(Dispatchers.Default) {
                limiter.singleFlight("flight") { "should-not-run" }
            }
            delay(100)
            release.complete(Unit)
            assertEquals("flight-result", flight.await())
            assertEquals("flight-result", second.await())
            assertEquals(1, executions.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `singleFlight outer with pace inner does not deadlock`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val limiter = CrossSiteRateLimiter(maxConcurrency = 1, minIntervalMs = 0L, scope = scope)
            val results = withTimeout(3_000L) {
                limiter.singleFlight("probe") {
                    (1..3).map { limiter.pace { it } }
                }
            }
            assertEquals(listOf(1, 2, 3), results)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `pace enforces minimum interval between consecutive requests`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val limiter = CrossSiteRateLimiter(
                maxConcurrency = 2,
                minIntervalMs = 350L,
                clockMs = { testScheduler.currentTime },
                scope = scope
            )
            val timestamps = mutableListOf<Long>()
            repeat(3) {
                limiter.pace { timestamps += testScheduler.currentTime }
            }
            assertEquals(3, timestamps.size)
            assertTrue(timestamps[1] - timestamps[0] >= 350L)
            assertTrue(timestamps[2] - timestamps[1] >= 350L)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `pace enforces max concurrency`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val active = AtomicInteger(0)
            val maxActive = AtomicInteger(0)
            val gate = CompletableDeferred<Unit>()
            val jobs = (1..6).map {
                async(Dispatchers.Default) {
                    limiter.pace {
                        val now = active.incrementAndGet()
                        maxActive.updateAndGet { prev -> maxOf(prev, now) }
                        gate.await()
                        active.decrementAndGet()
                    }
                }
            }
            withTimeout(3_000L) {
                while (active.get() < 2) delay(10)
            }
            delay(100)
            assertEquals(2, maxActive.get())
            gate.complete(Unit)
            jobs.awaitAll()
            assertEquals(0, active.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `dedup still enforces single flight and pace for legacy callers`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val executions = AtomicInteger(0)
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val first = async(Dispatchers.Default) {
                limiter.dedup("legacy-key") {
                    executions.incrementAndGet()
                    started.complete(Unit)
                    release.await()
                    "legacy"
                }
            }
            withTimeout(3_000L) { started.await() }
            val second = async(Dispatchers.Default) { limiter.dedup("legacy-key") { "other" } }
            delay(100)
            release.complete(Unit)
            assertEquals("legacy", first.await())
            assertEquals("legacy", second.await())
            assertEquals(1, executions.get())
        } finally {
            scope.cancel()
        }
    }
}
