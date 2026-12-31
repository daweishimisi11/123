package com.av123.video.data.source

import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.playback.CoverCacheManager
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.data.repository.computePlaybackCacheExpiresAtMs
import com.av123.video.data.workspace.WorkspaceRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SiteCapabilitiesAndWorkspaceTest {

    @Test
    fun `defaultCluster helpers isolate guru and unknown sites from 123 and ltx`() {
        assertTrue(isDefaultClusterSite(DEFAULT_SITE_ID))
        assertTrue(isDefaultClusterSite(LTXJAV_SITE_ID))
        assertTrue(isDefaultClusterSite(""))
        assertTrue(isDefaultClusterSite(null))
        assertFalse(isDefaultClusterSite(GURU_SITE_ID))
        assertFalse(isDefaultClusterSite("future-site"))

        assertEquals(LTXJAV_SITE_ID, defaultClusterPeerSiteId(DEFAULT_SITE_ID))
        assertEquals(DEFAULT_SITE_ID, defaultClusterPeerSiteId(LTXJAV_SITE_ID))
        assertNull(defaultClusterPeerSiteId(GURU_SITE_ID))
        assertNull(defaultClusterPeerSiteId("future-site"))
    }

    @Test
    fun `SiteCapabilities defaults and quality mapping match Guru contract`() {
        val jav = SiteCapabilities.defaultFor(DEFAULT_SITE_ID)
        assertEquals(DEFAULT_WORKSPACE_ID, jav.workspaceId)
        assertEquals(StreamProtocol.HLS, jav.streamProtocol)
        assertEquals(3f / 2f, jav.coverAspectRatio, 0.0001f)
        assertTrue(jav.supportsCrossSite)
        assertTrue(jav.supportsOfflineDownload)
        assertEquals(TpdbProfile.JAV, jav.tpdbProfile)
        assertTrue(jav.cachePlaybackSource)
        assertTrue(jav.supportsMultilingualTitle)

        val guru = SiteCapabilities.defaultFor(GURU_SITE_ID)
        assertEquals(GURU_WORKSPACE_ID, guru.workspaceId)
        assertEquals(StreamProtocol.PROGRESSIVE_MP4, guru.streamProtocol)
        assertEquals(16f / 9f, guru.coverAspectRatio, 0.0001f)
        assertFalse(guru.supportsCrossSite)
        assertTrue(guru.supportsOfflineDownload)
        assertEquals(TpdbProfile.WESTERN, guru.tpdbProfile)
        assertEquals(25_000L, guru.validationTimeoutMs)
        assertTrue(guru.ephemeralQueryParams.contains("v-acctoken"))
        assertFalse(guru.cachePlaybackSource)
        assertFalse(guru.supportsMultilingualTitle)
        assertEquals("1080p", guru.mapDisplayQuality("2160p"))
        assertEquals("1080p", guru.mapDisplayQuality("2160P"))
        assertEquals("720p", guru.mapDisplayQuality("720p"))

        val unknown = SiteCapabilities.defaultFor("custom-unknown")
        assertFalse(unknown.supportsCrossSite)
        assertFalse(unknown.supportsOfflineDownload)
        assertFalse(unknown.cachePlaybackSource)
        assertFalse(unknown.supportsMultilingualTitle)
    }

    @Test
    fun `bundled site-config enables guru with required mediaHosts and validates`() {
        val file = File("src/main/assets/site-config.json")
        assertTrue("缺少内置站点配置: ${file.absolutePath}", file.isFile)
        val bundle = SiteConfigLoader.decodeBundle(file.readText())
        assertTrue(SiteConfigLoader.validateBundle(bundle).isEmpty())

        val registry = SiteRegistry(bundleProvider = { bundle })
        assertEquals(
            listOf(DEFAULT_SITE_ID, LTXJAV_SITE_ID, GURU_SITE_ID),
            registry.allConfigs().map { it.id }
        )
        assertTrue(registry.hasSite(GURU_SITE_ID))
        assertTrue(registry.hasConfiguredSite(GURU_SITE_ID))

        val guruConfig = registry.allConfiguredConfigs().firstOrNull { it.id == GURU_SITE_ID }
        assertNotNull(guruConfig)
        guruConfig!!
        assertTrue(guruConfig.enabled)
        assertTrue(guruConfig.mediaHosts.contains("img.guru.porn"))
        assertTrue(guruConfig.mediaHosts.contains("cast.guru.porn"))
        assertTrue(guruConfig.mediaHosts.contains("*.fpvcdn.com"))
        assertTrue(guruConfig.mediaHosts.contains("fpvcdn.com"))
        assertTrue(guruConfig.mediaHosts.contains("*.ahcdn.com"))
        assertEquals(StreamProtocol.PROGRESSIVE_MP4, registry.capabilitiesFor(GURU_SITE_ID).streamProtocol)
    }

    @Test
    fun `WorkspaceRegistry maps default and guru to isolated databases and avatar dirs`() {
        val registry = SiteRegistry(bundleProvider = { SiteConfigLoader.fallbackBundle })
        val workspaceRegistry = WorkspaceRegistry(registry)

        assertEquals(DEFAULT_WORKSPACE_ID, workspaceRegistry.workspaceIdForSite(DEFAULT_SITE_ID))
        assertEquals(DEFAULT_WORKSPACE_ID, workspaceRegistry.workspaceIdForSite(LTXJAV_SITE_ID))
        assertEquals(GURU_WORKSPACE_ID, workspaceRegistry.workspaceIdForSite(GURU_SITE_ID))

        val defaultSpec = workspaceRegistry.specForSite(DEFAULT_SITE_ID)
        val ltxSpec = workspaceRegistry.specForSite(LTXJAV_SITE_ID)
        val guruSpec = workspaceRegistry.specForSite(GURU_SITE_ID)

        assertEquals(defaultSpec, ltxSpec)
        assertEquals("videohub.db", defaultSpec.databaseName)
        assertEquals("avatars", defaultSpec.avatarDirName)
        assertTrue(defaultSpec.supportsCrossSite)
        assertEquals(TpdbProfile.JAV, defaultSpec.tpdbProfile)

        assertEquals("space_guru.db", guruSpec.databaseName)
        assertEquals("avatars/space_guru", guruSpec.avatarDirName)
        assertFalse(guruSpec.supportsCrossSite)
        assertEquals(TpdbProfile.WESTERN, guruSpec.tpdbProfile)

        assertEquals(16f / 9f, workspaceRegistry.coverAspectRatioForSite(GURU_SITE_ID), 0.0001f)
        assertEquals(3f / 2f, workspaceRegistry.coverAspectRatioForSite(DEFAULT_SITE_ID), 0.0001f)
        assertFalse(workspaceRegistry.isCrossSiteEnabled(GURU_SITE_ID))
        assertTrue(workspaceRegistry.isCrossSiteEnabled(DEFAULT_SITE_ID))
        assertTrue(workspaceRegistry.isCrossSiteEnabled(LTXJAV_SITE_ID))
    }

    @Test
    fun `guru never masquerades as 123av in cover tier, normalization, or playback cache`() {
        val guruVideo = Video(
            id = "sample-123",
            title = "Sample Video",
            category = "test",
            coverUrl = "https://img.guru.porn/thumb.jpg",
            siteId = GURU_SITE_ID,
            code = "sample-123"
        )
        assertEquals(1, CoverUrlPolicy.coverTier(guruVideo))
        assertFalse(CoverCacheManager.isStandard123Cover(guruVideo))
        assertEquals(16f / 9f, CoverUrlPolicy.aspectRatioForSite(GURU_SITE_ID), 0.0001f)
        assertEquals(3f / 2f, CoverUrlPolicy.aspectRatioForSite(DEFAULT_SITE_ID), 0.0001f)
        assertEquals("GURU", VideoCodeNormalizer.inferVersionLabel(GURU_SITE_ID, "sample-123-uncensored"))
        assertEquals(
            "SAMPLE-123",
            VideoCodeNormalizer.normalizeDisplayCode("sample-123", siteId = GURU_SITE_ID, videoId = "sample-123-uncensored")
        )
        val savedAt = 1_700_000_000_000L
        assertEquals(
            savedAt,
            computePlaybackCacheExpiresAtMs("https://cdn.fpvcdn.com/video.mp4?v-acctoken=abc", GURU_SITE_ID, savedAt)
        )
        assertEquals(1, com.av123.video.data.crosssite.estimateHttpRequestCount(GURU_SITE_ID, "/models/foo/", mainOnly = false))
    }

    @Test
    fun `SiteRegistry creates isolated GuruVideoDataSource instead of JsoupVideoDataSource`() {
        val registry = SiteRegistry(bundleProvider = { SiteConfigLoader.fallbackBundle })
        val site = registry.siteFor(GURU_SITE_ID)
        assertEquals(GURU_SITE_ID, site.siteId)
        assertTrue(site is GuruVideoDataSource)
    }

    @Test
    fun `SiteRegistry ephemeralQueryParamsFor resolves site params without leaking across sites`() {
        val registry = SiteRegistry(bundleProvider = { SiteConfigLoader.fallbackBundle })
        assertEquals(
            setOf("v-acctoken"),
            registry.ephemeralQueryParamsFor(GURU_SITE_ID, "https://cdn.example.com/v.mp4")
        )
        assertEquals(
            setOf("v-acctoken"),
            registry.ephemeralQueryParamsFor(null, "https://www.guru.porn/get_file/0/x.mp4/")
        )
        assertTrue(
            registry.ephemeralQueryParamsFor(DEFAULT_SITE_ID, "https://cdn.example.com/seg.ts").isEmpty()
        )
        assertTrue(
            registry.ephemeralQueryParamsFor(LTXJAV_SITE_ID, "https://media7.ltxjav.com/s/tok/seg.ts").isEmpty()
        )
    }
}
