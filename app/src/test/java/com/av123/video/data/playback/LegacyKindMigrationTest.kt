package com.av123.video.data.playback

import com.av123.video.data.model.Video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 历史索引惰性归类：旧 JSON（无 kind 字段）中 pinnedEpisodes 被离线池 100% 覆盖的
 * 条目归为 download，部分覆盖的保持 cache + pinned；迁移只跑一次。
 */
class LegacyKindMigrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `legacy json promotes fully covered pinned episodes only once`() {
        val indexFile = File(tempFolder.root, "legacy-index.json")
        val setup = MediaCacheIndexStore(indexFile)

        val fullKeys = listOf("v_full#0:/s0.ts", "v_full#0:/s1.ts")
        val partialKeys = listOf("v_partial#0:/s0.ts", "v_partial#0:/s1.ts")
        setup.saveManifest(meta("v_full", 0), manifest("v_full", 0, fullKeys), 1_000L)
        setup.saveManifest(meta("v_partial", 0), manifest("v_partial", 0, partialKeys), 1_100L)
        setup.saveOfflineVideo(video("v_full"), pinned = true, episodeIndex = 0, nowMs = 1_200L)
        setup.saveOfflineVideo(video("v_partial"), pinned = true, episodeIndex = 0, nowMs = 1_300L)
        setup.flushIfDirty()

        // encodeDefaults=false 使得默认 kind/migratedKindsV1 不落盘，正是旧版 JSON 的形态
        val raw = indexFile.readText()
        assertFalse(raw.contains("\"kind\""))
        assertFalse(raw.contains("migratedKindsV1"))

        val loaded = MediaCacheIndexStore(indexFile)
        loaded.migrateLegacyKinds(fullKeys.toSet())
        assertEquals(KIND_DOWNLOAD, loaded.kindOf("v_full"))
        assertEquals(KIND_CACHE, loaded.kindOf("v_partial"))
        // 归类不改动 pinned 语义
        assertEquals(true, loaded.isPinned("v_partial"))

        // 迁移标记已写回：第二次加载即使传入空离线池也不重复扫描/改动
        val reloaded = MediaCacheIndexStore(indexFile)
        reloaded.migrateLegacyKinds(emptySet())
        assertEquals(KIND_DOWNLOAD, reloaded.kindOf("v_full"))
        assertEquals(KIND_CACHE, reloaded.kindOf("v_partial"))
    }

    private fun meta(videoId: String, episodeIndex: Int) = MediaCacheVideoMeta(
        videoId = videoId,
        episodeIndex = episodeIndex,
        title = videoId
    )

    private fun video(videoId: String) = Video(
        id = videoId,
        title = videoId,
        category = "",
        code = ""
    )

    private fun manifest(videoId: String, episodeIndex: Int, segmentKeys: List<String>) =
        MediaManifestSnapshot(
            episodeIndex = episodeIndex,
            mediaPlaylistUri = "https://example.com/$videoId/$episodeIndex.m3u8",
            mediaPlaylistRaw = "#EXTM3U\n#EXTINF:5.0,\nseg.ts\n#EXT-X-ENDLIST",
            baseUri = "https://example.com/$videoId/",
            segmentKeys = segmentKeys,
            segmentDurationsMs = segmentKeys.map { 5_000L },
            totalDurationMs = segmentKeys.size * 5_000L
        )
}
