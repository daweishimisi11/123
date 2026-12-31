package com.av123.video.data.tpdb

import com.av123.video.data.model.InfoChip
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import com.av123.video.data.source.GURU_SITE_ID
import com.av123.video.data.source.extractActressSlugFromPath
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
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
    fun `WesternTpdbCacheStore persists positives permanently and expires negatives after ttl`() {
        var nowMs = 1_700_000_000_000L
        val tempFile = File.createTempFile("western_tpdb_test", ".json").apply { deleteOnExit() }
        try {
            val store = WesternTpdbCacheStore(
                persistFile = tempFile,
                negativeTtlMs = WesternTpdbCacheStore.DEFAULT_NEGATIVE_TTL_MS,
                clockMs = { nowMs }
            )
            store.putPositive(
                "Jane Doe",
                TpdbPerformerCandidate(
                    id = "1",
                    name = "Jane Doe",
                    avatarUrl = "https://cdn.example.com/jane.jpg",
                    gender = "Female"
                )
            )
            store.putNegative("Unknown Person")

            val reloaded = WesternTpdbCacheStore(
                persistFile = tempFile,
                negativeTtlMs = WesternTpdbCacheStore.DEFAULT_NEGATIVE_TTL_MS,
                clockMs = { nowMs }
            )
            val hit = reloaded.lookup("  jane   doe ")
            assertTrue(hit is WesternTpdbCacheLookup.Hit)
            assertEquals(TpdbGender.NON_MALE, (hit as WesternTpdbCacheLookup.Hit).entry.genderClass)
            assertTrue(reloaded.lookup("unknown person") is WesternTpdbCacheLookup.NegativeHit)

            // 推进 22 天，负缓存失效，正缓存仍在
            nowMs += 22L * 24L * 60L * 60L * 1_000L
            assertTrue(reloaded.lookup("unknown person") is WesternTpdbCacheLookup.Miss)
            assertTrue(reloaded.lookup("Jane Doe") is WesternTpdbCacheLookup.Hit)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun `enrichMissingCreators matches exact names, backs off on 429, and drops to serial on low remaining`() =
        runBlocking {
            val store = WesternTpdbCacheStore()
            val delays = mutableListOf<Long>()
            val attempts = AtomicInteger(0)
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
                cacheStore = store,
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
                                // 非精确匹配，应写入负缓存而不是错误绑定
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
                delayFn = { ms -> delays += ms }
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
            assertTrue(store.lookup("Fuzzy Name") is WesternTpdbCacheLookup.NegativeHit)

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
    fun `computeBackoffMs honors Retry-After and falls back to 5s-10s-20s`() {
        assertEquals(15_000L, WesternTpdbAutoEnricher.computeBackoffMs(1, retryAfterSeconds = 15L))
        assertEquals(5_000L, WesternTpdbAutoEnricher.computeBackoffMs(1, retryAfterSeconds = null))
        assertEquals(10_000L, WesternTpdbAutoEnricher.computeBackoffMs(2, retryAfterSeconds = null))
        assertEquals(20_000L, WesternTpdbAutoEnricher.computeBackoffMs(3, retryAfterSeconds = null))
    }

    @Test
    fun `WesternTpdbCacheStore resolves canonical name and aliases without extra network miss`() {
        val store = WesternTpdbCacheStore()
        store.putPositive(
            "Jane Stage",
            TpdbPerformerCandidate(
                id = "p-alias",
                name = "Jane Canonical",
                avatarUrl = "https://cdn.example.com/jane.jpg",
                gender = "Female",
                aliases = listOf("Janie D", "Jane Alt")
            )
        )

        val byCanonical = store.lookup("jane canonical")
        assertTrue(byCanonical is WesternTpdbCacheLookup.Hit)
        assertEquals(TpdbGender.NON_MALE, (byCanonical as WesternTpdbCacheLookup.Hit).entry.genderClass)

        val byAlias = store.lookup("  Janie   D ")
        assertTrue(byAlias is WesternTpdbCacheLookup.Hit)
        assertEquals("p-alias", (byAlias as WesternTpdbCacheLookup.Hit).entry.id)

        // 删除任意别称可一并清理正缓存及别名索引
        store.remove("Jane Alt")
        assertTrue(store.lookup("Jane Stage") is WesternTpdbCacheLookup.Miss)
        assertTrue(store.lookup("Jane Canonical") is WesternTpdbCacheLookup.Miss)
        assertTrue(store.lookup("Janie D") is WesternTpdbCacheLookup.Miss)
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
}
