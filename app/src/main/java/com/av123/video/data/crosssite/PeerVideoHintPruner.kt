package com.av123.video.data.crosssite

import com.av123.video.data.db.PeerVideoHintDao
import com.av123.video.data.runCatchingCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 提示表过期清理器：仅在冷启动或距上次清理 >= [minIntervalMs]（默认 12h）时执行一次全表 DELETE，
 * 避免列表每批 upsert 都触发全表扫描删除。
 */
internal class PeerVideoHintPruner(
    private val dao: PeerVideoHintDao?,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val minIntervalMs: Long = 12L * 60L * 60L * 1000L
) {
    private val mutex = Mutex()
    private var lastPruneAtMs: Long = 0L

    suspend fun pruneIfNeeded() {
        val dao = dao ?: return
        val now = clockMs()
        val shouldRun = mutex.withLock {
            if (lastPruneAtMs > 0L && now - lastPruneAtMs < minIntervalMs) {
                false
            } else {
                lastPruneAtMs = now
                true
            }
        }
        if (!shouldRun) return
        runCatchingCancellable { dao.deleteExpired(now) }
    }
}
