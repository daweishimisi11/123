package com.av123.video.data.crosssite

import com.av123.video.data.db.ActressAvatarNegativeDao
import com.av123.video.data.db.ActressAvatarNegativeEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** ActressAvatarNegativePruner：12h 节流，未到时间不清理，到时间清理并刷新上次清理时间 */
class ActressAvatarNegativePrunerTest {

    private class RecordingAvatarNegativeDao : ActressAvatarNegativeDao {
        val store = linkedMapOf<String, ActressAvatarNegativeEntity>()
        val deleteExpiredCalls = mutableListOf<Long>()

        override suspend fun get(path: String): ActressAvatarNegativeEntity? = store[path]

        override suspend fun upsert(entity: ActressAvatarNegativeEntity) {
            store[entity.path] = entity
        }

        override suspend fun delete(path: String) {
            store.remove(path)
        }

        override suspend fun deleteExpired(nowMs: Long) {
            deleteExpiredCalls += nowMs
            store.entries.removeIf { it.value.expiresAt <= nowMs }
        }

        override suspend fun clear() {
            store.clear()
        }
    }

    @Test
    fun `prunes on first run and throttles within 12h then prunes again at boundary`() = runBlocking {
        val dao = RecordingAvatarNegativeDao()
        val start = 1_000_000L
        val interval = 12L * 60L * 60L * 1000L
        var now = start
        val pruner = ActressAvatarNegativePruner(dao = dao, clockMs = { now })

        pruner.pruneIfNeeded()
        assertEquals(listOf(start), dao.deleteExpiredCalls)

        // 未到 12h：不触发清理
        now = start + interval - 1
        pruner.pruneIfNeeded()
        assertEquals(listOf(start), dao.deleteExpiredCalls)

        // 到达 12h 边界：清理并更新上次清理时间
        now = start + interval
        pruner.pruneIfNeeded()
        assertEquals(listOf(start, now), dao.deleteExpiredCalls)

        // 下一周期内再次调用不清理
        now += interval - 1
        pruner.pruneIfNeeded()
        assertEquals(2, dao.deleteExpiredCalls.size)
    }

    @Test
    fun `null dao is a no-op`() = runBlocking {
        val pruner = ActressAvatarNegativePruner(dao = null, clockMs = { 1_000L })
        pruner.pruneIfNeeded()
    }
}
