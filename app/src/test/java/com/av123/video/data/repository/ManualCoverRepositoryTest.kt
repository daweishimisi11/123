package com.av123.video.data.repository

import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.crosssite.HornyjavCoverFetcher
import com.av123.video.data.db.CoverMappingDao
import com.av123.video.data.db.CoverMappingEntity
import com.av123.video.data.db.ManualCoverDao
import com.av123.video.data.db.ManualCoverEntity
import com.av123.video.data.db.PageCacheDao
import com.av123.video.data.db.PageCacheEntity
import com.av123.video.data.db.PageCacheStatRow
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteConfigBundle
import com.av123.video.data.source.SiteRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualCoverRepositoryTest {

    private class FakeManualCoverDao : ManualCoverDao {
        val store = linkedMapOf<String, ManualCoverEntity>()
        override suspend fun get(normalizedCode: String): ManualCoverEntity? = store[normalizedCode]
        override suspend fun getBatch(codes: List<String>): List<ManualCoverEntity> =
            codes.mapNotNull { store[it] }
        override suspend fun upsert(entity: ManualCoverEntity) {
            store[entity.normalizedCode] = entity
        }
        override suspend fun delete(normalizedCode: String) {
            store.remove(normalizedCode)
        }
        override suspend fun clear() {
            store.clear()
        }
    }

    private class FakeCoverMappingDao : CoverMappingDao {
        val store = linkedMapOf<String, CoverMappingEntity>()
        val deletedCodes = mutableListOf<String>()
        override suspend fun get(normalizedCode: String): CoverMappingEntity? = store[normalizedCode]
        override suspend fun getBatch(codes: List<String>): List<CoverMappingEntity> =
            codes.mapNotNull { store[it] }
        override suspend fun upsert(entity: CoverMappingEntity) {
            store[entity.normalizedCode] = entity
        }
        override suspend fun delete(normalizedCode: String) {
            deletedCodes += normalizedCode
            store.remove(normalizedCode)
        }
        override suspend fun deleteExpired(nowMs: Long) {
            store.entries.removeIf { it.value.expiresAt in 1 until nowMs }
        }
        override suspend fun clear() {
            store.clear()
        }
    }

    private class FakePageCacheDao : PageCacheDao {
        val entries = linkedMapOf<String, PageCacheEntity>()
        override suspend fun getAll(): List<PageCacheEntity> = entries.values.toList()
        override suspend fun getAllForHydration(): List<PageCacheEntity> = entries.values.toList()
        override suspend fun detailKeysBeyond(keep: Int): List<String> = emptyList()
        override suspend fun allKeysBeyond(keep: Int): List<String> = emptyList()
        override suspend fun deleteByKeysChunk(cacheKeys: List<String>) {
            cacheKeys.forEach(entries::remove)
        }
        override suspend fun totalBytes(): Long = entries.values.sumOf { it.payloadJson.length.toLong() }
        override suspend fun stats(): List<PageCacheStatRow> =
            entries.values.map { PageCacheStatRow(it.cacheKey, it.payloadJson.length.toLong()) }
        override suspend fun get(cacheKey: String): PageCacheEntity? = entries[cacheKey]
        override suspend fun upsert(entity: PageCacheEntity) {
            entries[entity.cacheKey] = entity
        }
        override suspend fun delete(cacheKey: String) {
            entries.remove(cacheKey)
        }
        override suspend fun clear() = entries.clear()
    }

    private fun fetcher(validUrls: Set<String>): HornyjavCoverFetcher {
        val validBytes = "VALID-IMAGE".toByteArray()
        return HornyjavCoverFetcher(
            fetchBytes = { url -> if (url in validUrls) validBytes else null },
            decodeBounds = { bytes -> if (bytes.contentEquals(validBytes)) 800 to 538 else null }
        )
    }

    private fun testResolver(
        coverDao: CoverMappingDao,
        manualDao: ManualCoverDao
    ): CrossSiteCoverResolver {
        val bundle = SiteConfigBundle(
            schemaVersion = 2,
            version = 1,
            sites = listOf(
                JsoupSiteConfig(
                    id = DEFAULT_SITE_ID,
                    displayName = "123av",
                    baseUrl = "https://123av.example",
                    localePath = "cn",
                    videoPathSegment = "v",
                    parserKind = "123av"
                )
            )
        )
        return CrossSiteCoverResolver(
            siteRegistry = SiteRegistry(bundleProvider = { bundle }),
            coverMappingDao = coverDao,
            manualCoverDao = manualDao
        )
    }

    private fun ltxVideo(
        coverUrl: String = "https://icdn.123av.me/img2/s800/16/sdab-047/cover.jpg",
        fallbackCoverUrl: String = "https://ltx.example/sdab-047.webp"
    ) = Video(
        id = "sdab-047",
        title = "SDAB-047",
        category = "",
        code = "SDAB-047",
        coverUrl = coverUrl,
        fallbackCoverUrl = fallbackCoverUrl,
        siteId = LTXJAV_SITE_ID
    )

    @Test
    fun `replaceCover writes hornyjav record deletes mapping and bumps revision`() = runBlocking {
        val manualDao = FakeManualCoverDao()
        val coverDao = FakeCoverMappingDao()
        coverDao.store["SDAB-047"] = CoverMappingEntity(
            normalizedCode = "SDAB-047",
            canonicalSlug = "sdab-047",
            coverUrl123av = "https://icdn.123av.me/img2/s800/16/sdab-047/cover.jpg",
            isNegativeHit = false,
            expiresAt = 9999999999,
            updatedAt = 1
        )
        val resolver = testResolver(coverDao, manualDao)
        val beforeRevision = resolver.mappingRevision.value
        val repo = ManualCoverRepository(
            manualCoverDao = manualDao,
            coverMappingDao = coverDao,
            hornyjavCoverFetcher = fetcher(
                setOf("https://image.hornyjav.com/image/sdab-047-rm.jpg")
            ),
            coverResolver = resolver,
            clockMs = { 1234L }
        )

        val result = repo.replaceCover(ltxVideo())

        assertTrue(result is ManualCoverResult.Replaced)
        result as ManualCoverResult.Replaced
        assertEquals("https://image.hornyjav.com/image/sdab-047-rm.jpg", result.coverUrl)
        assertEquals("hornyjav", result.source)
        assertEquals("https://ltx.example/sdab-047.webp", result.fallbackUrl)
        val saved = manualDao.store["SDAB-047"]
        assertEquals("hornyjav", saved?.source)
        assertEquals(1234L, saved?.updatedAt)
        assertNull(coverDao.store["SDAB-047"])
        assertTrue("SDAB-047" in coverDao.deletedCodes)
        assertEquals(beforeRevision + 1L, resolver.mappingRevision.value)
    }

    @Test
    fun `replaceCover falls back to base candidate when -rm missing`() = runBlocking {
        val manualDao = FakeManualCoverDao()
        val coverDao = FakeCoverMappingDao()
        val repo = ManualCoverRepository(
            manualCoverDao = manualDao,
            coverMappingDao = coverDao,
            hornyjavCoverFetcher = fetcher(
                setOf("https://image.hornyjav.com/image/snos-520.jpg")
            )
        )
        val video = Video(
            id = "snos-520",
            title = "SNOS-520",
            category = "",
            code = "SNOS-520",
            coverUrl = "https://icdn.123av.me/img2/s800/16/snos-520/cover.jpg",
            siteId = DEFAULT_SITE_ID
        )

        val result = repo.replaceCover(video)

        assertTrue(result is ManualCoverResult.Replaced)
        result as ManualCoverResult.Replaced
        assertEquals("https://image.hornyjav.com/image/snos-520.jpg", result.coverUrl)
        assertEquals("https://image.hornyjav.com/image/snos-520.jpg", manualDao.store["SNOS-520"]?.coverUrl)
    }

    @Test
    fun `replaceCover pins ltx original cover when external fetch fails`() = runBlocking {
        val manualDao = FakeManualCoverDao()
        val coverDao = FakeCoverMappingDao()
        val resolver = testResolver(coverDao, manualDao)
        val beforeRevision = resolver.mappingRevision.value
        val repo = ManualCoverRepository(
            manualCoverDao = manualDao,
            coverMappingDao = coverDao,
            hornyjavCoverFetcher = fetcher(emptySet()),
            coverResolver = resolver,
            clockMs = { 2000L }
        )

        val result = repo.replaceCover(ltxVideo())

        assertEquals(ManualCoverResult.FallbackLtx("https://ltx.example/sdab-047.webp"), result)
        val saved = manualDao.store["SDAB-047"]
        assertEquals("ltx_fallback", saved?.source)
        assertEquals("https://ltx.example/sdab-047.webp", saved?.coverUrl)
        assertEquals(beforeRevision + 1L, resolver.mappingRevision.value)
    }

    @Test
    fun `replaceCover fails and keeps db unchanged for 123 placeholder without ltx fallback`() = runBlocking {
        val manualDao = FakeManualCoverDao()
        val coverDao = FakeCoverMappingDao()
        val repo = ManualCoverRepository(
            manualCoverDao = manualDao,
            coverMappingDao = coverDao,
            hornyjavCoverFetcher = fetcher(emptySet())
        )
        val video = Video(
            id = "sdab-047",
            title = "SDAB-047",
            category = "",
            code = "SDAB-047",
            coverUrl = "https://icdn.123av.me/img2/s800/16/sdab-047/cover.jpg",
            siteId = DEFAULT_SITE_ID
        )

        val result = repo.replaceCover(video)

        assertEquals(ManualCoverResult.Failed, result)
        assertTrue(manualDao.store.isEmpty())
        assertTrue(coverDao.deletedCodes.isEmpty())
    }

    @Test
    fun `replaceCover does not treat resizable 123 cover as ltx original fallback`() = runBlocking {
        val manualDao = FakeManualCoverDao()
        val coverDao = FakeCoverMappingDao()
        val repo = ManualCoverRepository(
            manualCoverDao = manualDao,
            coverMappingDao = coverDao,
            hornyjavCoverFetcher = fetcher(emptySet())
        )
        // LTX 视频当前主封面是 123 可缩放地址且无 fallback：不能把 123 占位当作 LTX 原封面固定
        val result = repo.replaceCover(ltxVideo(fallbackCoverUrl = ""))

        assertEquals(ManualCoverResult.Failed, result)
        assertTrue(manualDao.store.isEmpty())
    }

    @Test
    fun `restoreDefault deletes manual and mapping rows invalidates detail cache and bumps revision`() = runBlocking {
        val manualDao = FakeManualCoverDao()
        manualDao.store["SDAB-047"] = ManualCoverEntity(
            normalizedCode = "SDAB-047",
            coverUrl = "https://image.hornyjav.com/image/sdab-047-rm.jpg",
            source = "hornyjav",
            updatedAt = 10L
        )
        val coverDao = FakeCoverMappingDao()
        coverDao.store["SDAB-047"] = CoverMappingEntity(
            normalizedCode = "SDAB-047",
            canonicalSlug = "sdab-047",
            coverUrl123av = "https://icdn.123av.me/img2/s800/16/sdab-047/cover.jpg",
            isNegativeHit = false,
            expiresAt = 9999999999,
            updatedAt = 1
        )
        val pageCacheDao = FakePageCacheDao()
        val pageCacheStore = PageCacheStore(pageCacheDao)
        val video = ltxVideo()
        pageCacheStore.putDetail(video.id, video, emptyList(), video.siteId)
        assertTrue(pageCacheDao.entries.isNotEmpty())
        val resolver = testResolver(coverDao, manualDao)
        val beforeRevision = resolver.mappingRevision.value
        val repo = ManualCoverRepository(
            manualCoverDao = manualDao,
            coverMappingDao = coverDao,
            hornyjavCoverFetcher = fetcher(emptySet()),
            coverResolver = resolver,
            pageCacheStore = pageCacheStore
        )

        val removed = repo.restoreDefault(video)

        assertTrue(removed)
        assertFalse("SDAB-047" in manualDao.store)
        assertFalse("SDAB-047" in coverDao.store)
        assertTrue("SDAB-047" in coverDao.deletedCodes)
        assertTrue("详情缓存应被失效", pageCacheDao.entries.isEmpty())
        assertEquals(beforeRevision + 1L, resolver.mappingRevision.value)
    }
}
