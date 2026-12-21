package com.av123.video.data.crosssite

import com.av123.video.data.db.PeerVideoHintDao
import com.av123.video.data.db.PeerVideoHintEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** PeerVideoHintPruner：12h 节流，未到时间不清理，到时间清理并刷新上次清理时间 */
class PeerVideoHintPrunerTest {

    private class RecordingHintDao : PeerVideoHintDao {
        val store = linkedMapOf<Pair<String, String>, PeerVideoHintEntity>()
        val deleteExpiredCalls = mutableListOf<Long>()

        override suspend fun get(normalizedCode: String, peerSiteId: String): PeerVideoHintEntity? =
            store[normalizedCode to peerSiteId]

        override suspend fun getByPeerVideoId(peerSiteId: String, peerVideoId: String): PeerVideoHintEntity? =
            store.values.firstOrNull { it.peerSiteId == peerSiteId && it.peerVideoId == peerVideoId }

        override suspend fun getBatch(codes: List<String>, peerSiteId: String): List<PeerVideoHintEntity> =
            codes.mapNotNull { store[it to peerSiteId] }

        override suspend fun upsert(entity: PeerVideoHintEntity) {
            store[entity.normalizedCode to entity.peerSiteId] = entity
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
        val dao = RecordingHintDao()
        val start = 1_000_000L
        val interval = 12L * 60L * 60L * 1000L
        var now = start
        val pruner = PeerVideoHintPruner(dao = dao, clockMs = { now })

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
        val pruner = PeerVideoHintPruner(dao = null, clockMs = { 1_000L })
        pruner.pruneIfNeeded()
    }
}
