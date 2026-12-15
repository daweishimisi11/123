package com.av123.video

import com.av123.video.data.db.runLegacyMigrationSafely
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R7：启动期 appScope 长期协程的异常必须被收敛记录，不得冒泡为未捕获异常导致进程崩溃；
 * CancellationException 必须继续传播，不得当作业务失败上报。
 */
class StartupCoroutineSafetyTest {

    @Test
    fun launchStartupTask_nonCancellationFailure_isCapturedAndLogged() = runTest {
        val reported = mutableListOf<Pair<String, Throwable>>()
        val uncaught = mutableListOf<Throwable>()
        val scope = CoroutineScope(
            SupervisorJob() +
                Dispatchers.Unconfined +
                CoroutineExceptionHandler { _, t -> uncaught += t }
        )

        val job = scope.launchStartupTask(
            tag = "test-startup-task",
            onError = { tag, error -> reported += tag to error }
        ) {
            throw IllegalStateException("startup boom")
        }
        yield()

        assertTrue(uncaught.isEmpty())
        assertTrue(job.isCompleted)
        assertFalse(job.isCancelled)
        assertEquals(1, reported.size)
        assertEquals("test-startup-task", reported.single().first)
        assertTrue(reported.single().second is IllegalStateException)
        assertEquals("startup boom", reported.single().second.message)
    }

    @Test
    fun launchStartupTask_cancellation_propagatesWithoutReportingFailure() = runTest {
        val reported = mutableListOf<Pair<String, Throwable>>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

        val job = scope.launchStartupTask(
            tag = "test-cancel",
            onError = { tag, error -> reported += tag to error }
        ) {
            throw CancellationException("cancelled")
        }
        yield()

        assertTrue(reported.isEmpty())
        assertTrue(job.isCancelled)
    }

    @Test
    fun startupExceptionHandler_capturesEscapedException() = runTest {
        val reported = mutableListOf<Pair<String, Throwable>>()
        val scope = CoroutineScope(
            SupervisorJob() +
                Dispatchers.Unconfined +
                startupExceptionHandler { tag, error -> reported += tag to error }
        )

        scope.launch {
            throw IllegalStateException("escaped")
        }
        yield()

        assertEquals(1, reported.size)
        assertTrue(reported.single().second is IllegalStateException)
    }

    @Test
    fun runLegacyMigrationSafely_failureIsCapturedAndRetrySucceeds() = runTest {
        val errors = mutableListOf<Throwable>()
        var attempts = 0

        val first = runLegacyMigrationSafely(
            migrate = {
                attempts++
                throw IllegalStateException("migration failed")
            },
            onError = { errors += it }
        )
        assertFalse(first)
        assertEquals(1, attempts)
        assertEquals(1, errors.size)
        assertTrue(errors.single() is IllegalStateException)

        // 失败未写完成标记，下次启动重试可成功
        val second = runLegacyMigrationSafely(
            migrate = { attempts++ },
            onError = { errors += it }
        )
        assertTrue(second)
        assertEquals(2, attempts)
        assertEquals(1, errors.size)
    }

    @Test
    fun runLegacyMigrationSafely_success_returnsTrueWithoutError() = runTest {
        val errors = mutableListOf<Throwable>()
        var ran = false

        val result = runLegacyMigrationSafely(
            migrate = { ran = true },
            onError = { errors += it }
        )

        assertTrue(result)
        assertTrue(ran)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun runLegacyMigrationSafely_cancellation_propagatesAndNotReportedAsFailure() = runTest {
        val errors = mutableListOf<Throwable>()
        var thrown: CancellationException? = null

        try {
            runLegacyMigrationSafely(
                migrate = { throw CancellationException("migration cancelled") },
                onError = { errors += it }
            )
        } catch (e: CancellationException) {
            thrown = e
        }

        assertNotNull(thrown)
        assertTrue(errors.isEmpty())
    }
}
