package com.av123.video.data.source

import com.av123.video.data.db.ActressOverrideDao
import com.av123.video.data.db.ActressOverrideEntity
import com.av123.video.data.db.FollowedActressDao
import com.av123.video.data.db.FollowedActressEntity
import com.av123.video.data.model.ActressProfile
import com.av123.video.data.repository.ActressOverrideRepository
import com.av123.video.data.tpdb.TpdbPerformerCandidate
import com.av123.video.data.tpdb.WesternTpdbAutoEnricher
import com.av123.video.data.model.InfoChip
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import com.av123.video.data.tpdb.TpdbSearchResult
import com.av123.video.ui.screens.channels.isActressesIndexPath
import com.av123.video.ui.screens.channels.isGenresIndexPath
import com.av123.video.ui.screens.channels.isSitesIndexPath
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuruBatch4Test {

    @Test
    fun pathPredicates_distinguishGuruIndexRoutesFromEntityDetailRoutes() {
        assertTrue(isGenresIndexPath("/tags/"))
        assertTrue(isGenresIndexPath("/categories/"))
        assertTrue(isGenresIndexPath("/cn/genres"))
        assertFalse(isGenresIndexPath("/tags/anal/"))

        assertTrue(isActressesIndexPath("/models/"))
        assertTrue(isActressesIndexPath("/models/title/"))
        assertTrue(isActressesIndexPath("/models/total-videos/"))
        assertTrue(isActressesIndexPath("/models/2/"))
        assertFalse(isActressesIndexPath("/models/ellie-nova/"))

        assertTrue(isSitesIndexPath("/sites/"))
        assertTrue(isSitesIndexPath("/sites/title-az/"))
        assertTrue(isSitesIndexPath("/sites/title-za/"))
        assertTrue(isSitesIndexPath("/sites/total-videos/"))
        assertTrue(isSitesIndexPath("/sites/3/"))
        assertFalse(isSitesIndexPath("/sites/daughter-swap/"))

        assertNull(extractActressSlugFromPath("/models/"))
        assertNull(extractActressSlugFromPath("/models/title/"))
        assertNull(extractActressSlugFromPath("/models/total-videos/"))
        assertNull(extractActressSlugFromPath("/models/top-rated/"))
        assertNull(extractActressSlugFromPath("/models/2/"))
        assertEquals("ellie-nova", extractActressSlugFromPath("/models/ellie-nova/"))
    }

    @Test
    fun modelFilters_localizeGenderAndSortLabels() {
        assertEquals("女性", GuruParsers.localizeGuruOptionLabel("Female"))
        assertEquals("男性", GuruParsers.localizeGuruOptionLabel("Male"))
        assertEquals("名称", GuruParsers.localizeGuruOptionLabel("Alphabetically"))
        assertEquals("名称 A-Z", GuruParsers.localizeGuruOptionLabel("Alphabetically A-Z"))
        assertEquals("名称 Z-A", GuruParsers.localizeGuruOptionLabel("Alphabetically Z-A"))
        assertEquals("视频数", GuruParsers.localizeGuruOptionLabel("Total Videos"))
        assertEquals("视频数", GuruParsers.localizeGuruOptionLabel("Many Videos"))
        assertTrue(SiteCapabilities.GURU.supportsSearchSuggestions)
        assertFalse(SiteCapabilities.DEFAULT_JAV.supportsSearchSuggestions)
    }

    @Test
    fun liveGuruFixes_alphabetLabelActiveSortRetainedTitleSanitizedAndAssetConfigSuggestionsEnabled() {
        // 1. 线上 /models/total-videos/ 下拉中移除了当前选中的 total-videos，且字母行 label 为 Alphabet
        val liveModelsHtml = """
            <div class="filters-container-models">
              <div class="form">
                <div class="form-row">
                  <label>Sort</label>
                  <div class="select sort-wrap">
                    <div class="select__label sort-btn"><div class="label">Total Videos</div></div>
                    <div class="select__list sort-list">
                      <ul>
                        <li><a href="https://www.guru.porn/models/top-rated/">Top Rated</a></li>
                        <li><a href="https://www.guru.porn/models/title/">Alphabetically</a></li>
                        <li><a href="https://www.guru.porn/models/">Most Viewed</a></li>
                      </ul>
                    </div>
                  </div>
                </div>
                <div class="form-row">
                  <label>Alphabet</label>
                  <div class="select sort-wrap">
                    <div class="select__list sort-list alphabet-list">
                      <ul class="alphabet">
                        <li><a href="https://www.guru.porn/models/?section=A" data-section="A">A</a></li>
                        <li><a href="https://www.guru.porn/models/?section=B" data-section="B">B</a></li>
                      </ul>
                    </div>
                  </div>
                </div>
              </div>
            </div>
        """.trimIndent()
        val modelsPage = GuruParsers.parseModelsIndex(liveModelsHtml, "https://www.guru.porn/", "/models/total-videos/")
        val sortGroup = modelsPage.filters.first { it.key == "sort" }
        assertEquals("total-videos", sortGroup.selectedValue)
        assertEquals("视频数", sortGroup.selectedLabel)
        assertEquals(listOf("", "title", "total-videos"), sortGroup.options.map { it.value })
        assertTrue(modelsPage.filters.any { it.key == "section" && it.label == "字母" })

        // 2. 清理搜索标题偶发泄漏的 <v> / </v> 标签
        assertEquals(
            "[Studio] - Sample Title - Replaced with Next Scene",
            GuruParsers.sanitizeVideoTitle("[Studio] - Sample Title</v> - Replaced with <v>Next Scene")
        )

        // 3. 验证 assets/site-config.json 显式开启 guru 搜索联想能力（防止反序列化默认为 false）
        val assetFile = listOf(
            java.io.File("src/main/assets/site-config.json"),
            java.io.File("app/src/main/assets/site-config.json")
        ).first { it.isFile }
        val bundle = SiteConfigLoader.siteConfigJson.decodeFromString(
            SiteConfigBundle.serializer(),
            assetFile.readText()
        )
        val guru = bundle.sites.firstOrNull { it.id == GURU_SITE_ID }
        assertNotNull(guru)
        assertTrue(guru!!.effectiveCapabilities().supportsSearchSuggestions)
        assertFalse(guru.effectiveCapabilities().supportsMultilingualTitle)
    }

    @Test
    fun isolatedActressOverrideRepository_handlesSingleWordGuruModelViaUnifiedRoomCache() = runBlocking {
        val overrideDao = InMemoryOverrideDao()
        val followedDao = InMemoryFollowedDao()
        val overrideRepo = ActressOverrideRepository(
            overrideDao = overrideDao,
            followedActressDao = followedDao,
            crossSiteActressResolver = null
        )
        val enricher = WesternTpdbAutoEnricher(
            overrideDaoProvider = { overrideDao },
            searcher = { _, _ -> TpdbSearchResult(emptyList()) }
        )

        val baseProfile = ActressProfile(
            name = "Anastasia",
            avatarUrl = "https://www.guru.porn/contents/models/1/1.jpg",
            meta = "Ukraine",
            videos = "12",
            views = "45K",
            siteId = GURU_SITE_ID
        )
        val detailVideo = Video(
            id = "v-anastasia",
            title = "Sample",
            category = "All",
            coverUrl = "https://www.guru.porn/cover.jpg",
            siteId = GURU_SITE_ID,
            infoRows = listOf(
                VideoInfoRow(
                    label = "演员",
                    value = "Anastasia",
                    chips = listOf(InfoChip(text = "Anastasia", path = "/models/anastasia/"))
                )
            )
        )
        val candidate = TpdbPerformerCandidate(
            id = "tpdb-99",
            name = "Anastasia",
            avatarUrl = "https://cdn.metadataapi.net/anastasia.jpg",
            gender = "Female",
            age = "26岁",
            height = "168cm",
            debut = "2020",
            aliases = listOf("Nastya"),
            bio = "Sample bio"
        )

        val applied = overrideRepo.applyTpdbCandidate(
            siteId = GURU_SITE_ID,
            sitePath = "/models/anastasia/",
            baseProfile = baseProfile,
            peerMatch = null,
            candidate = candidate,
            forceUseTpdbAvatar = false
        )

        // Guru 统一采用「自定义头像 > TPDB 头像 > 原站头像」，即使旧记录 forceUseTpdbAvatar=false 也优先 TPDB
        assertEquals("https://cdn.metadataapi.net/anastasia.jpg", applied.avatarUrl)
        assertTrue(applied.hasTpdbEnrichment)
        assertTrue(applied.meta.contains("Ukraine"))
        assertTrue(applied.meta.contains("26岁"))
        assertEquals("2020", applied.debut)

        // 123av 默认集群在 forceUseTpdbAvatar=false 时仍保持原站头像优先
        val defaultSiteProfile = baseProfile.copy(
            avatarUrl = "https://123av.com/contents/models/1/1.jpg",
            siteId = com.av123.video.data.model.DEFAULT_SITE_ID
        )
        assertEquals(
            "https://123av.com/contents/models/1/1.jpg",
            com.av123.video.data.repository.mergeActressProfileWithOverride(
                defaultSiteProfile,
                overrideDao.getByKey("guru:anastasia")
            ).avatarUrl
        )

        val stored = overrideDao.getByKey("guru:anastasia")
        assertNotNull(stored)
        assertEquals("", stored!!.site123avPath)
        assertEquals("", stored.siteLtxPath)

        val reloaded = overrideRepo.applyOverride(GURU_SITE_ID, "/models/anastasia/", baseProfile)
        assertEquals("https://cdn.metadataapi.net/anastasia.jpg", reloaded.avatarUrl)
        assertEquals("Sample bio", reloaded.bio)

        val enrichedFromRoom = enricher.applyLocalCacheFromRoom(detailVideo)
        assertEquals(
            "https://cdn.metadataapi.net/anastasia.jpg",
            enrichedFromRoom.avatarsByPath["/models/anastasia/"]
        )

        // 自定义头像优先级高于 TPDB 头像，详情页与演员页读同一份 Room 记录保持一致
        val withCustom = overrideRepo.saveCustomAvatar(
            siteId = GURU_SITE_ID,
            sitePath = "/models/anastasia/",
            baseProfile = baseProfile,
            peerMatch = null,
            avatarUrl = "https://cdn.example.com/custom-anastasia.jpg"
        )
        assertEquals("https://cdn.example.com/custom-anastasia.jpg", withCustom.avatarUrl)
        val afterCustom = enricher.applyLocalCacheFromRoom(enrichedFromRoom.video)
        assertEquals(
            "https://cdn.example.com/custom-anastasia.jpg",
            afterCustom.video.infoRows.single().chips.single().avatarUrl
        )

        overrideRepo.clearCustomAvatar(GURU_SITE_ID, "/models/anastasia/", baseProfile, peerMatch = null)
        val cleared = overrideRepo.clearTpdbEnrichment(
            siteId = GURU_SITE_ID,
            sitePath = "/models/anastasia/",
            baseProfile = baseProfile,
            peerMatch = null
        )
        assertFalse(cleared.hasTpdbEnrichment)
        assertEquals("https://www.guru.porn/contents/models/1/1.jpg", cleared.avatarUrl)
        assertNull(overrideDao.getByKey("guru:anastasia"))
        val afterClear = enricher.applyLocalCacheFromRoom(afterCustom.video)
        assertEquals("", afterClear.video.infoRows.single().chips.single().avatarUrl)
    }

    private class InMemoryOverrideDao : ActressOverrideDao {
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
        override suspend fun deleteByKey(overrideKey: String) {
            map.remove(overrideKey)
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
                    tpdbHeight = "",
                    tpdbMeasurements = "",
                    tpdbCup = "",
                    tpdbDebut = "",
                    tpdbAliasesJson = "",
                    tpdbBio = "",
                    updatedAt = updatedAt
                )
                flow.value = map.values.toList()
            }
        }
        override suspend fun clear() {
            map.clear()
            flow.value = emptyList()
        }
    }

    private class InMemoryFollowedDao : FollowedActressDao {
        private val map = LinkedHashMap<String, FollowedActressEntity>()
        private val flow = MutableStateFlow<List<FollowedActressEntity>>(emptyList())

        override fun observeAll(): Flow<List<FollowedActressEntity>> = flow
        override fun observeByPath(path: String): Flow<FollowedActressEntity?> =
            MutableStateFlow(map[path])
        override fun observeByJapaneseName(japaneseName: String): Flow<FollowedActressEntity?> =
            MutableStateFlow(map.values.firstOrNull { it.japaneseName == japaneseName })
        override suspend fun getAll(): List<FollowedActressEntity> = map.values.toList()
        override suspend fun get(path: String): FollowedActressEntity? = map[path]
        override suspend fun getByJapaneseName(japaneseName: String): FollowedActressEntity? =
            map.values.firstOrNull { it.japaneseName == japaneseName }
        override suspend fun upsert(entity: FollowedActressEntity) {
            map[entity.path] = entity
            flow.value = map.values.toList()
        }
        override suspend fun upsertAll(entities: List<FollowedActressEntity>) {
            entities.forEach { map[it.path] = it }
            flow.value = map.values.toList()
        }
        override suspend fun delete(path: String) {
            map.remove(path)
            flow.value = map.values.toList()
        }
        override suspend fun updateUnreadFlag(path: String, hasUnreadUpdate: Boolean) {
            map[path]?.let {
                map[path] = it.copy(hasUnreadUpdate = hasUnreadUpdate)
                flow.value = map.values.toList()
            }
        }
        override suspend fun clear() {
            map.clear()
            flow.value = emptyList()
        }
    }
}
