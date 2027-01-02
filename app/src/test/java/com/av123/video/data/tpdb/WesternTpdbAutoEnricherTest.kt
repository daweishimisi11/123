package com.av123.video.data.tpdb

import com.av123.video.data.db.ActressOverrideDao
import com.av123.video.data.db.ActressOverrideEntity
import com.av123.video.data.db.TpdbNegativeCacheDao
import com.av123.video.data.db.TpdbNegativeCacheEntity
import com.av123.video.data.model.InfoChip
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import com.av123.video.data.source.GURU_SITE_ID
import com.av123.video.data.source.extractActressSlugFromPath
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class WesternTpdbAutoEnricherTest {

    @Test
    fun `classifyTpdbGender and slug extractor recognize western creators`() {
        assertEquals(TpdbGender.MALE, classifyTpdbGender("Male"))
        assertEquals(TpdbGender.MALE, classifyTpdbGender("man"))
        assertEquals(TpdbGender.NON_MALE, classifyTpdbGender("Female"))
        assertEquals(TpdbGender.NON_MALE, classifyTpdbGender("Trans Female"))
        assertEquals(TpdbGender.NON_MALE, classifyTpdbGender("Non-binary"))
        assertEquals(TpdbGender.UNKNOWN, classifyTpdbGender(""))
        assertEquals("jane-doe", extractActressSlugFromPath("/models/jane-doe/"))
    }

    @Test
    fun `TpdbProfileMapper extracts gender and TpdbClient parses rate limit headers`() {
        val json = """
            {
              "data": [
                {
                  "id": "p1",
                  "name": "Jane Doe",
                  "face": "https://cdn.example.com/jane.jpg",
                  "extras": { "gender": "Female" }
                }
              ]
            }
        """.trimIndent()
        val parsed = TpdbProfileMapper.parsePerformersListResponse(json)
        assertEquals(1, parsed.size)
        assertEquals("Female", parsed.first().gender)

        assertEquals(2, TpdbClient.parseRateLimitRemaining(mapOf("x-ratelimit-remaining" to "2")))
        assertEquals(12L, TpdbClient.parseRetryAfterSeconds(mapOf("Retry-After" to "12")))
        assertNull(TpdbClient.parseRetryAfterSeconds(mapOf("Retry-After" to "0")))
    }

    @Test
    fun `normalizeWesternCreatorKey folds unicode whitespace and case`() {
        assertEquals("jane doe", normalizeWesternCreatorKey("  Jane   Doe "))
        assertEquals("", normalizeWesternCreatorKey("   "))
    }

    @Test
    fun `enrichMissingCreators persists to Room, backs off on 429, and drops to serial on low remaining`() =
        runBlocking {
            val overrideDao = FakeOverrideDao()
            val negativeDao = FakeNegativeCacheDao()
            val delays = mutableListOf<Long>()
            val attempts = AtomicInteger(0)
            var nowMs = 1_700_000_000_000L
            val video = Video(
                id = "v1",
                title = "Sample",
                category = "All",
                coverUrl = "https://img.guru.porn/cover.jpg",
                siteId = GURU_SITE_ID,
                infoRows = listOf(
                    VideoInfoRow(
                        label = "Models",
                        value = "John Smith, Alice Eve, Fuzzy Name",
                        chips = listOf(
                            InfoChip(text = "John Smith", path = "/models/john-smith/"),
                            InfoChip(text = "Alice Eve", path = "/models/alice-eve/"),
                            InfoChip(text = "Fuzzy Name", path = "/models/fuzzy-name/")
                        )
                    )
                )
            )

            val enricher = WesternTpdbAutoEnricher(
                overrideDaoProvider = { overrideDao },
                negativeDaoProvider = { negativeDao },
                searcher = { query, _ ->
                    when (query) {
                        "John Smith" -> {
                            if (attempts.getAndIncrement() == 0) {
                                throw TpdbApiException.RateLimited(code = 429, retryAfterSeconds = null)
                            }
                            TpdbSearchResult(
                                candidates = listOf(
                                    TpdbPerformerCandidate(
                                        id = "m1",
                                        name = "John Smith",
                                        avatarUrl = "https://cdn.example.com/john.jpg",
                                        gender = "Male"
                                    )
                                ),
                                rateLimitRemaining = 1
                            )
                        }
                        "Alice Eve" -> TpdbSearchResult(
                            candidates = listOf(
                                TpdbPerformerCandidate(
                                    id = "f1",
                                    name = "Alice Eve",
                                    avatarUrl = "https://cdn.example.com/alice.jpg",
                                    gender = "Female"
                                )
                            ),
                            rateLimitRemaining = 1
                        )
                        else -> TpdbSearchResult(
                            candidates = listOf(
                                // 非精确匹配，应写入 Room 负缓存而不是错误绑定
                                TpdbPerformerCandidate(
                                    id = "bad",
                                    name = "Fuzzy Name Junior",
                                    avatarUrl = "https://cdn.example.com/bad.jpg",
                                    gender = "Male"
                                )
                            )
                        )
                    }
                },
                delayFn = { ms -> delays += ms },
                clockMs = { nowMs }
            )

            val emitted = mutableListOf<WesternCreatorEnrichmentBatch>()
            enricher.enrichMissingCreators(video, token = "tok") { batch ->
                emitted += batch
            }

            assertEquals(listOf(5_000L), delays)
            assertEquals(1, emitted.size)
            val batch = emitted.single()
            assertEquals(TpdbGender.MALE, batch.gendersByPath["/models/john-smith/"])
            assertEquals(TpdbGender.NON_MALE, batch.gendersByPath["/models/alice-eve/"])
            assertNull(batch.gendersByPath["/models/fuzzy-name/"])
            assertNotNull(overrideDao.getByKey("guru:john smith"))
            assertEquals(true, overrideDao.getByKey("guru:john smith")?.forceUseTpdbAvatar)
            assertNotNull(overrideDao.getByKey("guru:alice eve"))
            assertEquals(true, overrideDao.getByKey("guru:alice eve")?.forceUseTpdbAvatar)
            val negEntry = negativeDao.get("western:fuzzy name")
            assertNotNull(negEntry)
            assertTrue(negEntry!!.expiresAtMs > nowMs)

            // 交互期间仅补头像不重排
            val noReorder = WesternTpdbAutoEnricher.applyCreatorAvatarsAndOrder(
                video = video,
                avatarsByPath = batch.avatarsByPath,
                gendersByPath = batch.gendersByPath,
                applyReorder = false
            )
            assertEquals(
                listOf("John Smith", "Alice Eve", "Fuzzy Name"),
                noReorder.infoRows.single().chips.map { it.text }
            )
            assertEquals(
                "https://cdn.example.com/john.jpg",
                noReorder.infoRows.single().chips.first().avatarUrl
            )

            // 释放交互后按 NON_MALE -> UNKNOWN -> MALE 重排
            val reordered = WesternTpdbAutoEnricher.applyCreatorAvatarsAndOrder(
                video = noReorder,
                avatarsByPath = emptyMap(),
                gendersByPath = batch.gendersByPath,
                applyReorder = true
            )
            assertEquals(
                listOf("Alice Eve", "Fuzzy Name", "John Smith"),
                reordered.infoRows.single().chips.map { it.text }
            )

            // 进度条头像仅放行已确认非男性，绝不闪出男性头像
            assertEquals(
                listOf("https://cdn.example.com/alice.jpg"),
                WesternTpdbAutoEnricher.extractConfirmedNonMaleAvatarUrls(reordered, batch.gendersByPath)
            )
            assertTrue(
                WesternTpdbAutoEnricher.extractConfirmedNonMaleAvatarUrls(reordered, emptyMap()).isEmpty()
            )
        }

    @Test
    fun `applyLocalCacheFromRoom prioritizes customAvatarUrl, matches path override first, and clears stale avatar`() =
        runBlocking {
            val overrideDao = FakeOverrideDao()
            overrideDao.upsert(
                ActressOverrideEntity(
                    overrideKey = "path:/models/jane-doe/",
                    normalizedEnglishKey = "jane doe",
                    customAvatarUrl = "https://cdn.example.com/custom-jane.jpg",
                    tpdbPerformerId = "p-1",
                    tpdbAvatarUrl = "https://cdn.example.com/tpdb-jane.jpg",
                    tpdbGender = "Female",
                    updatedAt = 100L
                )
            )
            val enricher = WesternTpdbAutoEnricher(
                overrideDaoProvider = { overrideDao },
                searcher = { _, _ ->
                    TpdbSearchResult(
                        candidates = listOf(
                            TpdbPerformerCandidate(
                                id = "p-1",
                                name = "Jane Doe",
                                avatarUrl = "https://cdn.example.com/tpdb-jane.jpg",
                                gender = "Female",
                                birthday = "1995-05-01"
                            )
                        )
                    )
                }
            )
            val video = Video(
                id = "v2",
                title = "Sample",
                category = "All",
                coverUrl = "https://img.guru.porn/cover.jpg",
                siteId = GURU_SITE_ID,
                infoRows = listOf(
                    VideoInfoRow(
                        label = "Models",
                        value = "Jane Doe",
                        chips = listOf(
                            InfoChip(
                                text = "Jane Doe",
                                path = "/models/jane-doe/",
                                avatarUrl = "https://cdn.example.com/stale.jpg"
                            )
                        )
                    )
                )
            )

            // 首屏读 Room 优先返回自定义头像而非 TPDB 头像
            val local = enricher.applyLocalCacheFromRoom(video)
            assertEquals(
                "https://cdn.example.com/custom-jane.jpg",
                local.video.infoRows.single().chips.single().avatarUrl
            )
            assertEquals(TpdbGender.NON_MALE, local.gendersByPath["/models/jane-doe/"])

            // 补全缺失字段（生日）时不得用 TPDB 头像覆盖已保存的自定义头像
            val batches = mutableListOf<WesternCreatorEnrichmentBatch>()
            enricher.enrichMissingCreators(video, token = "tok") { batches += it }
            assertEquals(1, batches.size)
            assertEquals(
                "https://cdn.example.com/custom-jane.jpg",
                batches.single().avatarsByPath["/models/jane-doe/"]
            )
            assertEquals(
                "1995-05-01",
                batches.single().birthdaysByPath["/models/jane-doe/"]
            )
            assertEquals(
                "https://cdn.example.com/custom-jane.jpg",
                overrideDao.getByKey("path:/models/jane-doe/")?.customAvatarUrl
            )

            // 删除覆盖记录后再次从 Room 同步，应清空残留旧头像
            overrideDao.deleteByKey("path:/models/jane-doe/")
            val afterDelete = enricher.applyLocalCacheFromRoom(local.video)
            assertEquals("", afterDelete.video.infoRows.single().chips.single().avatarUrl)
        }

    @Test
    fun `computeBackoffMs honors Retry-After and falls back to 5s-10s-20s`() {
        assertEquals(15_000L, WesternTpdbAutoEnricher.computeBackoffMs(1, retryAfterSeconds = 15L))
        assertEquals(5_000L, WesternTpdbAutoEnricher.computeBackoffMs(1, retryAfterSeconds = null))
        assertEquals(10_000L, WesternTpdbAutoEnricher.computeBackoffMs(2, retryAfterSeconds = null))
        assertEquals(20_000L, WesternTpdbAutoEnricher.computeBackoffMs(3, retryAfterSeconds = null))
    }

    @Test
    fun `TpdbProfileMapper collects deduplicated imageUrls from face, image, posters, images and thumbnail`() {
        val json = """
            {
              "data": [
                {
                  "id": "p2",
                  "name": "Alice Sample",
                  "face": "https://cdn.example.com/face.jpg",
                  "image": "https://cdn.example.com/main.jpg",
                  "thumbnail": "https://cdn.example.com/thumb.jpg",
                  "posters": [
                    { "url": "https://cdn.example.com/poster1.webp", "size": "large" },
                    { "url": "https://cdn.example.com/main.jpg" },
                    "https://cdn.example.com/poster2.jpg"
                  ],
                  "images": [
                    { "large": "https://cdn.example.com/gallery1.jpg" },
                    "data:image/svg+xml,<svg></svg>"
                  ]
                }
              ]
            }
        """.trimIndent()
        val parsed = TpdbProfileMapper.parsePerformersListResponse(json)
        assertEquals(1, parsed.size)
        val candidate = parsed.single()
        assertEquals("https://cdn.example.com/face.jpg", candidate.avatarUrl)
        assertEquals(
            listOf(
                "https://cdn.example.com/face.jpg",
                "https://cdn.example.com/main.jpg",
                "https://cdn.example.com/poster1.webp",
                "https://cdn.example.com/poster2.jpg",
                "https://cdn.example.com/gallery1.jpg",
                "https://cdn.example.com/thumb.jpg"
            ),
            candidate.imageUrls
        )
    }

    private class FakeOverrideDao : ActressOverrideDao {
        private val map = LinkedHashMap<String, ActressOverrideEntity>()
        private val flow = MutableStateFlow<List<ActressOverrideEntity>>(emptyList())

        override fun observeAll(): Flow<List<ActressOverrideEntity>> = flow
        override suspend fun getAll(): List<ActressOverrideEntity> = map.values.toList()
        override suspend fun getByKey(overrideKey: String): ActressOverrideEntity? = map[overrideKey]
        override suspend fun findBySitePath(path: String): ActressOverrideEntity? =
            map.values.firstOrNull { it.site123avPath == path || it.siteLtxPath == path }
        override suspend fun findAllBySitePath(path: String): List<ActressOverrideEntity> =
            map.values.filter { it.site123avPath == path || it.siteLtxPath == path }
        override suspend fun findByJapaneseName(normalizedJapaneseName: String): ActressOverrideEntity? =
            map.values.firstOrNull { it.normalizedJapaneseName == normalizedJapaneseName }
        override suspend fun findByEnglishKey(normalizedEnglishKey: String): ActressOverrideEntity? =
            map.values.firstOrNull { it.normalizedEnglishKey == normalizedEnglishKey }
        override suspend fun upsert(entity: ActressOverrideEntity) {
            map[entity.overrideKey] = entity
            flow.value = map.values.toList()
        }
        override suspend fun upsertAll(entities: List<ActressOverrideEntity>) {
            entities.forEach { map[it.overrideKey] = it }
            flow.value = map.values.toList()
        }
        override suspend fun clearCustomAvatar(overrideKey: String, updatedAt: Long) {
            map[overrideKey]?.let {
                map[overrideKey] = it.copy(customAvatarUrl = "", updatedAt = updatedAt)
                flow.value = map.values.toList()
            }
        }
        override suspend fun clearTpdbFields(overrideKey: String, updatedAt: Long) {
            map[overrideKey]?.let {
                map[overrideKey] = it.copy(
                    tpdbPerformerId = "",
                    tpdbName = "",
                    tpdbJapaneseName = "",
                    tpdbAvatarUrl = "",
                    forceUseTpdbAvatar = false,
                    tpdbAge = "",
                    tpdbBirthday = "",
                    tpdbHeight = "",
                    tpdbMeasurements = "",
                    tpdbCup = "",
                    tpdbDebut = "",
                    tpdbCareerEndYear = "",
                    tpdbRating = "",
                    tpdbBirthplace = "",
                    tpdbBirthplaceCode = "",
                    tpdbNationality = "",
                    tpdbAstrology = "",
                    tpdbHairColour = "",
                    tpdbEyeColour = "",
                    tpdbWeight = "",
                    tpdbTattoos = "",
                    tpdbPiercings = "",
                    tpdbGender = "",
                    tpdbAliasesJson = "",
                    tpdbBio = "",
                    updatedAt = updatedAt
                )
                flow.value = map.values.toList()
            }
        }
        override suspend fun deleteByKey(overrideKey: String) {
            map.remove(overrideKey)
            flow.value = map.values.toList()
        }
        override suspend fun clear() {
            map.clear()
            flow.value = emptyList()
        }
    }

    private class FakeNegativeCacheDao : TpdbNegativeCacheDao {
        private val map = LinkedHashMap<String, TpdbNegativeCacheEntity>()

        override suspend fun get(lookupKey: String): TpdbNegativeCacheEntity? = map[lookupKey]
        override suspend fun upsert(entity: TpdbNegativeCacheEntity) {
            map[entity.lookupKey] = entity
        }
        override suspend fun delete(lookupKey: String) {
            map.remove(lookupKey)
        }
        override suspend fun deleteExpired(nowMs: Long) {
            map.entries.removeAll { it.value.expiresAtMs <= nowMs }
        }
        override suspend fun clear() {
            map.clear()
        }
    }
}
