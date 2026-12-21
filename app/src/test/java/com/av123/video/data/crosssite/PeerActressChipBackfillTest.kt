package com.av123.video.data.crosssite

import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.InfoChip
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import com.av123.video.data.source.LTXJAV_SITE_ID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** P2-4：对端详情创作者 chips 回填 actress_mappings（仅补空缺、不覆盖手动绑定、幂等） */
class PeerActressChipBackfillTest {

    private class FakeActressMappingDao(
        initial: List<ActressMappingEntity> = emptyList()
    ) : ActressMappingDao {
        val store = initial.associateByTo(linkedMapOf()) { it.matchKey }
        var upsertCount = 0
            private set

        override suspend fun getByMatchKey(matchKey: String): ActressMappingEntity? = store[matchKey]

        override suspend fun get(normalizedJapaneseName: String): ActressMappingEntity? =
            store.values.firstOrNull {
                it.normalizedJapaneseName == normalizedJapaneseName && it.normalizedJapaneseName.isNotBlank()
            }

        override suspend fun findByEnglishKey(normalizedEnglishKey: String): ActressMappingEntity? =
            store.values.firstOrNull {
                it.normalizedEnglishKey == normalizedEnglishKey && it.normalizedEnglishKey.isNotBlank()
            }

        override suspend fun findBySitePath(path: String): ActressMappingEntity? =
            store.values.firstOrNull { it.site123avPath == path || it.siteLtxPath == path }

        override suspend fun findAllBySitePath(path: String): List<ActressMappingEntity> =
            store.values.filter { it.site123avPath == path || it.siteLtxPath == path }

        override fun observeAll(): Flow<List<ActressMappingEntity>> =
            MutableStateFlow(store.values.toList())

        override suspend fun getAll(): List<ActressMappingEntity> = store.values.toList()

        override suspend fun getManualBindings(): List<ActressMappingEntity> =
            store.values.filter { it.isManualBinding }

        override suspend fun upsert(entity: ActressMappingEntity) {
            upsertCount += 1
            store[entity.matchKey] = entity
        }

        override suspend fun upsertAll(entities: List<ActressMappingEntity>) {
            entities.forEach {
                upsertCount += 1
                store[it.matchKey] = it
            }
        }

        override suspend fun deleteByMatchKey(matchKey: String) {
            store.remove(matchKey)
        }

        override suspend fun clear() {
            store.clear()
        }
    }

    private fun videoWithChips(siteId: String, chips: List<InfoChip>): Video = Video(
        id = "snos-461",
        code = "SNOS-461",
        title = "SNOS-461",
        category = "",
        detailPath = if (siteId == LTXJAV_SITE_ID) "/video/snos-461" else "/cn/v/snos-461",
        infoRows = if (chips.isEmpty()) {
            emptyList()
        } else {
            listOf(
                VideoInfoRow(
                    label = "演员",
                    value = chips.joinToString { it.text },
                    chips = chips
                )
            )
        },
        siteId = siteId
    )

    private fun chip(name: String, path: String, jaName: String = ""): InfoChip =
        InfoChip(text = name, path = path, japaneseName = jaName)

    @Test
    fun `backfills blank site123avPath while preserving existing ltx path`() = runBlocking {
        val existing = ActressMappingEntity(
            matchKey = "en:amatsuka moe",
            normalizedJapaneseName = "",
            normalizedEnglishKey = "amatsuka moe",
            site123avPath = "",
            siteLtxPath = "/idol/moe-amatsuka",
            displayName = "Moe Amatsuka",
            avatarUrl = "https://cdn.example/moe.jpg",
            isNegativeHit = false,
            expiresAt = 0L,
            updatedAt = 10L,
            isManualBinding = false
        )
        val dao = FakeActressMappingDao(listOf(existing))
        backfillActressMappingsFromPeerChips(
            actressMappingDao = dao,
            sourceVideo = videoWithChips(
                LTXJAV_SITE_ID,
                listOf(chip("Moe Amatsuka", "/idol/moe-amatsuka", "天使もえ"))
            ),
            peerVideo = videoWithChips(
                DEFAULT_SITE_ID,
                listOf(chip("Moe Amatsuka", "/cn/actresses/moe-amatsuka", "天使もえ"))
            ),
            peerSiteId = DEFAULT_SITE_ID,
            nowMs = 1_000L
        )

        val updated = dao.getByMatchKey("en:amatsuka moe")
        assertNotNull(updated)
        assertEquals("/cn/actresses/moe-amatsuka", updated!!.site123avPath)
        assertEquals("/idol/moe-amatsuka", updated.siteLtxPath)
        assertEquals("https://cdn.example/moe.jpg", updated.avatarUrl)
        assertEquals(1_000L, updated.updatedAt)
        assertEquals(1, dao.upsertCount)
    }

