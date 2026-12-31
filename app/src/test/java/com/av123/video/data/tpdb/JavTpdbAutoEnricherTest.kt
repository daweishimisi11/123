package com.av123.video.data.tpdb

import com.av123.video.data.db.ActressOverrideDao
import com.av123.video.data.db.ActressOverrideEntity
import com.av123.video.data.db.TpdbNegativeCacheDao
import com.av123.video.data.db.TpdbNegativeCacheEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.InfoChip
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JavTpdbAutoEnricherTest {

    private class FakeOverrideDao : ActressOverrideDao {
        val map = linkedMapOf<String, ActressOverrideEntity>()
        private val flow = MutableStateFlow<List<ActressOverrideEntity>>(emptyList())
        override fun observeAll(): Flow<List<ActressOverrideEntity>> = flow
        override suspend fun getAll(): List<ActressOverrideEntity> = map.values.toList()
        override suspend fun getByKey(overrideKey: String) = map[overrideKey]
        override suspend fun findBySitePath(path: String) =
            map.values.firstOrNull { it.site123avPath == path || it.siteLtxPath == path }
        override suspend fun findAllBySitePath(path: String) =
            map.values.filter { it.site123avPath == path || it.siteLtxPath == path }
        override suspend fun findByJapaneseName(normalizedJapaneseName: String) =
            map.values.firstOrNull { normalizedJapaneseName.isNotBlank() && it.normalizedJapaneseName == normalizedJapaneseName }
        override suspend fun findByEnglishKey(normalizedEnglishKey: String) =
            map.values.firstOrNull { normalizedEnglishKey.isNotBlank() && it.normalizedEnglishKey == normalizedEnglishKey }
        override suspend fun upsert(entity: ActressOverrideEntity) {
            map[entity.overrideKey] = entity
            flow.value = map.values.toList()
        }
        override suspend fun upsertAll(entities: List<ActressOverrideEntity>) = entities.forEach { map[it.overrideKey] = it }
        override suspend fun clearCustomAvatar(overrideKey: String, updatedAt: Long) {}
        override suspend fun clearTpdbFields(overrideKey: String, updatedAt: Long) {}
        override suspend fun deleteByKey(overrideKey: String) { map.remove(overrideKey) }
        override suspend fun clear() { map.clear() }
    }

    private class FakeNegativeDao : TpdbNegativeCacheDao {
        val map = linkedMapOf<String, TpdbNegativeCacheEntity>()
        override suspend fun get(lookupKey: String) = map[lookupKey]
        override suspend fun upsert(entity: TpdbNegativeCacheEntity) { map[entity.lookupKey] = entity }
        override suspend fun delete(lookupKey: String) { map.remove(lookupKey) }
        override suspend fun deleteExpired(nowMs: Long) { map.entries.removeAll { it.value.expiresAtMs <= nowMs } }
        override suspend fun clear() { map.clear() }
    }

    @Test
    fun picksRichestExactMatchForDuplicateReversedNameAndDoesNotPersistAvatar() = runBlocking {
        val overrideDao = FakeOverrideDao()
        val negDao = FakeNegativeDao()
        val video = Video(
            id = "v1",
            title = "Test",
            category = "c",
            code = "DEMO-001",
            siteId = DEFAULT_SITE_ID,
            infoRows = listOf(
                VideoInfoRow(
                    label = "演员",
                    value = "Yuzuha Misaki",
                    chips = listOf(InfoChip("Yuzuha Misaki", "/cn/actresses/yuzuha-misaki"))
                )
            )
        )
        val sparse = TpdbPerformerCandidate(
            id = "p-sparse",
            name = "Misaki Yuzuha",
            avatarUrl = "https://tpdb.example/sparse.jpg"
        )
        val rich = TpdbPerformerCandidate(
            id = "p-rich",
            name = "Yuzuha Misaki",
            birthday = "1998-04-12",
            height = "160cm",
            measurements = "85-58-86",
            cup = "D罩杯",
            avatarUrl = "https://tpdb.example/rich.jpg"
        )
        val enricher = JavTpdbAutoEnricher(
            overrideDaoProvider = { overrideDao },
            negativeDaoProvider = { negDao },
            multiVariantSearcher = { _, _, _ -> listOf(sparse, rich) },
            codeLookup = { _, _ -> emptyList() },
            performerDetailFetcher = { _, _ -> null },
            clockMs = { 1_000L }
        )

        var emitted: Map<String, String> = emptyMap()
        enricher.enrichMissingCreators(video, "token") { emitted = it }

        assertEquals("1998-04-12", emitted["/cn/actresses/yuzuha-misaki"])
        val saved = overrideDao.findBySitePath("/cn/actresses/yuzuha-misaki")
        assertNotNull(saved)
        assertEquals("p-rich", saved!!.tpdbPerformerId)
        assertEquals("1998-04-12", saved.tpdbBirthday)
        assertEquals("", saved.tpdbAvatarUrl)
        assertEquals(false, saved.forceUseTpdbAvatar)
    }

    @Test
    fun fallsBackToCodeLookupForSingleActressOneToOne() = runBlocking {
        val overrideDao = FakeOverrideDao()
        val negDao = FakeNegativeDao()
        val video = Video(
            id = "v2",
            title = "Test",
            category = "c",
            code = "SSIS-001",
            siteId = DEFAULT_SITE_ID,
            infoRows = listOf(
                VideoInfoRow(
                    label = "演员",
                    value = "Old Stage Name",
                    chips = listOf(InfoChip("Old Stage Name", "/cn/actresses/old-name"))
                )
            )
        )
        val enricher = JavTpdbAutoEnricher(
            overrideDaoProvider = { overrideDao },
            negativeDaoProvider = { negDao },
            multiVariantSearcher = { _, _, _ -> emptyList() },
            codeLookup = { code, _ ->
                if (code == "SSIS-001") {
                    listOf(
                        TpdbPerformerCandidate(
                            id = "p-tsukasa",
                            name = "Tsukasa Aoi",
                            japaneseName = "葵つかさ",
                            birthday = "1990-08-14"
                        )
                    )
                } else emptyList()
            },
            performerDetailFetcher = { _, _ -> null },
            clockMs = { 1_000L }
        )

        var emitted: Map<String, String> = emptyMap()
        enricher.enrichMissingCreators(video, "token") { emitted = it }

        assertEquals("1990-08-14", emitted["/cn/actresses/old-name"])
        assertEquals("p-tsukasa", overrideDao.findBySitePath("/cn/actresses/old-name")?.tpdbPerformerId)
    }

    @Test
    fun backfillsLegacyRecordMissingBirthdayWithoutTouchingAvatar() = runBlocking {
        val overrideDao = FakeOverrideDao()
        val negDao = FakeNegativeDao()
        overrideDao.upsert(
            ActressOverrideEntity(
                overrideKey = "path:/cn/actresses/legacy",
                site123avPath = "/cn/actresses/legacy",
                tpdbPerformerId = "p-legacy",
                tpdbAvatarUrl = "https://existing.example/avatar.jpg",
                forceUseTpdbAvatar = true,
                tpdbBirthday = "",
                updatedAt = 500L
            )
        )
        val video = Video(
            id = "v3",
            title = "Legacy",
            category = "c",
            siteId = DEFAULT_SITE_ID,
            infoRows = listOf(
                VideoInfoRow(
                    label = "演员",
                    value = "Legacy Actress",
                    chips = listOf(InfoChip("Legacy Actress", "/cn/actresses/legacy"))
                )
            )
        )
        val enricher = JavTpdbAutoEnricher(
            overrideDaoProvider = { overrideDao },
            negativeDaoProvider = { negDao },
            multiVariantSearcher = { _, _, _ -> emptyList() },
            codeLookup = { _, _ -> emptyList() },
            performerDetailFetcher = { id, _ ->
                if (id == "p-legacy") {
                    TpdbPerformerCandidate(
                        id = "p-legacy",
                        name = "Legacy Actress",
                        birthday = "1994-03-05",
                        avatarUrl = "https://new.example/avatar.jpg"
                    )
                } else null
            },
            clockMs = { 1_000L }
        )

        var emitted: Map<String, String> = emptyMap()
        enricher.enrichMissingCreators(video, "token") { emitted = it }

        assertEquals("1994-03-05", emitted["/cn/actresses/legacy"])
        val saved = overrideDao.findBySitePath("/cn/actresses/legacy")!!
        assertEquals("1994-03-05", saved.tpdbBirthday)
        assertEquals("https://existing.example/avatar.jpg", saved.tpdbAvatarUrl)
        assertTrue(saved.forceUseTpdbAvatar)
    }

    @Test
    fun writesNegativeCacheWhenNoMatchFound() = runBlocking {
        val overrideDao = FakeOverrideDao()
        val negDao = FakeNegativeDao()
        val video = Video(
            id = "v4",
            title = "Miss",
            category = "c",
            siteId = DEFAULT_SITE_ID,
            infoRows = listOf(
                VideoInfoRow(
                    label = "演员",
                    value = "Nobody",
                    chips = listOf(InfoChip("Nobody", "/cn/actresses/nobody"))
                )
            )
        )
        var calls = 0
        val enricher = JavTpdbAutoEnricher(
            overrideDaoProvider = { overrideDao },
            negativeDaoProvider = { negDao },
            multiVariantSearcher = { _, _, _ ->
                calls++
                emptyList()
            },
            codeLookup = { _, _ -> emptyList() },
            performerDetailFetcher = { _, _ -> null },
            clockMs = { 1_000L }
        )

        enricher.enrichMissingCreators(video, "token") {}
        enricher.enrichMissingCreators(video, "token") {}

        assertEquals(1, calls)
        assertNull(overrideDao.findBySitePath("/cn/actresses/nobody"))
        assertNotNull(negDao.get("jav:123av:/cn/actresses/nobody"))
    }

    @Test
    fun recognizesNormalizedSimplifiedCreatorLabelForAutoEnrichAndLocalBirthdays() = runBlocking {
        val overrideDao = FakeOverrideDao()
        val negDao = FakeNegativeDao()
        val video = Video(
            id = "v5",
            title = "Normalized Label",
            category = "c",
            code = "TEST-005",
            siteId = DEFAULT_SITE_ID,
            infoRows = listOf(
                VideoInfoRow(
                    label = "女优",
                    value = "Kana Momonogi",
                    chips = listOf(InfoChip("Kana Momonogi", "/cn/actresses/kana-momonogi"))
                )
            )
        )
        val enricher = JavTpdbAutoEnricher(
            overrideDaoProvider = { overrideDao },
            negativeDaoProvider = { negDao },
            multiVariantSearcher = { _, _, _ ->
                listOf(
                    TpdbPerformerCandidate(
                        id = "p-kana",
                        name = "Kana Momonogi",
                        japaneseName = "桃乃木かな",
                        birthday = "1996-12-24"
                    )
                )
            },
            codeLookup = { _, _ -> emptyList() },
            performerDetailFetcher = { _, _ -> null },
            clockMs = { 1_000L }
        )

        var emitted: Map<String, String> = emptyMap()
        enricher.enrichMissingCreators(video, "token") { emitted = it }

        assertEquals("1996-12-24", emitted["/cn/actresses/kana-momonogi"])
        assertEquals(
            mapOf("/cn/actresses/kana-momonogi" to "1996-12-24"),
            enricher.loadLocalBirthdays(video)
        )
    }
}
