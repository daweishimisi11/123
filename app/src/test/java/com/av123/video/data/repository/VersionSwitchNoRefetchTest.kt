package com.av123.video.data.repository

import com.av123.video.data.crosssite.CrossSiteRateLimiter
import com.av123.video.data.crosssite.CrossSiteVersionResolver
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.repository.VersionDedupTestFixtures.FakeVideoSite
import com.av123.video.data.repository.VersionDedupTestFixtures.InMemoryPageCacheDao
import com.av123.video.data.repository.VersionDedupTestFixtures.AV_CONFIG
import com.av123.video.data.repository.VersionDedupTestFixtures.LTX_CONFIG
import com.av123.video.data.repository.VersionDedupTestFixtures.avDetail
import com.av123.video.data.repository.VersionDedupTestFixtures.avVideo
import com.av123.video.data.repository.VersionDedupTestFixtures.ltxVideo
import com.av123.video.data.repository.VersionDedupTestFixtures.registry
import com.av123.video.data.source.LTXJAV_SITE_ID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 07-version-dedup 端到端场景（纯 JVM，替代需真机的 VersionSwitchNoRefetchTest）：
 * LTX 页探测到 123 版本 → 进入 123 页 → 切换按钮直接可见且没有第二次对端探测。
 */
class VersionSwitchNoRefetchTest {

    @Test
    fun `switching to peer page reuses mapped versions without another network probe`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dao = InMemoryPageCacheDao()
            val store = PageCacheStore(dao)
            // 对端条目已存在（用户此前访问过 123 页），其 own alternateVersions 必须保留
            store.putDetail(
                videoId = "snos-461",
                video = avVideo(),
                related = emptyList(),
                siteId = DEFAULT_SITE_ID
            )

            var avNetworkCalls = 0
            var ltxNetworkCalls = 0
            val configuredRegistry = registry(
                FakeVideoSite(
                    config = AV_CONFIG,
                    detailHandler = {
                        avNetworkCalls += 1
                        avDetail()
                    }
                ),
                FakeVideoSite(
                    config = LTX_CONFIG,
                    detailHandler = {
                        ltxNetworkCalls += 1
                        avDetail()
                    }
                )
            )

            fun buildRepo(resolver: CrossSiteVersionResolver, limiter: CrossSiteRateLimiter) = DetailRepository(
                siteProvider = { configuredRegistry.siteFor(it) },
                pageCacheStore = store,
                errorReporter = ErrorReporter(),
                cachedVideoProvider = { _, _ -> null },
                versionResolver = resolver,
                siteRegistry = configuredRegistry,
                crossSiteRateLimiter = limiter
            )

            // ① LTX 详情页：探测 123 版本
            val firstLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val firstResolver = CrossSiteVersionResolver(configuredRegistry, firstLimiter)
            firstResolver.clearVersionProbeCacheForTest()
            val ltxRepo = buildRepo(firstResolver, firstLimiter)
            val ltxEnriched = ltxRepo.enrichCrossSite(ltxVideo())
            assertTrue(ltxEnriched.alternateVersions.any { it.siteId == DEFAULT_SITE_ID })
            assertEquals(1, avNetworkCalls)
            assertEquals(0, ltxNetworkCalls)

            // ② 进入 123 页：新 ViewModel / 新 resolver（TTL 缓存为空），仅靠双写条目复用映射
            val secondLimiter = CrossSiteRateLimiter(maxConcurrency = 2, minIntervalMs = 0L, scope = scope)
            val secondResolver = CrossSiteVersionResolver(configuredRegistry, secondLimiter)
            secondResolver.clearVersionProbeCacheForTest()
            val avRepo = buildRepo(secondResolver, secondLimiter)
            val detail = avRepo.getVideo("snos-461", DEFAULT_SITE_ID) as DetailResult.Success
            val networkBeforeSwitch = avNetworkCalls + ltxNetworkCalls
            assertTrue(
                "切换按钮数据应随缓存条目直达",
                detail.video.alternateVersions.any { it.siteId == LTXJAV_SITE_ID }
            )

            val avEnriched = avRepo.enrichCrossSite(detail.video)
            assertEquals("进入 123 页后不得再发起对端探测", networkBeforeSwitch, avNetworkCalls + ltxNetworkCalls)
            assertTrue(avEnriched.alternateVersions.any { it.siteId == LTXJAV_SITE_ID })
            assertTrue(avEnriched.alternateVersions.any { it.label == "123无码" })
            assertEquals(2, avEnriched.alternateVersions.size)
        } finally {
            scope.cancel()
        }
    }
}