    @Test
    fun `does not overwrite existing nonblank paths`() = runBlocking {
        val existing = ActressMappingEntity(
            matchKey = "ja:天使もえ",
            normalizedJapaneseName = "天使もえ",
            normalizedEnglishKey = "amatsuka moe",
            site123avPath = "/cn/actresses/existing-123",
            siteLtxPath = "/idol/existing-ltx",
            displayName = "Moe Amatsuka",
            avatarUrl = "https://cdn.example/moe.jpg",
            isNegativeHit = false,
            expiresAt = 0L,
            updatedAt = 10L,
            isManualBinding = false
        )
        val dao = FakeActressMappingDao(listOf(existing))
        backfillActressMappingsFromPeerChips(
            actressMappingDao = dao,
            sourceVideo = videoWithChips(
                LTXJAV_SITE_ID,
                listOf(chip("Moe Amatsuka", "/idol/new-ltx", "天使もえ"))
            ),
            peerVideo = videoWithChips(
                DEFAULT_SITE_ID,
                listOf(chip("Moe Amatsuka", "/cn/actresses/new-123", "天使もえ"))
            ),
            peerSiteId = DEFAULT_SITE_ID,
            nowMs = 2_000L
        )

        val unchanged = dao.getByMatchKey("ja:天使もえ")
        assertEquals(existing, unchanged)
        assertEquals(0, dao.upsertCount)
    }

    @Test
    fun `manual binding is never modified`() = runBlocking {
        val manual = ActressMappingEntity(
            matchKey = "ja:天使もえ",
            normalizedJapaneseName = "天使もえ",
            normalizedEnglishKey = "amatsuka moe",
            site123avPath = "",
            siteLtxPath = "",
            displayName = "Moe Amatsuka",
            avatarUrl = "",
            isNegativeHit = false,
            expiresAt = 0L,
            updatedAt = 10L,
            isManualBinding = true
        )
        val dao = FakeActressMappingDao(listOf(manual))
        backfillActressMappingsFromPeerChips(
            actressMappingDao = dao,
            sourceVideo = videoWithChips(
                LTXJAV_SITE_ID,
                listOf(chip("Moe Amatsuka", "/idol/moe-amatsuka", "天使もえ"))
            ),
            peerVideo = videoWithChips(
                DEFAULT_SITE_ID,
                listOf(chip("Moe Amatsuka", "/cn/actresses/moe-amatsuka", "天使もえ"))
            ),
            peerSiteId = DEFAULT_SITE_ID,
            nowMs = 3_000L
        )

        assertEquals(manual, dao.getByMatchKey("ja:天使もえ"))
        assertEquals(0, dao.upsertCount)
    }

    @Test
    fun `seeds only peer path when source has no matching creator`() = runBlocking {
        val dao = FakeActressMappingDao()
        backfillActressMappingsFromPeerChips(
            actressMappingDao = dao,
            sourceVideo = videoWithChips(LTXJAV_SITE_ID, emptyList()),
            peerVideo = videoWithChips(
                DEFAULT_SITE_ID,
                listOf(chip("Moe Amatsuka", "/cn/actresses/moe-amatsuka", "天使もえ"))
            ),
            peerSiteId = DEFAULT_SITE_ID,
            nowMs = 500L
        )

        val seeded = dao.getByMatchKey("ja:天使もえ")
        assertNotNull(seeded)
        assertEquals("ja:天使もえ", seeded!!.matchKey)
        assertEquals("天使もえ", seeded.normalizedJapaneseName)
        assertEquals("天使もえ", seeded.japaneseDisplayName)
        assertEquals("amatsuka moe", seeded.normalizedEnglishKey)
        assertEquals("/cn/actresses/moe-amatsuka", seeded.site123avPath)
        assertEquals("", seeded.siteLtxPath)
        assertEquals("Moe Amatsuka", seeded.displayName)
        assertEquals("", seeded.avatarUrl)
        assertEquals(false, seeded.isNegativeHit)
        assertEquals(0L, seeded.expiresAt)
        assertEquals(500L, seeded.updatedAt)
        assertEquals(false, seeded.isManualBinding)
        assertEquals(1, dao.upsertCount)
    }

