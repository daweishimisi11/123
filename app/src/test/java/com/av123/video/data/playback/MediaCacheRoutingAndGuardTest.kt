package com.av123.video.data.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MediaCacheRoutingAndGuardTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `resolveAutoOriginalsRemovalAction defers when playback is active`() {
        assertEquals(
            AutoOriginalsRemovalAction.SKIP_EMPTY,
            resolveAutoOriginalsRemovalAction(hasKeys = false, isPlaybackActive = false)
        )
        assertEquals(
            AutoOriginalsRemovalAction.SKIP_EMPTY,
            resolveAutoOriginalsRemovalAction(hasKeys = false, isPlaybackActive = true)
        )
        assertEquals(
            AutoOriginalsRemovalAction.DEFER_ACTIVE_PLAYBACK,
            resolveAutoOriginalsRemovalAction(hasKeys = true, isPlaybackActive = true)
        )
        assertEquals(
            AutoOriginalsRemovalAction.REMOVE_NOW,
            resolveAutoOriginalsRemovalAction(hasKeys = true, isPlaybackActive = false)
        )
    }

    @Test
    fun `isVideoPlaybackActive tracks per-video player counts accurately`() {
        val videoA = "guard-video-a"
        val videoB = "guard-video-b"
        assertFalse(MediaCache.isVideoPlaybackActive(videoA))
        assertFalse(MediaCache.isVideoPlaybackActive(videoB))

        MediaCache.onPlayerCreated(videoA)
        try {
            assertTrue(MediaCache.isVideoPlaybackActive(videoA))
            assertFalse(MediaCache.isVideoPlaybackActive(videoB))

            MediaCache.onPlayerCreated(videoA)
            MediaCache.onPlayerReleased(videoA)
            assertTrue(MediaCache.isVideoPlaybackActive(videoA))
        } finally {
            MediaCache.onPlayerReleased(videoA)
        }
        assertFalse(MediaCache.isVideoPlaybackActive(videoA))
    }

    @Test
    fun `resolveDynamicPlaybackRoute prioritizes offline cache over autoWrite`() {
        assertEquals(
            DynamicPlaybackRoute.OFFLINE_WRITE,
            resolveDynamicPlaybackRoute(routeToOfflineCache = true, canWriteAutoDiskCache = true)
        )
        assertEquals(
            DynamicPlaybackRoute.OFFLINE_WRITE,
            resolveDynamicPlaybackRoute(routeToOfflineCache = true, canWriteAutoDiskCache = false)
        )
        assertEquals(
            DynamicPlaybackRoute.AUTO_WRITE,
            resolveDynamicPlaybackRoute(routeToOfflineCache = false, canWriteAutoDiskCache = true)
        )
        assertEquals(
            DynamicPlaybackRoute.STAGING_OR_READ_ONLY,
            resolveDynamicPlaybackRoute(routeToOfflineCache = false, canWriteAutoDiskCache = false)
        )
    }

    @Test
    fun `active manual download generation tokens isolate concurrent replacement`() {
        val videoId = "route-video"
        assertFalse(MediaCache.isManualDownloadActive(videoId, 0))
        assertFalse(MediaCache.isManualDownloadActive(videoId, 1))

        MediaCache.markManualDownloadActive(videoId, 0, token = 10L)
        MediaCache.markManualDownloadActive(videoId, 0, token = 11L)
        assertTrue(MediaCache.isManualDownloadActive(videoId, 0))
        assertFalse(MediaCache.isManualDownloadActive(videoId, 1))

        // 旧任务晚到清理 token 10 不得影响 token 11
        MediaCache.clearManualDownloadActive(videoId, 0, token = 10L)
        assertTrue(MediaCache.isManualDownloadActive(videoId, 0))

        MediaCache.clearManualDownloadActive(videoId, 0, token = 11L)
        assertFalse(MediaCache.isManualDownloadActive(videoId, 0))
    }

    @Test
    fun `manifest auxiliaryKeys for initSeg and keyUri are tracked and reconciled without orphan deletion`() {
        val store = MediaCacheIndexStore(File(tempFolder.root, "aux-index.json"))
        val initKey = "v1#0:/init.mp4"
        val encKey = "v1#0:/enc.key"
        val segKey = "v1#0:/seg0.m4s"
        val m3u8Key = "https://cdn.example/v1/index.m3u8"
        val snapshot = MediaManifestSnapshot(
            episodeIndex = 0,
            mediaPlaylistUri = m3u8Key,
            mediaPlaylistRaw = "#EXTM3U",
            baseUri = "https://cdn.example/v1/",
            segmentKeys = listOf(segKey),
            segmentDurationsMs = listOf(5_000L),
            totalDurationMs = 5_000L,
            auxiliaryKeys = listOf(initKey, encKey)
        )
        store.saveManifest(MediaCacheVideoMeta(videoId = "v1", episodeIndex = 0, title = "Aux Test"), snapshot)

        // 即使 keyToVideo 尚未映射且使用无 scope 辅助 key，reconcileOrphanKeys 也能通过 auxiliaryKeys 认领归属
        val unscopedInit = "https://cdn.example/v1/init.mp4"
        val unscopedEnc = "https://cdn.example/v1/enc.key"
        val store2 = MediaCacheIndexStore(File(tempFolder.root, "aux-unscoped.json"))
        store2.saveManifest(
            MediaCacheVideoMeta(videoId = "v2", episodeIndex = 1, title = "Unscoped Aux"),
            MediaManifestSnapshot(
                episodeIndex = 1,
                mediaPlaylistUri = "https://cdn.example/v2/index.m3u8",
                mediaPlaylistRaw = "#EXTM3U",
                baseUri = "https://cdn.example/v2/",
                segmentKeys = listOf("https://cdn.example/v2/seg0.ts"),
                segmentDurationsMs = listOf(5_000L),
                totalDurationMs = 5_000L,
                auxiliaryKeys = listOf(unscopedInit, unscopedEnc)
            )
        )
        store2.removeKeyMappings(listOf(unscopedInit, unscopedEnc))

        val reconciled = store2.reconcileOrphanKeys(
            autoKeys = setOf(unscopedInit, unscopedEnc),
            offlineKeys = emptySet()
        )
        assertTrue(unscopedInit in reconciled.adoptedKeys)
        assertTrue(unscopedEnc in reconciled.adoptedKeys)
        assertTrue(reconciled.orphanKeys.isEmpty())
        assertEquals(
            setOf(unscopedInit, unscopedEnc),
            store2.keysForEpisode("v2", 1, setOf(unscopedInit, unscopedEnc)).toSet()
        )
        assertEquals(
            setOf(initKey, encKey, segKey),
            store.keysForEpisode("v1", 0, setOf(initKey, encKey, segKey)).toSet()
        )
    }
}
