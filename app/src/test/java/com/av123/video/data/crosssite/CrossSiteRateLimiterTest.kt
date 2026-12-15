package com.av123.video.data.crosssite

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
