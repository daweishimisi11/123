package com.av123.video.data.repository

import com.av123.video.data.crosssite.CrossSiteRateLimiter
import com.av123.video.data.crosssite.CrossSiteVersionResolver
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.repository.VersionDedupTestFixtures.InMemoryPageCacheDao
import com.av123.video.data.repository.VersionDedupTestFixtures.avDetail
import com.av123.video.data.repository.VersionDedupTestFixtures.avVideo
import com.av123.video.data.repository.VersionDedupTestFixtures.ltxVideo
import com.av123.video.data.repository.VersionDedupTestFixtures.ownUncensoredLink
import com.av123.video.data.repository.VersionDedupTestFixtures.registry
import com.av123.video.data.source.LTXJAV_SITE_ID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 07-version-dedup：对端缓存条目只追加、不覆盖、不凭空创建 */
class DetailRepositoryPeerWriteBackTest {

    @Test
    fun `existing peer entry gains current site version while keeping its own links`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = InMemoryPageCacheDao()
            val store = PageCacheStore(dao)
            store.putDetail(
                videoId = "snos-461",
                video = avVideo(),
                related = emptyList(),
                siteId = DEFAULT_SITE_ID
            )
            val configuredRegistry = registry(
                VersionDedupTestFixtures.FakeVideoSite(
                    config = VersionDedupTestFixtures.AV_CONFIG,
                    detailHandler = { avDetail() }
                ),
                VersionDedupTestFixtures.FakeVideoSite(VersionDedupTestFixtures.LTX_CONFIG)
            )
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val resolver = CrossSiteVersionResolver(configuredRegistry, limiter)
            resolver.clearVersionProbeCacheForTest()
            val repo = DetailRepository(
                siteProvider = { configuredRegistry.siteFor(it) },
                pageCacheStore = store,
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                versionResolver = resolver,
                siteRegistry = configuredRegistry,
                crossSiteRateLimiter = limiter
            )

            val enriched = repo.enrichCrossSite(ltxVideo())
            assertTrue(enriched.alternateVersions.any { it.siteId == DEFAULT_SITE_ID })

            val peerLinks = store.getDetail("snos-461", DEFAULT_SITE_ID)?.first?.video?.alternateVersions.orEmpty()
            assertEquals(2, peerLinks.size)
            // 对端自身解析出的条目保持原位且内容不变
            assertEquals(ownUncensoredLink, peerLinks.first())
            assertTrue(peerLinks.any { it.siteId == LTXJAV_SITE_ID && it.videoId == "snos-461" })
            assertEquals(2, peerLinks.distinctBy { "${it.siteId}|${it.videoId}" }.size)

            // 再次增强不得重复追加
            repo.enrichCrossSite(ltxVideo())
            assertEquals(
                peerLinks,
                store.getDetail("snos-461", DEFAULT_SITE_ID)?.first?.video?.alternateVersions.orEmpty()
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `missing peer entry is never fabricated by write back`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = InMemoryPageCacheDao()
            val store = PageCacheStore(dao)
            val configuredRegistry = registry(
                VersionDedupTestFixtures.FakeVideoSite(
                    config = VersionDedupTestFixtures.AV_CONFIG,
                    detailHandler = { avDetail() }
                ),
                VersionDedupTestFixtures.FakeVideoSite(VersionDedupTestFixtures.LTX_CONFIG)
            )
            val limiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val resolver = CrossSiteVersionResolver(configuredRegistry, limiter)
            resolver.clearVersionProbeCacheForTest()
            val repo = DetailRepository(
                siteProvider = { configuredRegistry.siteFor(it) },
                pageCacheStore = store,
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                versionResolver = resolver,
                siteRegistry = configuredRegistry,
                crossSiteRateLimiter = limiter
            )

            repo.enrichCrossSite(ltxVideo())

            assertNull(store.getDetail("snos-461", DEFAULT_SITE_ID))
            assertEquals(2, store.getDetail("snos-461", LTXJAV_SITE_ID)?.first?.video?.alternateVersions?.size)
        } finally {
            scope.cancel()
        }
    }
}
