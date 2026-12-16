package com.av123.video.data.playback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * R5：同一 taskKey 重新下载（替换旧任务）时的身份门控与终态等待回归测试。
 * 使用可控 CoroutineDispatcher 构造“取消旧任务后立即启动新任务”的竞态场景。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OfflineDownloadReplacementRaceTest {

    private class FakeOfflineStore {
        var kind: String = KIND_CACHE
        var rollbackCount: Int = 0
        var revisionCount: Int = 0
        val promotedKeys: MutableList<String> = mutableListOf()
        val rollbackRequests: MutableList<OfflineDownloadRollbackRequest> = mutableListOf()

        fun promote(task: OfflineDownloadTask) {
            kind = KIND_DOWNLOAD
            promotedKeys += task.taskKey
        }

        fun rollback(request: OfflineDownloadRollbackRequest) {
            rollbackCount++
            rollbackRequests += request
            kind = KIND_CACHE
        }
    }

    private fun task(
        key: String,
        videoId: String = "v1",
        episodeIndex: Int = 0
    ): OfflineDownloadTask = OfflineDownloadTask(
        taskKey = key,
        videoId = videoId,
        episodeIndex = episodeIndex,
        title = "替换竞态测试",
        mode = OfflineDownloadMode.FULL_EPISODE,
        status = OfflineDownloadStatus.DOWNLOADING
    )

    private fun TestScope.newCoordinator(
        store: FakeOfflineStore
    ): OfflineDownloadTaskCoordinator = OfflineDownloadTaskCoordinator(
        scope = this,
        dispatcher = StandardTestDispatcher(testScheduler),
        onRollback = store::rollback,
        onPromote = store::promote,
        onRevisionChanged = { store.revisionCount++ }
    )

    @Test
    fun `old task late cancellation and cleanup do not clear new task baseline`() = runTest {
        val store = FakeOfflineStore()
        val coordinator = newCoordinator(store)
        val key = "v1#0"
        val oldStarted = CompletableDeferred<Unit>()

        val oldHandle = coordinator.start(key, task(key)) { handle ->
            coordinator.recordBaseline(handle, setOf("old-seg"))
            oldStarted.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable) {
                    // 模拟旧任务取消后晚到写入基线
                    coordinator.recordBaseline(handle, setOf("stale-seg"))
                    // 模拟旧任务 finally 晚到清理
                    coordinator.finish(handle)
                }
            }
        }
        advanceUntilIdle()
        assertTrue(oldStarted.isCompleted)
        assertEquals(setOf("old-seg"), coordinator.baselineKeysOf(oldHandle))

        val newStarted = CompletableDeferred<Unit>()
        val releaseNew = CompletableDeferred<Unit>()
        val newHandle = coordinator.start(key, task(key)) { handle ->
            coordinator.recordBaseline(handle, setOf("new-seg"))
            coordinator.updateTask(handle) { it.copy(totalSegments = 2, completedSegments = 2) }
            newStarted.complete(Unit)
            releaseNew.await()
        }
        advanceUntilIdle()
        assertTrue(newStarted.isCompleted)

        assertEquals(setOf("new-seg"), coordinator.baselineKeysOf(newHandle))
        assertNull(coordinator.baselineKeysOf(oldHandle))
        assertFalse(coordinator.isCurrent(oldHandle))

        // 旧任务在任意时刻晚到写入基线/清理，都不得影响新任务基线
        assertFalse(coordinator.recordBaseline(oldHandle, setOf("stale-seg")))
        coordinator.finish(oldHandle)
        assertEquals(setOf("new-seg"), coordinator.baselineKeysOf(newHandle))
        assertTrue(coordinator.isCurrent(newHandle))

        releaseNew.complete(Unit)
        advanceUntilIdle()
        assertEquals(OfflineDownloadStatus.COMPLETED, coordinator.tasks.value[key]?.status)
        assertEquals(KIND_DOWNLOAD, store.kind)
    }

    @Test
    fun `old task failure late arrival does not rollback or overwrite new task`() = runTest {
        val store = FakeOfflineStore()
        val coordinator = newCoordinator(store)
        val key = "v1#0"
        val oldStarted = CompletableDeferred<Unit>()

        val oldHandle = coordinator.start(key, task(key)) { handle ->
            coordinator.recordBaseline(handle, setOf("old-seg"))
            oldStarted.complete(Unit)
            try {
                awaitCancellation()
            } catch (ce: CancellationException) {
                withContext(NonCancellable) {
                    throw IllegalStateException("旧任务失败晚到", ce)
                }
            }
        }
        advanceUntilIdle()
        assertTrue(oldStarted.isCompleted)

        val newStarted = CompletableDeferred<Unit>()
        val releaseNew = CompletableDeferred<Unit>()
        val newHandle = coordinator.start(key, task(key)) { handle ->
            coordinator.recordBaseline(handle, setOf("new-seg"))
            coordinator.updateTask(handle) { it.copy(totalSegments = 1, completedSegments = 1) }
            newStarted.complete(Unit)
            releaseNew.await()
        }
        advanceUntilIdle()
        assertTrue(newStarted.isCompleted)

        assertEquals(setOf("new-seg"), coordinator.baselineKeysOf(newHandle))
        assertEquals(OfflineDownloadStatus.DOWNLOADING, coordinator.tasks.value[key]?.status)
        assertEquals(0, store.rollbackCount)
        // 旧任务失败晚到不得覆盖新任务状态
        assertFalse(coordinator.updateTask(oldHandle) { it.copy(status = OfflineDownloadStatus.FAILED) })
        assertEquals(OfflineDownloadStatus.DOWNLOADING, coordinator.tasks.value[key]?.status)

        releaseNew.complete(Unit)
        advanceUntilIdle()
        assertEquals(OfflineDownloadStatus.COMPLETED, coordinator.tasks.value[key]?.status)
        assertEquals(KIND_DOWNLOAD, store.kind)
        assertEquals(0, store.rollbackCount)
    }

    @Test
    fun `old task rollback does not revert new task promoted download status`() = runTest {
        val store = FakeOfflineStore()
        val coordinator = newCoordinator(store)
        val key = "v1#0"
        val oldStarted = CompletableDeferred<Unit>()

        val oldHandle = coordinator.start(key, task(key)) { handle ->
            coordinator.recordBaseline(handle, setOf("old-seg"))
            oldStarted.complete(Unit)
            awaitCancellation()
        }
        advanceUntilIdle()
        assertTrue(oldStarted.isCompleted)

        // 取消旧任务（请求回滚）后立即启动新任务
        coordinator.cancel(key)
        val newHandle = coordinator.start(key, task(key)) { handle ->
            coordinator.recordBaseline(handle, setOf("new-seg"))
            coordinator.updateTask(handle) { it.copy(totalSegments = 1, completedSegments = 1) }
        }
        advanceUntilIdle()

        assertEquals(KIND_DOWNLOAD, store.kind)
        assertEquals(OfflineDownloadStatus.COMPLETED, coordinator.tasks.value[key]?.status)
        assertEquals(listOf(key), store.promotedKeys)
        assertEquals(0, store.rollbackCount)

        // 即使旧任务回滚晚到，也因身份已失效而被拒绝，不把新任务升格状态退回 cache
        assertFalse(coordinator.rollbackIfCurrent(oldHandle))
        assertEquals(KIND_DOWNLOAD, store.kind)
        assertEquals(0, store.rollbackCount)
    }

    @Test
    fun `new task completes with download kind and completed status after replacing running task`() = runTest {
        val store = FakeOfflineStore()
        val coordinator = newCoordinator(store)
        val key = "v1#0"
        val oldStarted = CompletableDeferred<Unit>()

        val oldHandle = coordinator.start(key, task(key)) { handle ->
            coordinator.recordBaseline(handle, setOf("old-seg"))
            oldStarted.complete(Unit)
            awaitCancellation()
        }
        advanceUntilIdle()
        assertTrue(oldStarted.isCompleted)

        val newHandle = coordinator.start(key, task(key)) { handle ->
            coordinator.recordBaseline(handle, setOf("new-seg"))
            coordinator.updateTask(handle) { it.copy(totalSegments = 3, completedSegments = 3) }
        }
        advanceUntilIdle()

        val currentTask = coordinator.tasks.value[key]
        assertEquals(OfflineDownloadStatus.COMPLETED, currentTask?.status)
        assertEquals(3, currentTask?.completedSegments)
        assertEquals(3, currentTask?.totalSegments)
        assertEquals(KIND_DOWNLOAD, store.kind)
        assertEquals(listOf(key), store.promotedKeys)
        assertEquals(0, store.rollbackCount)
        assertFalse(coordinator.isCurrent(oldHandle))
        assertFalse(coordinator.isCurrent(newHandle))
        assertTrue(store.revisionCount >= 1)
    }

    @Test
    fun `old task finally does not remove new active handle`() = runTest {
        val store = FakeOfflineStore()
        val coordinator = newCoordinator(store)
        val key = "v1#0"
        val oldStarted = CompletableDeferred<Unit>()

        val oldHandle = coordinator.start(key, task(key)) { handle ->
            coordinator.recordBaseline(handle, setOf("old-seg"))
            oldStarted.complete(Unit)
            awaitCancellation()
        }
        advanceUntilIdle()
        assertTrue(oldStarted.isCompleted)

        val newStarted = CompletableDeferred<Unit>()
        val releaseNew = CompletableDeferred<Unit>()
        val newHandle = coordinator.start(key, task(key)) { handle ->
            coordinator.recordBaseline(handle, setOf("new-seg"))
            newStarted.complete(Unit)
            releaseNew.await()
        }
        advanceUntilIdle()
        assertTrue(newStarted.isCompleted)

        // 旧任务已取消并执行完 finally，但新任务句柄必须仍为 current 且留在 activeJobs 中
        assertFalse(coordinator.isCurrent(oldHandle))
        assertTrue(coordinator.isCurrent(newHandle))
        assertEquals(newHandle, coordinator.currentHandle(key))
        assertEquals(setOf("new-seg"), coordinator.baselineKeysOf(newHandle))

        releaseNew.complete(Unit)
        advanceUntilIdle()
        assertEquals(OfflineDownloadStatus.COMPLETED, coordinator.tasks.value[key]?.status)
        assertEquals(KIND_DOWNLOAD, store.kind)
        assertEquals(0, store.rollbackCount)
    }

    @Test
    fun `onPromote and onRollback execute outside coordinator lock`() {
        val workerExecutor = Executors.newCachedThreadPool()
        val callerExecutor = Executors.newSingleThreadExecutor()
        val workerDispatcher = workerExecutor.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + workerDispatcher)
        try {
            val promoteEntered = CountDownLatch(1)
            val releasePromote = CountDownLatch(1)
            val promoteExited = CountDownLatch(1)
            val rollbackEntered = CountDownLatch(1)
            val releaseRollback = CountDownLatch(1)
            val rollbackExited = CountDownLatch(1)
            try {
                val coordinator = OfflineDownloadTaskCoordinator(
                    scope = scope,
                    dispatcher = workerDispatcher,
                    onRollback = {
                        rollbackEntered.countDown()
                        try {
                            releaseRollback.await(5, TimeUnit.SECONDS)
                        } finally {
                            rollbackExited.countDown()
                        }
                    },
                    onPromote = {
                        promoteEntered.countDown()
                        try {
                            releasePromote.await(5, TimeUnit.SECONDS)
                        } finally {
                            promoteExited.countDown()
                        }
                    }
                )

                coordinator.start("v1#0", task("v1#0")) { handle ->
                    coordinator.recordBaseline(handle, setOf("seg-1"))
                }
                assertTrue("onPromote 应进入执行", promoteEntered.await(5, TimeUnit.SECONDS))

                val lockProbeDuringPromote = callerExecutor.submit<Boolean> {
                    coordinator.currentHandle("v1#0") != null
                }
                assertTrue(
                    "onPromote 期间不得持有 coordinator lock 阻塞并发查询",
                    lockProbeDuringPromote.get(2, TimeUnit.SECONDS)
                )
                releasePromote.countDown()
                assertTrue("onPromote 应完整退出", promoteExited.await(5, TimeUnit.SECONDS))

                val taskStarted = CountDownLatch(1)
                val handle = coordinator.start("v2#0", task("v2#0", videoId = "v2")) { h ->
                    coordinator.recordBaseline(h, setOf("seg-2"))
                    taskStarted.countDown()
                    throw IllegalStateException("模拟下载失败触发回滚")
                }
                assertTrue(taskStarted.await(5, TimeUnit.SECONDS))
                assertTrue("onRollback 应进入执行", rollbackEntered.await(5, TimeUnit.SECONDS))

                val lockProbeDuringRollback = callerExecutor.submit<Boolean> {
                    coordinator.isCurrent(handle) || coordinator.currentHandle("other#0") == null
                }
                assertTrue(
                    "onRollback 期间不得持有 coordinator lock 阻塞并发操作",
                    lockProbeDuringRollback.get(2, TimeUnit.SECONDS)
                )
                releaseRollback.countDown()
                assertTrue("onRollback 应完整退出", rollbackExited.await(5, TimeUnit.SECONDS))
            } finally {
                // 先放行全部 latch 并等待工作线程自然退出，避免 shutdownNow() 打断 await() 产生未捕获 InterruptedException 污染后续测试
                releasePromote.countDown()
                releaseRollback.countDown()
                scope.cancel()
                workerExecutor.shutdown()
                if (!workerExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                    workerExecutor.shutdownNow()
                }
                callerExecutor.shutdown()
                if (!callerExecutor.awaitTermination(2, TimeUnit.SECONDS)) {
                    callerExecutor.shutdownNow()
                }
            }
        } finally {
            scope.cancel()
            workerExecutor.shutdownNow()
            callerExecutor.shutdownNow()
        }
    }
}
