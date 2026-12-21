package com.av123.video.data.crosssite

import com.av123.video.data.db.PeerVideoHintDao
import com.av123.video.data.db.PeerVideoHintEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.source.LTXJAV_SITE_ID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** PeerVideoHintWriter：Room REPLACE 写入时保留已有非空来源字段，避免清空 LTX 来源记录 */
class PeerVideoHintWriterTest {

    private class FakePeerVideoHintDao : PeerVideoHintDao {
        val store = linkedMapOf<Pair<String, String>, PeerVideoHintEntity>()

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
            store.entries.removeIf { it.value.expiresAt <= nowMs }
        }

        override suspend fun clear() {
            store.clear()
        }
    }

    private fun ltxSource(): Video = Video(
        id = "snos-461",
        code = "SNOS-461-L",
        title = "SNOS-461-L",
        category = "",
        detailPath = "/video/snos-461",
        siteId = LTXJAV_SITE_ID
    )

    private fun sameSite123Source(): Video = Video(
        id = "snos-461-uncensored-leaked",
        code = "SNOS-461-U",
        title = "SNOS-461-U",
        category = "",
        detailPath = "/cn/v/snos-461-uncensored-leaked",
        siteId = DEFAULT_SITE_ID
    )

    private fun peerVideo(synopsis: String = "新简介"): Video = Video(
        id = "snos-461",
        code = "SNOS-461",
        title = "SNOS-461",
        category = "",
        synopsis = synopsis,
        detailPath = "/cn/v/snos-461",
        siteId = DEFAULT_SITE_ID
    )

    @Test
    fun `writeFull preserves existing source fields when fresh source is blank`() = runBlocking {
        val dao = FakePeerVideoHintDao()
        writeFullPeerVideoHint(
            dao = dao,
            normalizedCode = "SNOS-461",
            peerSiteId = DEFAULT_SITE_ID,
            peerVideo = peerVideo("首次简介"),
            detailPath = "/cn/v/snos-461",
            sourceVideo = ltxSource(),
            nowMs = 1_000L
        )
        val first = dao.get("SNOS-461", DEFAULT_SITE_ID)
        assertNotNull(first)
        assertEquals(LTXJAV_SITE_ID, first!!.sourceSiteId)
        assertEquals("snos-461", first.sourceVideoId)
        assertEquals("/video/snos-461", first.sourceDetailPath)

        writeFullPeerVideoHint(
            dao = dao,
            normalizedCode = "SNOS-461",
            peerSiteId = DEFAULT_SITE_ID,
            peerVideo = peerVideo("更新简介"),
            detailPath = "/cn/v/snos-461",
            sourceVideo = sameSite123Source(),
            nowMs = 2_000L
        )

        val updated = dao.get("SNOS-461", DEFAULT_SITE_ID)
        assertNotNull(updated)
        assertEquals("更新简介", updated!!.synopsis)
        assertEquals(LTXJAV_SITE_ID, updated.sourceSiteId)
        assertEquals("snos-461", updated.sourceVideoId)
        assertEquals("/video/snos-461", updated.sourceDetailPath)
        assertEquals(2_000L + PEER_HINT_POSITIVE_TTL_MS, updated.expiresAt)
    }

    @Test
    fun `writePartial fills blank source fields on existing full hit without downgrading`() = runBlocking {
        val dao = FakePeerVideoHintDao()
        writeFullPeerVideoHint(
            dao = dao,
            normalizedCode = "SNOS-461",
            peerSiteId = DEFAULT_SITE_ID,
            peerVideo = peerVideo("完整简介"),
            detailPath = "/cn/v/snos-461",
            sourceVideo = sameSite123Source(),
            nowMs = 5_000L
        )
        val existing = dao.get("SNOS-461", DEFAULT_SITE_ID)
        assertNotNull(existing)
        assertEquals("", existing!!.sourceSiteId)
        assertEquals("", existing.sourceVideoId)
        assertEquals("", existing.sourceDetailPath)

        writePartialPeerVideoHint(
            dao = dao,
            normalizedCode = "SNOS-461",
            peerSiteId = DEFAULT_SITE_ID,
            peerVideoId = "snos-461-uncensored-leak",
            peerDetailPath = "/cn/v/snos-461-uncensored-leak",
            peerCode = "SNOS-461",
            sourceVideo = ltxSource(),
            nowMs = 6_000L
        )

        val updated = dao.get("SNOS-461", DEFAULT_SITE_ID)
        assertNotNull(updated)
        assertEquals(PEER_HINT_STATUS_HIT, updated!!.status)
        assertEquals(true, updated.hasDetailFields)
        assertEquals("完整简介", updated.synopsis)
        assertEquals("snos-461", updated.peerVideoId)
        assertEquals("/cn/v/snos-461", updated.peerDetailPath)
        assertEquals(LTXJAV_SITE_ID, updated.sourceSiteId)
        assertEquals("snos-461", updated.sourceVideoId)
        assertEquals("/video/snos-461", updated.sourceDetailPath)
        assertEquals(6_000L, updated.updatedAt)
    }

    @Test
    fun `writePartial preserves existing source fields when fresh source is blank`() = runBlocking {
        val dao = FakePeerVideoHintDao()
        writePartialPeerVideoHint(
            dao = dao,
            normalizedCode = "SNOS-461",
            peerSiteId = DEFAULT_SITE_ID,
            peerVideoId = "snos-461-uncensored-leak",
            peerDetailPath = "/cn/v/snos-461-uncensored-leak",
            peerCode = "SNOS-461",
            sourceVideo = ltxSource(),
            nowMs = 3_000L
        )
        writePartialPeerVideoHint(
            dao = dao,
            normalizedCode = "SNOS-461",
            peerSiteId = DEFAULT_SITE_ID,
            peerVideoId = "snos-461-other",
            peerDetailPath = "/cn/v/snos-461-other",
            peerCode = "SNOS-461",
            sourceVideo = sameSite123Source(),
            nowMs = 4_000L
        )

        val updated = dao.get("SNOS-461", DEFAULT_SITE_ID)
        assertNotNull(updated)
        assertEquals("snos-461-other", updated!!.peerVideoId)
        assertEquals("/cn/v/snos-461-other", updated.peerDetailPath)
        assertEquals(LTXJAV_SITE_ID, updated.sourceSiteId)
        assertEquals("snos-461", updated.sourceVideoId)
        assertEquals("/video/snos-461", updated.sourceDetailPath)
        assertEquals(4_000L + PEER_HINT_POSITIVE_TTL_MS, updated.expiresAt)
    }
}
