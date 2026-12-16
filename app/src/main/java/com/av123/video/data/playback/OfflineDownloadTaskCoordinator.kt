package com.av123.video.data.playback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** 离线下载取消/失败时回滚本次写入所需的信息 */
internal data class OfflineDownloadRollbackRequest(
    val videoId: String,
    val episodeIndex: Int,
    val baselineOfflineKeys: Set<String>
)

/**
 * 离线下载任务生命周期与身份门控（不依赖 Android Context，可单测）：
 * - 每次启动生成独立 [TaskHandle]（generation），基线、回滚意图、状态更新与 finally 清理全部绑定到句柄身份；
 * - 仅当 `activeHandles[key] === handle` 且未被暂停分离时才允许更新状态、升格与回滚；
 * - 新任务启动时先安装新句柄并取消旧任务，在协程内等待旧任务终态（cancel + join）后再执行下载写入。
 */
internal class OfflineDownloadTaskCoordinator(
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val onRollback: (OfflineDownloadRollbackRequest) -> Unit,
    private val onPromote: (OfflineDownloadTask) -> Unit = {},
    private val onRevisionChanged: () -> Unit = {}
) {
    class TaskHandle internal constructor(
        val key: String,
        val generation: Long,
        val initialTask: OfflineDownloadTask
    ) {
        internal val jobRef = AtomicReference<Job?>(null)
        val job: Job? get() = jobRef.get()

        /** 暂停后保留句柄用于等待终态，但不再拥有状态更新/回滚/升格资格 */
        @Volatile
        internal var detached: Boolean = false
    }

    private enum class PromotionOutcome {
        PROMOTED,
        NOT_CURRENT,
        CANCELLED
    }

    private val lock = Any()
    private val generation = AtomicLong(0L)
    private val activeHandles = ConcurrentHashMap<String, TaskHandle>()
    private val baselines = ConcurrentHashMap<TaskHandle, Set<String>>()
    private val rollbackRequested = ConcurrentHashMap.newKeySet<TaskHandle>()

    private val _tasks = MutableStateFlow<Map<String, OfflineDownloadTask>>(emptyMap())
    val tasks: StateFlow<Map<String, OfflineDownloadTask>> = _tasks.asStateFlow()

    fun currentHandle(key: String): TaskHandle? = synchronized(lock) {
        activeHandles[key]?.takeIf { !it.detached }
    }

    fun isCurrent(handle: TaskHandle): Boolean = synchronized(lock) {
        isCurrentLocked(handle)
    }

    fun baselineKeysOf(handle: TaskHandle): Set<String>? = baselines[handle]

    private fun isCurrentLocked(handle: TaskHandle): Boolean =
        activeHandles[handle.key] === handle && !handle.detached

    fun start(
        key: String,
        initialTask: OfflineDownloadTask,
        worker: suspend (TaskHandle) -> Unit
    ): TaskHandle {
        val handle: TaskHandle
        val previous: TaskHandle?
        synchronized(lock) {
            handle = TaskHandle(key, generation.incrementAndGet(), initialTask)
            previous = activeHandles.put(key, handle)
            _tasks.update { it + (key to initialTask) }
            val job = scope.launch(dispatcher, start = CoroutineStart.LAZY) {
                runLifecycle(handle, previous, worker)
            }
            handle.jobRef.set(job)
            // 旧句柄已失去 current 身份，立即取消；新任务协程内会等待其终态
            previous?.job?.cancel()
            job.start()
        }
        return handle
    }

    private suspend fun runLifecycle(
        handle: TaskHandle,
        previous: TaskHandle?,
        worker: suspend (TaskHandle) -> Unit
    ) {
        try {
            // 等待被替换的旧任务彻底结束（含 catch/finally 清理与回滚），避免交错写基线/落盘/升格
            previous?.job?.let { previousJob ->
                previousJob.cancel()
                previousJob.join()
            }
            if (!isCurrent(handle)) {
                throw CancellationException("离线下载任务已被替换")
            }
            worker(handle)
            if (!isCurrent(handle)) {
                throw CancellationException("离线下载任务已被替换")
            }
            val prePromote = synchronized(lock) {
                when {
                    !isCurrentLocked(handle) -> PromotionOutcome.NOT_CURRENT
                    rollbackRequested.contains(handle) -> PromotionOutcome.CANCELLED
                    else -> PromotionOutcome.PROMOTED
                }
            }
            when (prePromote) {
                PromotionOutcome.NOT_CURRENT -> return
                PromotionOutcome.CANCELLED -> throw CancellationException("离线下载任务已取消")
                PromotionOutcome.PROMOTED -> onPromote(handle.initialTask)
            }
            val postPromote = synchronized(lock) {
                when {
                    !isCurrentLocked(handle) -> PromotionOutcome.NOT_CURRENT
                    rollbackRequested.contains(handle) -> PromotionOutcome.CANCELLED
                    else -> {
                        _tasks.update { map ->
                            val current = map[handle.key] ?: return@update map
                            map + (handle.key to current.copy(
                                completedSegments = if (current.totalSegments > 0) {
                                    current.totalSegments
                                } else {
                                    current.completedSegments
                                },
                                status = OfflineDownloadStatus.COMPLETED,
                                errorMessage = null
                            ))
                        }
                        PromotionOutcome.PROMOTED
                    }
                }
            }
            when (postPromote) {
                PromotionOutcome.PROMOTED -> onRevisionChanged()
                PromotionOutcome.NOT_CURRENT -> Unit
                PromotionOutcome.CANCELLED -> throw CancellationException("离线下载任务已取消")
            }
        } catch (ce: CancellationException) {
            // 仅当本句柄仍为 current 且存在基线时才回滚，旧任务晚到回滚被身份门控拦截
            rollbackCurrent(handle, requireRequested = true)
            throw ce
        } catch (t: Throwable) {
            val failure = synchronized(lock) {
                if (!isCurrentLocked(handle)) return@synchronized null
                val wasCancelled = rollbackRequested.remove(handle)
                val rollbackRequest = baselines.remove(handle)?.let { baseline ->
                    buildRollbackRequest(handle, baseline)
                }
                if (!wasCancelled) {
                    _tasks.update { map ->
                        val current = map[handle.key] ?: return@update map
                        map + (handle.key to current.copy(
                            status = OfflineDownloadStatus.FAILED,
                            errorMessage = t.message ?: "缓存失败"
                        ))
                    }
                }
                rollbackRequest to !wasCancelled
            }
            if (failure != null) {
                val (rollbackRequest, shouldNotify) = failure
                if (rollbackRequest != null) {
                    onRollback(rollbackRequest)
                }
                if (shouldNotify) {
                    onRevisionChanged()
                }
            }
        } finally {
            finish(handle)
        }
    }

    /**
     * 仅当句柄仍是当前任务且记录了基线时执行回滚；
     * 旧任务晚到调用会因身份不匹配直接返回 false，不影响新任务。
     */
    internal fun rollbackIfCurrent(handle: TaskHandle): Boolean = rollbackCurrent(handle, requireRequested = false)

    private fun rollbackCurrent(handle: TaskHandle, requireRequested: Boolean): Boolean {
        val request = synchronized(lock) {
            if (!isCurrentLocked(handle)) return@synchronized null
            if (requireRequested && !rollbackRequested.remove(handle)) return@synchronized null
            if (!requireRequested) rollbackRequested.remove(handle)
            val baseline = baselines.remove(handle) ?: return@synchronized null
            buildRollbackRequest(handle, baseline)
        } ?: return false
        onRollback(request)
        return true
    }

    private fun buildRollbackRequest(
        handle: TaskHandle,
        baseline: Set<String>
    ): OfflineDownloadRollbackRequest = OfflineDownloadRollbackRequest(
        videoId = handle.initialTask.videoId,
        episodeIndex = handle.initialTask.episodeIndex,
        baselineOfflineKeys = baseline
    )

    /** 记录本次任务基线；旧任务晚到写入会被身份门控拒绝 */
    fun recordBaseline(handle: TaskHandle, keys: Set<String>): Boolean = synchronized(lock) {
        if (!isCurrentLocked(handle)) return@synchronized false
        baselines[handle] = keys
        true
    }

    /** 仅当前任务允许更新任务状态/进度 */
    fun updateTask(
        handle: TaskHandle,
        transform: (OfflineDownloadTask) -> OfflineDownloadTask
    ): Boolean = synchronized(lock) {
        if (!isCurrentLocked(handle)) return@synchronized false
        var updated = false
        _tasks.update { map ->
            val current = map[handle.key] ?: return@update map
            updated = true
            map + (handle.key to transform(current))
        }
        updated
    }

    fun pause(key: String) {
        synchronized(lock) {
            val handle = activeHandles[key]
            if (handle != null) {
                handle.detached = true
                rollbackRequested.remove(handle)
                handle.job?.cancel()
            }
            _tasks.update { map ->
                val current = map[key] ?: return@update map
                if (current.status == OfflineDownloadStatus.DOWNLOADING) {
                    map + (key to current.copy(status = OfflineDownloadStatus.PAUSED))
                } else {
                    map
                }
            }
        }
    }

    fun cancel(key: String) {
        synchronized(lock) {
            val handle = activeHandles[key]
            if (handle != null) {
                rollbackRequested.add(handle)
                handle.job?.cancel()
            }
            _tasks.update { map ->
                val current = map[key] ?: return@update map
                map + (key to current.copy(status = OfflineDownloadStatus.CANCELLED))
            }
        }
    }

    fun remove(key: String) {
        synchronized(lock) {
            val handle = activeHandles[key]
            if (handle != null) {
                rollbackRequested.add(handle)
                handle.job?.cancel()
            }
            _tasks.update { it - key }
        }
    }

    /** finally 清理：基线与回滚意图按句柄身份清理，仅当句柄仍是 active 时才移除，避免误删新句柄 */
    internal fun finish(handle: TaskHandle) {
        synchronized(lock) {
            baselines.remove(handle)
            rollbackRequested.remove(handle)
            activeHandles.remove(handle.key, handle)
        }
    }
}
