package com.av123.video.data.repository

import com.av123.video.data.crosssite.CrossSiteActressMatch
import com.av123.video.data.crosssite.CrossSiteActressResolver
import com.av123.video.data.crosssite.CrossSiteRateLimiter
import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.db.ActressOverrideDao
import com.av123.video.data.db.ActressOverrideEntity
import com.av123.video.data.db.FollowedActressDao
import com.av123.video.data.db.FollowedActressEntity
import com.av123.video.data.model.ActressProfile
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteConfigBundle
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.tpdb.TpdbPerformerCandidate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActressOverrideRepositoryTest {

    private class FakeOverrideDao : ActressOverrideDao {
        val store = linkedMapOf<String, ActressOverrideEntity>()
        private val flow = MutableStateFlow<List<ActressOverrideEntity>>(emptyList())
        override fun observeAll(): Flow<List<ActressOverrideEntity>> = flow
        override suspend fun getAll(): List<ActressOverrideEntity> = store.values.toList()
        override suspend fun getByKey(overrideKey: String): ActressOverrideEntity? = store[overrideKey]
        override suspend fun findBySitePath(path: String): ActressOverrideEntity? =
            store.values.firstOrNull { it.site123avPath == path || it.siteLtxPath == path }
        override suspend fun findAllBySitePath(path: String): List<ActressOverrideEntity> =
            store.values.filter { it.site123avPath == path || it.siteLtxPath == path }
        override suspend fun findByJapaneseName(normalizedJapaneseName: String): ActressOverrideEntity? =
            store.values.firstOrNull { it.normalizedJapaneseName == normalizedJapaneseName && it.normalizedJapaneseName.isNotBlank() }
        override suspend fun findByEnglishKey(normalizedEnglishKey: String): ActressOverrideEntity? =
            store.values.firstOrNull { it.normalizedEnglishKey == normalizedEnglishKey && it.normalizedEnglishKey.isNotBlank() }
        override suspend fun upsert(entity: ActressOverrideEntity) {
            store[entity.overrideKey] = entity
            flow.value = store.values.toList()
        }
        override suspend fun upsertAll(entities: List<ActressOverrideEntity>) {
            entities.forEach { store[it.overrideKey] = it }
            flow.value = store.values.toList()
        }
        override suspend fun clearCustomAvatar(overrideKey: String, updatedAt: Long) {
            store[overrideKey]?.let { store[overrideKey] = it.copy(customAvatarUrl = "", updatedAt = updatedAt) }
            flow.value = store.values.toList()
        }
        override suspend fun clearTpdbFields(overrideKey: String, updatedAt: Long) {
            store[overrideKey]?.let {
                store[overrideKey] = it.copy(
                    tpdbPerformerId = "", tpdbName = "", tpdbJapaneseName = "", tpdbAvatarUrl = "",
                    forceUseTpdbAvatar = false, tpdbAge = "", tpdbHeight = "", tpdbMeasurements = "",
                    tpdbCup = "", tpdbDebut = "", tpdbAliasesJson = "", tpdbBio = "", updatedAt = updatedAt
                )
            }
            flow.value = store.values.toList()
        }
        override suspend fun deleteByKey(overrideKey: String) {
            store.remove(overrideKey)
            flow.value = store.values.toList()
        }
        override suspend fun clear() {
            store.clear()
            flow.value = emptyList()
        }
    }

    private class FakeFollowedDao : FollowedActressDao {
        val store = linkedMapOf<String, FollowedActressEntity>()
        private val flow = MutableStateFlow<List<FollowedActressEntity>>(emptyList())
        override fun observeAll(): Flow<List<FollowedActressEntity>> = flow
        override fun observeByPath(path: String): Flow<FollowedActressEntity?> = MutableStateFlow(store[path])
        override fun observeByJapaneseName(japaneseName: String): Flow<FollowedActressEntity?> =
            MutableStateFlow(store.values.firstOrNull { it.japaneseName == japaneseName })
        override suspend fun get(path: String): FollowedActressEntity? = store[path]
        override suspend fun getByJapaneseName(japaneseName: String): FollowedActressEntity? =
            store.values.firstOrNull { it.japaneseName == japaneseName && it.japaneseName.isNotBlank() }
        override suspend fun getAll(): List<FollowedActressEntity> = store.values.toList()
        override suspend fun upsert(entity: FollowedActressEntity) {
            store[entity.path] = entity
            flow.value = store.values.toList()
        }
        override suspend fun upsertAll(entities: List<FollowedActressEntity>) {
            entities.forEach { store[it.path] = it }
            flow.value = store.values.toList()
        }
        override suspend fun updateUnreadFlag(path: String, hasUnreadUpdate: Boolean) {
            store[path]?.let {
                store[path] = it.copy(hasUnreadUpdate = hasUnreadUpdate)
                flow.value = store.values.toList()
            }
        }
        override suspend fun delete(path: String) {
            store.remove(path)
            flow.value = store.values.toList()
        }
        override suspend fun clear() {
            store.clear()
            flow.value = emptyList()
        }
    }

    private class FakeMappingDao : ActressMappingDao {
        val store = linkedMapOf<String, ActressMappingEntity>()
        override suspend fun getByMatchKey(matchKey: String): ActressMappingEntity? = store[matchKey]
        override suspend fun get(normalizedJapaneseName: String): ActressMappingEntity? =
            store.values.firstOrNull { it.normalizedJapaneseName == normalizedJapaneseName && it.normalizedJapaneseName.isNotBlank() }
        override suspend fun findByEnglishKey(normalizedEnglishKey: String): ActressMappingEntity? =
            store.values.firstOrNull { it.normalizedEnglishKey == normalizedEnglishKey && it.normalizedEnglishKey.isNotBlank() }
        override suspend fun findBySitePath(path: String): ActressMappingEntity? =
            store.values.firstOrNull { it.site123avPath == path || it.siteLtxPath == path }
        override suspend fun findAllBySitePath(path: String): List<ActressMappingEntity> =
            store.values.filter { it.site123avPath == path || it.siteLtxPath == path }
        override fun observeAll(): Flow<List<ActressMappingEntity>> = MutableStateFlow(store.values.toList())
        override suspend fun getAll(): List<ActressMappingEntity> = store.values.toList()
        override suspend fun getManualBindings(): List<ActressMappingEntity> = store.values.filter { it.isManualBinding }
        override suspend fun upsert(entity: ActressMappingEntity) { store[entity.matchKey] = entity }
        override suspend fun upsertAll(entities: List<ActressMappingEntity>) { entities.forEach { store[it.matchKey] = it } }
        override suspend fun deleteByMatchKey(matchKey: String) { store.remove(matchKey) }
        override suspend fun clear() { store.clear() }
    }

    @Test
    fun mergeActressProfileWithOverride_respectsPriorityAndNonEmptyFillOnly() {
        val base123 = ActressProfile(
            name = "Yua Mikami",
            avatarUrl = "https://cdn.123av.example/yua.jpg",
            meta = "159cm · D罩杯",
            debut = "",
            japaneseName = "",
            siteId = DEFAULT_SITE_ID
        )
        val override = ActressOverrideEntity(
            overrideKey = "ja:三上悠亜",
            customAvatarUrl = "",
            tpdbPerformerId = "tpdb-1",
            tpdbName = "Yua Mikami",
            tpdbJapaneseName = "三上悠亜",
            tpdbAvatarUrl = "https://cdn.theporndb.net/face.jpg",
            forceUseTpdbAvatar = false,
            tpdbAge = "33岁",
            tpdbHeight = "160cm",
            tpdbMeasurements = "76-56-89",
            tpdbCup = "E罩杯",
            tpdbDebut = "2015",
            tpdbAliasesJson = """["Yua Mikami","三上悠亜","鬼頭桃菜"]""",
            tpdbBio = "Retired idol",
            updatedAt = 100L
        )

        // 不强制覆盖时保留 123av 原头像，仅补全缺失的年龄/三围/日文名/出道年/别名/简介
        val merged = mergeActressProfileWithOverride(base123, override, "https://ltxjav.example")
        assertEquals("https://cdn.123av.example/yua.jpg", merged.avatarUrl)
        assertEquals("三上悠亜", merged.japaneseName)
        assertEquals("159cm · D罩杯 · 33岁 · 76-56-89", merged.meta)
        assertEquals("2015", merged.debut)
        assertEquals(listOf("鬼頭桃菜"), merged.aliases)
        assertEquals("Retired idol", merged.bio)
        assertFalse(merged.hasCustomAvatar)
        assertTrue(merged.hasTpdbEnrichment)

        // 开启强制 TPDB 头像时覆盖原站头像；设置自定义头像时最高优先
        val forced = mergeActressProfileWithOverride(base123, override.copy(forceUseTpdbAvatar = true))
        assertEquals("https://cdn.theporndb.net/face.jpg", forced.avatarUrl)
        val custom = mergeActressProfileWithOverride(
            base123,
            override.copy(forceUseTpdbAvatar = true, customAvatarUrl = "https://custom.example/a.jpg")
        )
        assertEquals("https://custom.example/a.jpg", custom.avatarUrl)
        assertTrue(custom.hasCustomAvatar)
    }

    @Test
    fun mergeActressProfileWithOverride_computesDynamicAgeFromBirthday() {
        val base = ActressProfile(
            name = "Kelly Collins",
            meta = "",
            siteId = "guru"
        )
        val override = ActressOverrideEntity(
            overrideKey = "guru:kelly collins",
            tpdbPerformerId = "tpdb-kelly",
            tpdbName = "Kelly Collins",
            tpdbAge = "20岁",
            tpdbBirthday = "1999-08-15",
            tpdbHeight = "165cm",
            updatedAt = 1L
        )
        val beforeBirthday = mergeActressProfileWithOverride(
            profile = base,
            override = override,
            today = java.time.LocalDate.of(2026, 8, 14)
        )
        assertEquals("1999-08-15 · 26岁 · 165cm", beforeBirthday.meta)

        val onBirthday = mergeActressProfileWithOverride(
            profile = base,
            override = override,
            today = java.time.LocalDate.of(2026, 8, 15)
        )
        assertEquals("1999-08-15 · 27岁 · 165cm", onBirthday.meta)

        // 若旧记录已有 `tpdbBirthday` 但原站已提供年龄，则只补出生日期不重复追加年龄
        val existingAge = mergeActressProfileWithOverride(
            profile = base.copy(meta = "27岁"),
            override = override,
            today = java.time.LocalDate.of(2026, 12, 28)
        )
        assertEquals("27岁 · 1999-08-15 · 165cm", existingAge.meta)
    }

    @Test
    fun mergeActressProfileWithOverride_mergesExtendedTpdbFieldsAndDropsNoPlaceholders() {
        val base = ActressProfile(name = "Kama Oxi", siteId = "guru")
        val override = ActressOverrideEntity(
            overrideKey = "guru:kama oxi",
            tpdbPerformerId = "tpdb-kama",
            tpdbName = "Kama Oxi",
            tpdbRating = "4.63",
            tpdbBirthplace = "Kiev, Ukraine",
            tpdbBirthplaceCode = "UA",
            tpdbNationality = "Ukrainian",
            tpdbAstrology = "Scorpio",
            tpdbHairColour = "Black",
            tpdbEyeColour = "Hazel",
            tpdbWeight = "45kg",
            tpdbTattoos = "No",
            tpdbPiercings = "No Piercings",
            tpdbDebut = "2022",
            tpdbCareerEndYear = "2026",
            updatedAt = 1L
        )
        val merged = mergeActressProfileWithOverride(base, override)
        assertEquals("4.63", merged.rating)
        assertEquals("Kiev, Ukraine", merged.birthplace)
        assertEquals("UA", merged.birthplaceCode)
        assertEquals("Ukrainian", merged.nationality)
        assertEquals("Scorpio", merged.astrology)
        assertEquals("Black", merged.hairColour)
        assertEquals("Hazel", merged.eyeColour)
        assertEquals("45kg", merged.weight)
        assertEquals("", merged.tattoos)
        assertEquals("", merged.piercings)
        assertEquals("2022", merged.debut)
        assertEquals("2026", merged.careerEndYear)
    }

    @Test
    fun saveAndClearCustomAvatarAndTpdb_sharesAcrossSitesAndSyncsFollowed() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val overrideDao = FakeOverrideDao()
            val followedDao = FakeFollowedDao()
            val mappingDao = FakeMappingDao()
            val registry = SiteRegistry(
                bundleProvider = {
                    SiteConfigBundle(
                        sites = listOf(
                            JsoupSiteConfig(id = DEFAULT_SITE_ID, baseUrl = "https://123av.example", localePath = "cn"),
                            JsoupSiteConfig(id = LTXJAV_SITE_ID, baseUrl = "https://ltxjav.example")
                        )
                    )
                }
            )
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = mappingDao,
                rateLimiter = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope)
            )
            val repo = ActressOverrideRepository(
                overrideDao = overrideDao,
                followedActressDao = followedDao,
                crossSiteActressResolver = resolver,
                ltxBaseUrlProvider = { "https://ltxjav.example" }
            )

            followedDao.upsert(
                FollowedActressEntity(
                    path = "/cn/actresses/arisu-miyuki",
                    name = "Arisu Miyuki",
                    avatarUrl = "https://123av.example/orig.jpg",
                    meta = "",
                    followedAt = 1L,
                    primarySiteId = DEFAULT_SITE_ID
                )
            )

            val base123 = ActressProfile(
                name = "Arisu Miyuki",
                avatarUrl = "https://123av.example/orig.jpg",
                siteId = DEFAULT_SITE_ID
            )
            val peerLtx = CrossSiteActressMatch(
                siteId = LTXJAV_SITE_ID,
                path = "/idol/miyuki-alice",
                name = "Miyuki Alice",
                japaneseName = ""
            )

            val afterCustom = repo.saveCustomAvatar(
                siteId = DEFAULT_SITE_ID,
                sitePath = "/cn/actresses/arisu-miyuki",
                baseProfile = base123,
                peerMatch = peerLtx,
                avatarUrl = "https://custom.example/new.jpg"
            )
            assertEquals("https://custom.example/new.jpg", afterCustom.avatarUrl)
            assertEquals("https://custom.example/new.jpg", followedDao.get("/cn/actresses/arisu-miyuki")?.avatarUrl)

            // 对端 LTX 页直接共用同一个自定义头像与 TPDB 资料
            val ltxApplied = repo.applyOverride(
                siteId = LTXJAV_SITE_ID,
                sitePath = "/idol/miyuki-alice",
                baseProfile = ActressProfile(
                    name = "Miyuki Alice",
                    avatarUrl = "https://ltxjav.example/avatars/miyuki.webp",
                    siteId = LTXJAV_SITE_ID
                )
            )
            assertEquals("https://custom.example/new.jpg", ltxApplied.avatarUrl)

            // 再应用 TPDB 资料并清除自定义头像，确认恢复到 TPDB/原站头像且空记录被清理
            repo.applyTpdbCandidate(
                siteId = DEFAULT_SITE_ID,
                sitePath = "/cn/actresses/arisu-miyuki",
                baseProfile = base123,
                peerMatch = peerLtx,
                candidate = TpdbPerformerCandidate(
                    id = "p-1",
                    name = "Arisu Miyuki",
                    japaneseName = "有栖みゆき",
                    avatarUrl = "https://cdn.theporndb.net/face.jpg",
                    age = "25岁"
                ),
                forceUseTpdbAvatar = false
            )
            val afterClearAvatar = repo.clearCustomAvatar(
                siteId = DEFAULT_SITE_ID,
                sitePath = "/cn/actresses/arisu-miyuki",
                baseProfile = base123,
                peerMatch = peerLtx
            )
            assertEquals("https://123av.example/orig.jpg", afterClearAvatar.avatarUrl)
            assertNotNull(overrideDao.findBySitePath("/cn/actresses/arisu-miyuki"))

            val afterClearTpdb = repo.clearTpdbEnrichment(
                siteId = DEFAULT_SITE_ID,
                sitePath = "/cn/actresses/arisu-miyuki",
                baseProfile = base123,
                peerMatch = peerLtx
            )
            assertEquals("", afterClearTpdb.japaneseName)
            assertNull(overrideDao.findBySitePath("/cn/actresses/arisu-miyuki"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun localCroppedFileAvatar_hasHighestPriorityAndEvictsReplacedOldAvatars() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val overrideDao = FakeOverrideDao()
            val followedDao = FakeFollowedDao()
            val mappingDao = FakeMappingDao()
            val registry = SiteRegistry(
                bundleProvider = {
                    SiteConfigBundle(
                        sites = listOf(
                            JsoupSiteConfig(id = DEFAULT_SITE_ID, baseUrl = "https://123av.example", localePath = "cn"),
                            JsoupSiteConfig(id = LTXJAV_SITE_ID, baseUrl = "https://ltxjav.example")
                        )
                    )
                }
            )
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = mappingDao,
                rateLimiter = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope)
            )
            val evicted = mutableListOf<String>()
            val deletedLocal = mutableListOf<String>()
            val repo = ActressOverrideRepository(
                overrideDao = overrideDao,
                followedActressDao = followedDao,
                crossSiteActressResolver = resolver,
                ltxBaseUrlProvider = { "https://ltxjav.example" },
                onEvictReplacedAvatar = { evicted += it },
                onDeleteLocalAvatar = { deletedLocal += it }
            )

            val base123 = ActressProfile(
                name = "Yua Mikami",
                avatarUrl = "https://123av.example/yua.jpg",
                japaneseName = "三上悠亜",
                siteId = DEFAULT_SITE_ID
            )
            val crop1 = "file:///data/user/0/com.av123.video/files/actress-avatars/avatar_1.jpg"
            val crop2 = "file:///data/user/0/com.av123.video/files/actress-avatars/avatar_2.jpg"

            val saved1 = repo.saveCustomAvatar(DEFAULT_SITE_ID, "/cn/actresses/yua-mikami", base123, null, crop1)
            assertEquals(crop1, saved1.avatarUrl)
            assertTrue(saved1.hasCustomAvatar)
            assertTrue("https://123av.example/yua.jpg" in evicted)

            val saved2 = repo.saveCustomAvatar(DEFAULT_SITE_ID, "/cn/actresses/yua-mikami", base123, null, crop2)
            assertEquals(crop2, saved2.avatarUrl)
            assertTrue(crop1 in evicted)
            assertTrue(crop1 in deletedLocal)

            val cleared = repo.clearCustomAvatar(DEFAULT_SITE_ID, "/cn/actresses/yua-mikami", base123, null)
            assertEquals("https://123av.example/yua.jpg", cleared.avatarUrl)
            assertFalse(cleared.hasCustomAvatar)
            assertTrue(crop2 in evicted)
            assertTrue(crop2 in deletedLocal)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun manualJapaneseName_savesToOverridesSyncsFollowedAndMappingsAndSurvivesTpdbClear() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val overrideDao = FakeOverrideDao()
            val followedDao = FakeFollowedDao()
            val mappingDao = FakeMappingDao()
            val registry = SiteRegistry(
                bundleProvider = {
                    SiteConfigBundle(
                        sites = listOf(
                            JsoupSiteConfig(id = DEFAULT_SITE_ID, baseUrl = "https://123av.example", localePath = "cn"),
                            JsoupSiteConfig(id = LTXJAV_SITE_ID, baseUrl = "https://ltxjav.example")
                        )
                    )
                }
            )
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = mappingDao,
                rateLimiter = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope)
            )
            val repo = ActressOverrideRepository(
                overrideDao = overrideDao,
                followedActressDao = followedDao,
                crossSiteActressResolver = resolver
            )

            followedDao.upsert(
                FollowedActressEntity(
                    path = "/cn/actresses/no-ja-girl",
                    name = "No Ja Girl",
                    avatarUrl = "https://123av.example/a.jpg",
                    meta = "",
                    followedAt = 1L,
                    primarySiteId = DEFAULT_SITE_ID,
                    japaneseName = ""
                )
            )
            val base = ActressProfile(
                name = "No Ja Girl",
                avatarUrl = "https://123av.example/a.jpg",
                japaneseName = "",
                siteId = DEFAULT_SITE_ID
            )
            val peer = CrossSiteActressMatch(
                siteId = LTXJAV_SITE_ID,
                path = "/idol/no-ja-girl",
                name = "No Ja Girl",
                japaneseName = ""
            )

            val saved = repo.saveManualJapaneseName(
                siteId = DEFAULT_SITE_ID,
                sitePath = "/cn/actresses/no-ja-girl",
                baseProfile = base,
                peerMatch = peer,
                japaneseName = "ﾉｰｼﾞｬ\u3000ｶﾞｰﾙ"
            )
            assertEquals("ノージャ\u3000ガール", saved.japaneseName)
            assertTrue(saved.hasCustomJapaneseName)
            assertFalse(saved.hasTpdbEnrichment)
            assertEquals("ノージャ\u3000ガール", followedDao.get("/cn/actresses/no-ja-girl")?.japaneseName)
            assertEquals("のーじゃがーる", mappingDao.findBySitePath("/cn/actresses/no-ja-girl")?.normalizedJapaneseName)

            val clearedTpdb = repo.clearTpdbEnrichment(DEFAULT_SITE_ID, "/cn/actresses/no-ja-girl", base, peer)
            assertEquals("ノージャ\u3000ガール", clearedTpdb.japaneseName)
            assertTrue(clearedTpdb.hasCustomJapaneseName)

            val clearedManual = repo.clearManualJapaneseName(DEFAULT_SITE_ID, "/cn/actresses/no-ja-girl", base, peer)
            assertEquals("", clearedManual.japaneseName)
            assertFalse(clearedManual.hasCustomJapaneseName)
            assertEquals("", followedDao.get("/cn/actresses/no-ja-girl")?.japaneseName)
            assertNull(overrideDao.findBySitePath("/cn/actresses/no-ja-girl"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun mergeOverridesForPaths_mergesAllRelatedRecordsAndPrefersPrimaryPaths() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val overrideDao = FakeOverrideDao()
            val followedDao = FakeFollowedDao()
            val mappingDao = FakeMappingDao()
            val registry = SiteRegistry(
                bundleProvider = {
                    SiteConfigBundle(
                        sites = listOf(
                            JsoupSiteConfig(id = DEFAULT_SITE_ID, baseUrl = "https://123av.example", localePath = "cn"),
                            JsoupSiteConfig(id = LTXJAV_SITE_ID, baseUrl = "https://ltxjav.example")
                        )
                    )
                }
            )
            val resolver = CrossSiteActressResolver(
                siteRegistry = registry,
                actressMappingDao = mappingDao,
                rateLimiter = CrossSiteRateLimiter(minIntervalMs = 0L, scope = scope)
            )
            val repo = ActressOverrideRepository(
                overrideDao = overrideDao,
                followedActressDao = followedDao,
                crossSiteActressResolver = resolver,
                ltxBaseUrlProvider = { "https://ltxjav.example" },
                clockMs = { 5000L }
            )
            overrideDao.upsert(
                ActressOverrideEntity(
                    overrideKey = "ja:x",
                    site123avPath = "/cn/actresses/a",
                    normalizedJapaneseName = "x",
                    customAvatarUrl = "https://custom.example/a.jpg",
                    updatedAt = 10L
                )
            )
            overrideDao.upsert(
                ActressOverrideEntity(
                    overrideKey = "ja:y",
                    siteLtxPath = "/idol/a",
                    normalizedJapaneseName = "x",
                    normalizedEnglishKey = "a",
                    tpdbName = "TPDB",
                    updatedAt = 20L
                )
            )
            overrideDao.upsert(
                ActressOverrideEntity(
                    overrideKey = "path:/idol/a2",
                    siteLtxPath = "/idol/a2",
                    tpdbPerformerId = "p1",
                    tpdbName = "TPDB",
                    updatedAt = 30L
                )
            )

            val merged = repo.mergeOverridesForPaths(
                paths123av = listOf("/cn/actresses/a?x=1"),
                pathsLtx = listOf("/idol/a", "/idol/a2/"),
                name = "A",
                japaneseName = "あ"
            )
            assertNotNull(merged)
            assertEquals(1, overrideDao.store.size)
            assertEquals("/cn/actresses/a", merged?.site123avPath)
            assertEquals("/idol/a", merged?.siteLtxPath)
            assertEquals("https://custom.example/a.jpg", merged?.customAvatarUrl)
            assertEquals("TPDB", merged?.tpdbName)
            assertEquals("p1", merged?.tpdbPerformerId)
            assertEquals(5000L, merged?.updatedAt)

            val again = repo.mergeOverridesForPaths(
                paths123av = listOf("/cn/actresses/a"),
                pathsLtx = listOf("/idol/a", "/idol/a2"),
                name = "A",
                japaneseName = "あ"
            )
            assertNotNull(again)
            assertEquals(1, overrideDao.store.size)
            assertEquals("/cn/actresses/a", again?.site123avPath)
            assertEquals("/idol/a", again?.siteLtxPath)
        } finally {
            scope.cancel()
        }
    }
}