    @Test
    fun `backfill is idempotent on repeated runs`() = runBlocking {
        val dao = FakeActressMappingDao()
        val source = videoWithChips(LTXJAV_SITE_ID, emptyList())
        val peer = videoWithChips(
            DEFAULT_SITE_ID,
            listOf(chip("Moe Amatsuka", "/cn/actresses/moe-amatsuka", "天使もえ"))
        )
        backfillActressMappingsFromPeerChips(dao, source, peer, DEFAULT_SITE_ID, 600L)
        val first = dao.getByMatchKey("ja:天使もえ")
        assertEquals(1, dao.upsertCount)

        backfillActressMappingsFromPeerChips(dao, source, peer, DEFAULT_SITE_ID, 600L)
        assertEquals(first, dao.getByMatchKey("ja:天使もえ"))
        assertEquals(1, dao.upsertCount)
        assertEquals(1, dao.store.size)
    }

    @Test
    fun `peer LTX with 123 source fills both sides by site classification`() = runBlocking {
        val dao = FakeActressMappingDao()
        backfillActressMappingsFromPeerChips(
            actressMappingDao = dao,
            sourceVideo = videoWithChips(
                DEFAULT_SITE_ID,
                listOf(chip("Moe Amatsuka", "/cn/actresses/moe-amatsuka", "天使もえ"))
            ),
            peerVideo = videoWithChips(
                LTXJAV_SITE_ID,
                listOf(chip("Moe Amatsuka", "/idol/moe-amatsuka", "天使もえ"))
            ),
            peerSiteId = LTXJAV_SITE_ID,
            nowMs = 700L
        )

        val seeded = dao.getByMatchKey("ja:天使もえ")
        assertNotNull(seeded)
        assertEquals("/cn/actresses/moe-amatsuka", seeded!!.site123avPath)
        assertEquals("/idol/moe-amatsuka", seeded.siteLtxPath)
        assertTrue(dao.store.size == 1)
    }

    @Test
    fun `negative mapping is repaired with query stripped path and positive ttl`() = runBlocking {
        val negative = ActressMappingEntity(
            matchKey = "ja:天使もえ",
            normalizedJapaneseName = "天使もえ",
            normalizedEnglishKey = "amatsuka moe",
            site123avPath = "",
            siteLtxPath = "",
            displayName = "Moe Amatsuka",
            avatarUrl = "",
            isNegativeHit = true,
            expiresAt = 100L,
            updatedAt = 10L,
            isManualBinding = false
        )
        val dao = FakeActressMappingDao(listOf(negative))
        val nowMs = 5_000L
        backfillActressMappingsFromPeerChips(
            actressMappingDao = dao,
            sourceVideo = videoWithChips(
                LTXJAV_SITE_ID,
                listOf(chip("Moe Amatsuka", "/idol/moe-amatsuka?from=detail", "天使もえ"))
            ),
            peerVideo = videoWithChips(
                DEFAULT_SITE_ID,
                listOf(chip("Moe Amatsuka", "/cn/actresses/moe-amatsuka?tab=1", "天使もえ"))
            ),
            peerSiteId = DEFAULT_SITE_ID,
            nowMs = nowMs
        )

        val repaired = dao.getByMatchKey("ja:天使もえ")
        assertNotNull(repaired)
        assertEquals("/cn/actresses/moe-amatsuka", repaired!!.site123avPath)
        assertEquals("/idol/moe-amatsuka", repaired.siteLtxPath)
        assertTrue(!repaired.isNegativeHit)
        assertEquals(nowMs + CrossSiteActressResolver.POSITIVE_CACHE_TTL_MS, repaired.expiresAt)
        assertEquals(nowMs, repaired.updatedAt)
        assertEquals(1, dao.upsertCount)
    }

    @Test
    fun `match key uses existing actress alias variant normalization`() = runBlocking {
        val dao = FakeActressMappingDao()
        backfillActressMappingsFromPeerChips(
            actressMappingDao = dao,
            sourceVideo = videoWithChips(LTXJAV_SITE_ID, emptyList()),
            peerVideo = videoWithChips(
                DEFAULT_SITE_ID,
                listOf(chip("Moe Amatsuka", "/cn/actresses/moe-amatsuka", "天使もえ（あまつかもえ）"))
            ),
            peerSiteId = DEFAULT_SITE_ID,
            nowMs = 6_000L
        )

        val seeded = dao.getByMatchKey("ja:天使もえ")
        assertNotNull(seeded)
        assertEquals("ja:天使もえ", seeded!!.matchKey)
        assertEquals("天使もえ", seeded.normalizedJapaneseName)
        assertEquals("amatsuka moe", seeded.normalizedEnglishKey)
        assertEquals("/cn/actresses/moe-amatsuka", seeded.site123avPath)
    }
}
