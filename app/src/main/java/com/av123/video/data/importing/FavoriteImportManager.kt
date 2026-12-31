package com.av123.video.data.importing

import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.repository.FavoriteRepository
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.VideoCodeNormalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * 收藏列表后台导入管理器：
 * - 单任务串行调度 + 每条原子 JSON 持久化（被杀重开可从断点恢复）；
 * - 优先查目标收藏夹已有记录：已处于第 1 顺位直接零网络跳过；
 * - 命中不同版本时仅替换目标收藏夹内的归属，绝不删除全局收藏或其他收藏夹中的旧版本；
 * - 遇到限流/超时/5xx 自动指数退避，连续失败达阈值后自动暂停并提示原因；
 * - 明确绑定默认空间（123 / LTX）的 [FavoriteRepository]，切到其他工作区也不会串写。
 */
class FavoriteImportManager(
    private val favoriteRepository: FavoriteRepository,
    private val resolver: FavoriteImportResolver,
    private val store: FavoriteImportStore,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val autoPauseFailureThreshold: Int = DEFAULT_AUTO_PAUSE_THRESHOLD,
    private val baseBackoffMs: Long = DEFAULT_BASE_BACKOFF_MS,
    private val maxBackoffMs: Long = DEFAULT_MAX_BACKOFF_MS,
    private val delayFn: suspend (Long) -> Unit = { delay(it) }
) {
    private val lock = Any()
    private var workerJob: Job? = null

    private val _task = MutableStateFlow<FavoriteImportTask?>(restoreInitialTask())
    val task: StateFlow<FavoriteImportTask?> = _task.asStateFlow()

    private fun restoreInitialTask(): FavoriteImportTask? {
        val loaded = store.load() ?: return null
        // 冷启动不自动在后台静默开跑：上次若处于 RUNNING，安全降级为 PAUSED 等用户点继续
        return if (loaded.status == ImportTaskStatus.RUNNING) {
            val paused = loaded.copy(
                status = ImportTaskStatus.PAUSED,
                currentCode = "",
                backoffActive = false,
                pauseReason = REASON_INTERRUPTED,
                updatedAtMs = clockMs()
            )
            store.save(paused)
            paused
        } else {
            loaded
        }
    }

    /** 创建并立即启动新的导入任务（会替换掉之前已暂停/已完成的任务快照） */
    suspend fun startNewTask(
        groupId: Long,
        groupName: String,
        codes: List<String>,
        sources: List<ImportSourceOption>
    ): FavoriteImportTask? {
        val normalizedCodes = codes
            .map { VideoCodeNormalizer.normalizeCode(it) }
            .filter { it.isNotBlank() }
            .distinct()
        val orderedSources = sources.distinct()
        if (groupId <= 0L || normalizedCodes.isEmpty() || orderedSources.isEmpty()) {
            return null
        }

        val existingGroupAddedMax = runCatchingCancellable {
            favoriteRepository.getGroupItemsSnapshot(groupId).maxOfOrNull { it.addedAt } ?: 0L
        }.getOrDefault(0L)
        val now = clockMs()
        val baseOrderTimestampMs = maxOf(now, existingGroupAddedMax) + normalizedCodes.size.toLong() + 1L

        val newTask = FavoriteImportTask(
            taskId = UUID.randomUUID().toString(),
            groupId = groupId,
            groupName = groupName,
            sources = orderedSources,
            items = normalizedCodes.map { FavoriteImportItem(normalizedCode = it) },
            status = ImportTaskStatus.RUNNING,
            baseOrderTimestampMs = baseOrderTimestampMs,
            createdAtMs = now,
            updatedAtMs = now
        )

        synchronized(lock) {
            workerJob?.cancel()
            workerJob = null
            persistAndPublish(newTask)
            workerJob = launchWorker(newTask.taskId)
        }
        return newTask
    }

    fun resume() {
        synchronized(lock) {
            val current = _task.value ?: return
            if (current.status == ImportTaskStatus.RUNNING) return
            if (current.pendingCount == 0) return
            val resumed = current.copy(
                status = ImportTaskStatus.RUNNING,
                pauseReason = "",
                backoffActive = false,
                updatedAtMs = clockMs()
            )
            persistAndPublish(resumed)
            workerJob?.cancel()
            workerJob = launchWorker(resumed.taskId)
        }
    }

    fun pause(reason: String = "") {
        synchronized(lock) {
            val current = _task.value ?: return
            if (current.status != ImportTaskStatus.RUNNING) return
            workerJob?.cancel()
            workerJob = null
            val paused = current.copy(
                status = ImportTaskStatus.PAUSED,
                currentCode = "",
                backoffActive = false,
                pauseReason = reason,
                updatedAtMs = clockMs()
            )
            persistAndPublish(paused)
        }
    }

    /** 将所有 `FAILED` 项重置为 `PENDING` 并立即继续执行 */
    fun retryFailed() {
        synchronized(lock) {
            val current = _task.value ?: return
            if (current.failedCount == 0) return
            val resetItems = current.items.map { item ->
                if (item.status == ImportItemStatus.FAILED) {
                    item.copy(status = ImportItemStatus.PENDING, errorMessage = "")
                } else {
                    item
                }
            }
            val retried = current.copy(
                items = resetItems,
                status = ImportTaskStatus.RUNNING,
                pauseReason = "",
                backoffActive = false,
                currentCode = "",
                updatedAtMs = clockMs()
            )
            persistAndPublish(retried)
            workerJob?.cancel()
            workerJob = launchWorker(retried.taskId)
        }
    }

    /** 取消任务并清空进度记录（已入库的收藏不会被删除） */
    fun cancelAndClear() {
        synchronized(lock) {
            workerJob?.cancel()
            workerJob = null
            _task.value = null
            store.clear()
        }
    }

    /** 仅当任务已完成或已暂停时清空提示条 */
    fun dismissFinished() {
        synchronized(lock) {
            val current = _task.value ?: return
            if (current.status == ImportTaskStatus.RUNNING) return
            _task.value = null
            store.clear()
        }
    }

    private fun launchWorker(taskId: String): Job = scope.launch(dispatcher) {
        try {
            runImportLoop(taskId)
        } catch (_: CancellationException) {
            // 暂停或取消时由状态变更方负责写回状态
        }
    }

    private suspend fun runImportLoop(taskId: String) {
        val initialSnapshot = snapshotOf(taskId) ?: return
        val groupId = initialSnapshot.groupId
        val sources = initialSnapshot.sources
        val firstChoice = sources.first()

        // 构建当前本地收藏索引（按归一化番号聚合）
        val allFavorites = runCatchingCancellable {
            favoriteRepository.getRecordsSnapshot()
        }.getOrDefault(emptyList())
        val favoritesByKey = allFavorites.associateBy {
            it.video.siteId.ifBlank { DEFAULT_SITE_ID } to it.video.id
        }
        val favoritesByCode = allFavorites
            .groupBy { normalizedCodeOf(it.video) }
            .filterKeys { it.isNotBlank() }
            .mapValues { (_, list) -> list.map { it.video }.toMutableList() }
            .toMutableMap()

        val groupKeys = runCatchingCancellable {
            favoriteRepository.getGroupItemsSnapshot(groupId)
                .map { it.siteId.ifBlank { DEFAULT_SITE_ID } to it.videoId }
                .toMutableSet()
        }.getOrDefault(mutableSetOf())

        var consecutiveFailures = 0

        while (true) {
            val currentTask = snapshotOf(taskId) ?: return
            if (currentTask.status != ImportTaskStatus.RUNNING) return

            val nextIndex = currentTask.items.indexOfFirst { it.status == ImportItemStatus.PENDING }
            if (nextIndex < 0) {
                updateIfCurrent(taskId) { task ->
                    task.copy(
                        status = ImportTaskStatus.COMPLETED,
                        currentCode = "",
                        backoffActive = false,
                        pauseReason = "",
                        updatedAtMs = clockMs()
                    )
                }
                return
            }

            val item = currentTask.items[nextIndex]
            val code = item.normalizedCode

            // 更新当前正在处理的编号
            updateIfCurrent(taskId) { task ->
                task.copy(currentCode = code, updatedAtMs = clockMs())
            }

            val existingInGroup = groupKeys
                .mapNotNull { key ->
                    favoritesByKey[key]?.video
                        ?: favoritesByCode[code]?.firstOrNull {
                            (it.siteId.ifBlank { DEFAULT_SITE_ID } to it.id) == key
                        }
                }
                .filter { normalizedCodeOf(it) == code }

            val existingAll = favoritesByCode[code].orEmpty()
            val combinedLocal = (existingInGroup + existingAll).distinctBy {
                it.siteId.ifBlank { DEFAULT_SITE_ID } to it.id
            }

            // 1. 若目标收藏夹内已有完全匹配第 1 顺位的版本，直接零网络跳过
            val alreadyFirstChoice = existingInGroup.firstOrNull { firstChoice.matches(it) }
            if (alreadyFirstChoice != null) {
                val siteId = alreadyFirstChoice.siteId.ifBlank { DEFAULT_SITE_ID }
                updateItem(taskId, nextIndex) {
                    it.copy(
                        status = ImportItemStatus.SKIPPED,
                        matchedSiteId = siteId,
                        matchedVideoId = alreadyFirstChoice.id,
                        matchedSource = firstChoice,
                        errorMessage = ""
                    )
                }
                continue
            }

            // 2. 按策略探测（复用本地缓存与命中提示；忽略 miss 负缓存）
            val result = resolver.resolve(
                normalizedCode = code,
                sources = sources,
                localCandidates = combinedLocal
            )

            when (result) {
                is ImportResolveResult.Found -> {
                    consecutiveFailures = 0
                    val video = result.video
                    val siteId = video.siteId.ifBlank { DEFAULT_SITE_ID }
                    val newKey = siteId to video.id
                    val removeKeys = existingInGroup
                        .map { it.siteId.ifBlank { DEFAULT_SITE_ID } to it.id }
                        .filter { it != newKey }
                    val hadExactSameInGroup = existingInGroup.any {
                        (it.siteId.ifBlank { DEFAULT_SITE_ID } to it.id) == newKey
                    }

                    val itemStatus = when {
                        hadExactSameInGroup && removeKeys.isEmpty() -> ImportItemStatus.SKIPPED
                        removeKeys.isNotEmpty() -> {
                            val orderTs = currentTask.baseOrderTimestampMs - nextIndex.toLong()
                            favoriteRepository.replaceInGroupForImport(
                                groupId = groupId,
                                newVideo = video,
                                removeKeys = removeKeys,
                                addedAt = orderTs
                            )
                            groupKeys.removeAll(removeKeys.toSet())
                            groupKeys.add(newKey)
                            favoritesByCode.getOrPut(code) { mutableListOf() }.let { list ->
                                if (list.none { (it.siteId.ifBlank { DEFAULT_SITE_ID } to it.id) == newKey }) {
                                    list.add(video)
                                }
                            }
                            ImportItemStatus.REPLACED
                        }
                        else -> {
                            val orderTs = currentTask.baseOrderTimestampMs - nextIndex.toLong()
                            favoriteRepository.replaceInGroupForImport(
                                groupId = groupId,
                                newVideo = video,
                                removeKeys = emptyList(),
                                addedAt = orderTs
                            )
                            groupKeys.add(newKey)
                            favoritesByCode.getOrPut(code) { mutableListOf() }.let { list ->
                                if (list.none { (it.siteId.ifBlank { DEFAULT_SITE_ID } to it.id) == newKey }) {
                                    list.add(video)
                                }
                            }
                            ImportItemStatus.IMPORTED
                        }
                    }

                    updateIfCurrent(taskId) { task ->
                        val nextItems = task.items.toMutableList()
                        nextItems[nextIndex] = nextItems[nextIndex].copy(
                            status = itemStatus,
                            matchedSiteId = siteId,
                            matchedVideoId = video.id,
                            matchedSource = result.source,
                            errorMessage = ""
                        )
                        task.copy(
                            items = nextItems,
                            backoffActive = false,
                            updatedAtMs = clockMs()
                        )
                    }
                }

                ImportResolveResult.NotFound -> {
                    consecutiveFailures = 0
                    updateIfCurrent(taskId) { task ->
                        val nextItems = task.items.toMutableList()
                        nextItems[nextIndex] = nextItems[nextIndex].copy(
                            status = ImportItemStatus.NOT_FOUND,
                            errorMessage = ""
                        )
                        task.copy(
                            items = nextItems,
                            backoffActive = false,
                            updatedAtMs = clockMs()
                        )
                    }
                }

                is ImportResolveResult.TransientFailure -> {
                    consecutiveFailures++
                    updateItem(taskId, nextIndex) {
                        it.copy(
                            status = ImportItemStatus.FAILED,
                            errorMessage = result.reason
                        )
                    }

                    if (consecutiveFailures >= autoPauseFailureThreshold) {
                        val reason = if (result.isRateLimited) {
                            REASON_RATE_LIMITED
                        } else {
                            REASON_CONSECUTIVE_FAILURES
                        }
                        updateIfCurrent(taskId) { task ->
                            task.copy(
                                status = ImportTaskStatus.PAUSED,
                                currentCode = "",
                                backoffActive = false,
                                pauseReason = reason,
                                updatedAtMs = clockMs()
                            )
                        }
                        return
                    }

                    // 自适应指数退避：触发限流或连败 >= 2 时额外拉长间隔
                    if (result.isRateLimited || consecutiveFailures >= 2) {
                        val shift = (consecutiveFailures - 1).coerceIn(0, 4)
                        val waitMs = (baseBackoffMs shl shift).coerceAtMost(maxBackoffMs)
                        updateIfCurrent(taskId) { task ->
                            task.copy(backoffActive = true, updatedAtMs = clockMs())
                        }
                        delayFn(waitMs)
                    }
                }
            }
        }
    }

    private fun normalizedCodeOf(video: Video): String {
        val raw = video.code.ifBlank { video.id }
        return VideoCodeNormalizer.normalizeCode(raw)
    }

    private fun snapshotOf(taskId: String): FavoriteImportTask? = synchronized(lock) {
        _task.value?.takeIf { it.taskId == taskId }
    }

    private fun updateItem(
        taskId: String,
        index: Int,
        transform: (FavoriteImportItem) -> FavoriteImportItem
    ) {
        updateIfCurrent(taskId) { task ->
            val nextItems = task.items.toMutableList()
            nextItems[index] = transform(nextItems[index])
            task.copy(items = nextItems, updatedAtMs = clockMs())
        }
    }

    private fun updateIfCurrent(
        taskId: String,
        transform: (FavoriteImportTask) -> FavoriteImportTask
    ) {
        synchronized(lock) {
            val current = _task.value ?: return
            if (current.taskId != taskId) return
            persistAndPublish(transform(current))
        }
    }

    private fun persistAndPublish(next: FavoriteImportTask) {
        _task.value = next
        store.save(next)
    }

    companion object {
        const val DEFAULT_AUTO_PAUSE_THRESHOLD = 5
        const val DEFAULT_BASE_BACKOFF_MS = 1_000L
        const val DEFAULT_MAX_BACKOFF_MS = 8_000L
        const val REASON_INTERRUPTED = "上次导入尚未完成，点击继续从断点恢复"
        const val REASON_RATE_LIMITED = "疑似触发限流或验证，已自动暂停，稍后可继续"
        const val REASON_CONSECUTIVE_FAILURES = "连续请求失败，已自动暂停，请检查网络后继续"
    }
}
