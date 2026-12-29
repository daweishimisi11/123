package com.av123.video.data.playback

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

@UnstableApi
class Mp4RangeCacheTest {

    @get:Rule
    val tempDir = TemporaryFolder()

    @Test
    fun subtractByteIntervals_handlesDisjointPartialFullAndMultipleGaps() {
        val candidate = ByteInterval(100, 200)
        // 无重叠
        assertEquals(
            listOf(ByteInterval(100, 200)),
            subtractByteIntervals(candidate, listOf(ByteInterval(0, 100), ByteInterval(200, 300)))
        )
        // 完全覆盖
        assertEquals(
            emptyList<ByteInterval>(),
            subtractByteIntervals(candidate, listOf(ByteInterval(90, 210)))
        )
        // 左右与中间同时挖洞
        assertEquals(
            listOf(ByteInterval(100, 110), ByteInterval(130, 150), ByteInterval(180, 200)),
            subtractByteIntervals(
                candidate,
                listOf(ByteInterval(150, 180), ByteInterval(110, 130))
            )
        )
        // 边界相接与部分重叠
        assertEquals(
            listOf(ByteInterval(120, 175)),
            subtractByteIntervals(
                candidate,
                listOf(ByteInterval(80, 120), ByteInterval(175, 250))
            )
        )
    }

    @Test
    fun coveringAndNextSpanLookup_respectsHalfOpenBounds() {
        val spans = listOf(
            Mp4RangeSpan(start = 0, end = 100, fileName = "0-100.blk", lastTouchMs = 1L),
            Mp4RangeSpan(start = 200, end = 350, fileName = "200-350.blk", lastTouchMs = 2L)
        )
        assertEquals("0-100.blk", findCoveringSpan(spans, 0)?.fileName)
        assertEquals("0-100.blk", findCoveringSpan(spans, 99)?.fileName)
        assertNull(findCoveringSpan(spans, 100))
        assertNull(findCoveringSpan(spans, 199))
        assertEquals("200-350.blk", findCoveringSpan(spans, 200)?.fileName)
        assertNull(findCoveringSpan(spans, 350))

        assertEquals(200L, findNextSpanStartAfter(spans, 100))
        assertEquals(200L, findNextSpanStartAfter(spans, 150))
        assertNull(findNextSpanStartAfter(spans, 200))
        assertNull(findNextSpanStartAfter(spans, 400))
    }

    @Test
    fun selectMp4RangeSpansToEvict_prefersNonProtectedOldestThenFallsBackToProtected() {
        val entries = listOf(
            Mp4RangeCacheEntry(
                cacheKey = "a",
                entryId = "ea",
                spans = listOf(
                    Mp4RangeSpan(0, 60, "0-60.blk", lastTouchMs = 10L),
                    Mp4RangeSpan(60, 120, "60-120.blk", lastTouchMs = 30L)
                )
            ),
            Mp4RangeCacheEntry(
                cacheKey = "b",
                entryId = "eb",
                spans = listOf(
                    Mp4RangeSpan(0, 80, "0-80.blk", lastTouchMs = 5L),
                    Mp4RangeSpan(80, 140, "80-140.blk", lastTouchMs = 20L)
                )
            )
        )
        // 总大小 260，上限 180，保护 ea -> 优先删 eb 的 0-80 (5L)
        val evicted1 = selectMp4RangeSpansToEvict(entries, maxBytes = 180L, protectedEntryId = "ea")
        assertEquals(listOf("eb" to "0-80.blk"), evicted1.map { it.first to it.second.fileName })

        // 上限 100，保护 ea -> 先删光 eb (140)，还剩 120 > 100，再删 ea 最旧块 0-60 (10L)
        val evicted2 = selectMp4RangeSpansToEvict(entries, maxBytes = 100L, protectedEntryId = "ea")
        assertEquals(
            listOf("eb" to "0-80.blk", "eb" to "80-140.blk", "ea" to "0-60.blk"),
            evicted2.map { it.first to it.second.fileName }
        )
    }

    @Test
    fun store_startupReconcile_dropsCorruptMissingAndOrphans() {
        val dir = tempDir.newFolder("reconcile")
        val entryDir = File(dir, "e1").apply { mkdirs() }
        val goodFile = File(entryDir, "0-10.blk").apply { writeBytes(ByteArray(10)) }
        File(entryDir, "10-20.blk").writeBytes(ByteArray(4)) // 长度不匹配
        File(entryDir, "orphan.blk").writeBytes(ByteArray(8))
        File(entryDir, "10-20.blk.tmp").writeBytes(ByteArray(5))
        val orphanDir = File(dir, "orphan-dir").apply { mkdirs() }
        File(orphanDir, "0-5.blk").writeBytes(ByteArray(5))

        val indexJson = """
            {"schemaVersion":1,"entries":[
              {"cacheKey":"k1","entryId":"e1","videoId":"guru:v1","spans":[
                {"start":0,"end":10,"fileName":"0-10.blk","lastTouchMs":1},
                {"start":10,"end":20,"fileName":"10-20.blk","lastTouchMs":2},
                {"start":20,"end":30,"fileName":"20-30.blk","lastTouchMs":3},
                {"start":5,"end":10,"fileName":"0-10.blk","lastTouchMs":4}
              ]},
              {"cacheKey":"k2","entryId":"e2","videoId":"guru:v2","spans":[
                {"start":0,"end":10,"fileName":"0-10.blk","lastTouchMs":1}
              ]}
            ]}
        """.trimIndent()
        File(dir, MP4_RANGE_CACHE_INDEX_FILE_NAME).writeText(indexJson)

        val store = Mp4RangeCacheStore(dir)
        assertEquals(1, store.listEntries().size)
        assertEquals(10L, store.totalBytes())
        assertTrue(goodFile.exists())
        assertFalse(File(entryDir, "orphan.blk").exists())
        assertFalse(File(entryDir, "10-20.blk.tmp").exists())
        assertFalse(orphanDir.exists())
    }

    @Test
    fun store_commitOverlapLruEvictionAndRemove() {
        var now = 1_000L
        val dir = tempDir.newFolder("lru")
        val store = Mp4RangeCacheStore(
            baseDir = dir,
            initialMaxBytes = 100L * 1024L * 1024L,
            clock = { now }
        )
        val metaA = Mp4RangeEntryMeta(cacheKey = "guru:a#0:/get_file/a.mp4/", videoId = "guru:a", siteId = "guru")
        val metaB = Mp4RangeEntryMeta(cacheKey = "guru:b#0:/get_file/b.mp4/", videoId = "guru:b", siteId = "guru")

        val data100 = ByteArray(100) { it.toByte() }
        store.commitChunk(metaA, start = 0L, data = data100, length = 100, totalLength = 500L)
        // 重叠写入 [50, 150) 应仅落盘 [100, 150)
        val addedOverlap = store.commitChunk(metaA, start = 50L, data = data100, length = 100, totalLength = 500L)
        assertEquals(listOf(ByteInterval(100L, 150L)), addedOverlap.map { it.toInterval() })
        assertEquals(150L, store.totalBytes())

        now = 2_000L
        store.commitChunk(metaB, start = 0L, data = ByteArray(80), length = 80, totalLength = 200L)
        assertEquals(230L, store.totalBytes())

        // 访问 metaA 第一块，使其最新于 metaB
        now = 3_000L
        store.touchSpan(metaA.cacheKey, "0-100.blk")
        store.flushPendingTouches()

        val evictedSpans = selectMp4RangeSpansToEvict(store.listEntries(), maxBytes = 120L)
        // 应先淘汰最旧的 metaA 第二块 (100-150, t=1000)，再淘汰 metaB (0-80, t=2000)，保留刚访问的 metaA 第一块 (t=3000)
        assertEquals(
            listOf(
                hashMp4RangeEntryId(metaA.cacheKey) to "100-150.blk",
                hashMp4RangeEntryId(metaB.cacheKey) to "0-80.blk"
            ),
            evictedSpans.map { it.first to it.second.fileName }
        )

        assertEquals(150L, store.removeVideo("guru:a"))
        assertEquals(80L, store.totalBytes())
        assertEquals(80L, store.clearAll())
        assertEquals(0L, store.totalBytes())
    }

    @Test
    fun cacheKeyFor_stripsSiteEphemeralQueryParams() {
        val prev = Mp4RangeCache.siteEphemeralParamsRouter
        try {
            Mp4RangeCache.siteEphemeralParamsRouter = { siteId, _ ->
                if (siteId == "guru") setOf("v-acctoken") else emptySet()
            }
            val meta = MediaCacheVideoMeta(videoId = "guru:sample-1", episodeIndex = 1, title = "sample")
            val key1 = Mp4RangeCache.cacheKeyFor(
                "https://www.guru.porn/get_file/0/abc.mp4/?v-acctoken=aaa&q=720p",
                meta
            )
            val key2 = Mp4RangeCache.cacheKeyFor(
                "https://www.guru.porn/get_file/0/abc.mp4/?V-AccToken=bbb&q=720p",
                meta
            )
            assertEquals(key1, key2)
            assertEquals("guru:sample-1#1:/get_file/0/abc.mp4/?q=720p", key1)
        } finally {
            Mp4RangeCache.siteEphemeralParamsRouter = prev
        }
    }

    @Test
    fun dataSource_streamsUnboundedRangeHitsCacheAndBoundsGapRequests() {
        val dir = tempDir.newFolder("ds-hit")
        val store = Mp4RangeCacheStore(dir)
        val fullPayload = ByteArray(256 * 1024) { idx -> ((idx * 31) and 0xFF).toByte() }
        val upstreamCalls = ArrayList<Pair<Long, Long>>()
        val meta = Mp4RangeEntryMeta(
            cacheKey = "guru:vid#0:/get_file/0/vid.mp4/",
            videoId = "guru:vid",
            siteId = "guru"
        )
        val fakeUpstream = FakeByteRangeDataSource(
            payload = fullPayload,
            onOpen = { pos, len -> upstreamCalls += pos to len }
        )

        // 1. 首次无上限 Range: bytes=0-（C.LENGTH_UNSET），分块流式写入磁盘
        val ds1 = Mp4RangeStreamSession(
            store = store,
            upstream = fakeUpstream,
            metaProvider = { meta },
            canWriteDisk = { true },
            blockBytes = 64 * 1024,
            minFlushBytes = 32 * 1024
        )
        val read1 = readAll(ds1, "https://www.guru.porn/get_file/0/vid.mp4/", 0L, C.LENGTH_UNSET.toLong())
        assertArrayEquals(fullPayload, read1)
        assertEquals(listOf(0L to C.LENGTH_UNSET.toLong()), upstreamCalls)
        assertEquals(fullPayload.size.toLong(), store.totalBytes())

        // 2. 二次全量读取与中间 Seek 均零网络流量命中
        upstreamCalls.clear()
        val ds2 = Mp4RangeStreamSession(
            store = store,
            upstream = fakeUpstream,
            metaProvider = { meta },
            canWriteDisk = { true },
            blockBytes = 64 * 1024
        )
        val seekRead = readAll(ds2, "https://www.guru.porn/get_file/0/vid.mp4/", 100_000L, 50_000L)
        assertArrayEquals(fullPayload.copyOfRange(100_000, 150_000), seekRead)
        assertTrue("Seek hit must not touch upstream", upstreamCalls.isEmpty())

        // 3. 构造中间空洞：仅保留 [0, 64KB) 和 [128KB, 256KB)，验证上游 Range 被精确裁剪为 [64KB, 128KB)
        store.clearAll()
        store.commitChunk(meta, 0L, fullPayload.copyOfRange(0, 64 * 1024), 64 * 1024, fullPayload.size.toLong())
        store.commitChunk(
            meta,
            128 * 1024L,
            fullPayload.copyOfRange(128 * 1024, fullPayload.size),
            128 * 1024,
            fullPayload.size.toLong()
        )
        upstreamCalls.clear()
        val ds3 = Mp4RangeStreamSession(
            store = store,
            upstream = fakeUpstream,
            metaProvider = { meta },
            canWriteDisk = { true },
            blockBytes = 64 * 1024
        )
        val stitched = readAll(ds3, "https://www.guru.porn/get_file/0/vid.mp4/", 0L, C.LENGTH_UNSET.toLong())
        assertArrayEquals(fullPayload, stitched)
        assertEquals(listOf(64L * 1024L to 64L * 1024L), upstreamCalls)
    }

    @Test
    fun dataSource_respectsWriteGateAndMemoryOnlyModeWhileReadingExistingCache() {
        val dir = tempDir.newFolder("ds-gate")
        val store = Mp4RangeCacheStore(dir)
        val payload = ByteArray(100 * 1024) { (it % 127).toByte() }
        val meta = Mp4RangeEntryMeta(cacheKey = "guru:gate#0:/a.mp4/", videoId = "guru:gate", siteId = "guru")
        var preUnlockCalls = 0

        val dsLocked = Mp4RangeStreamSession(
            store = store,
            upstream = FakeByteRangeDataSource(payload),
            metaProvider = { meta },
            canWriteDisk = { false },
            onPreUnlockChunk = { _, _, _, _, _ -> preUnlockCalls++ },
            isMemoryOnlyMode = { false },
            blockBytes = 64 * 1024,
            minFlushBytes = 32 * 1024
        )
        assertArrayEquals(payload, readAll(dsLocked, "https://www.guru.porn/a.mp4/", 0L, C.LENGTH_UNSET.toLong()))
        assertEquals(0L, store.totalBytes())
        assertTrue(preUnlockCalls > 0)

        // 仅内存模式：既不写盘也不触发 pre-unlock 暂存
        preUnlockCalls = 0
        val dsMemOnly = Mp4RangeStreamSession(
            store = store,
            upstream = FakeByteRangeDataSource(payload),
            metaProvider = { meta },
            canWriteDisk = { false },
            onPreUnlockChunk = { _, _, _, _, _ -> preUnlockCalls++ },
            isMemoryOnlyMode = { true },
            blockBytes = 64 * 1024,
            minFlushBytes = 32 * 1024
        )
        assertArrayEquals(payload, readAll(dsMemOnly, "https://www.guru.porn/a.mp4/", 0L, C.LENGTH_UNSET.toLong()))
        assertEquals(0L, store.totalBytes())
        assertEquals(0, preUnlockCalls)

        // 已有磁盘缓存即使在仅内存模式下仍保持只读命中
        store.commitChunk(meta, 0L, payload, payload.size, payload.size.toLong())
        var upstreamOpened = false
        val dsReadOnlyHit = Mp4RangeStreamSession(
            store = store,
            upstream = FakeByteRangeDataSource(payload, onOpen = { _, _ -> upstreamOpened = true }),
            metaProvider = { meta },
            canWriteDisk = { false },
            isMemoryOnlyMode = { true }
        )
        assertArrayEquals(payload, readAll(dsReadOnlyHit, "https://www.guru.porn/a.mp4/", 0L, payload.size.toLong()))
        assertFalse(upstreamOpened)
    }

    @Test
    fun dataSource_propagatesUpstreamExceptionVerbatimAndDoesNotCommitDisk() {
        val dir = tempDir.newFolder("ds-403")
        val store = Mp4RangeCacheStore(dir)
        val meta = Mp4RangeEntryMeta(cacheKey = "guru:403#0:/a.mp4/", videoId = "guru:403", siteId = "guru")
        class SyntheticHttp403(val code: Int, val body: String) : IOException("HTTP $code $body")
        val wrongIpException = SyntheticHttp403(403, "Wrong IP")
        val throwingUpstream = object : Mp4RangeUpstream {
            override fun open(position: Long, length: Long): Long = throw wrongIpException
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                throw IOException("should not read")
            override fun currentUriString(): String? = null
            override fun responseHeaders(): Map<String, List<String>> = emptyMap()
            override fun close() = Unit
        }
        val ds = Mp4RangeStreamSession(
            store = store,
            upstream = throwingUpstream,
            metaProvider = { meta },
            canWriteDisk = { true }
        )
        var caught: SyntheticHttp403? = null
        try {
            ds.open("https://www.guru.porn/a.mp4/", 0L, C.LENGTH_UNSET.toLong())
        } catch (ex: SyntheticHttp403) {
            caught = ex
        } finally {
            ds.close()
        }
        assertNotNull(caught)
        assertSame(wrongIpException, caught)
        assertEquals(403, caught!!.code)
        assertEquals("Wrong IP", caught.body)
        assertEquals(0L, store.totalBytes())
    }

    @Test
    fun defaults_alignToFourMiBWithZeroFragmentPolicy() {
        val fourMiB = 4 * 1024 * 1024
        assertEquals(fourMiB, DEFAULT_MP4_RANGE_BLOCK_BYTES)
        assertEquals(DEFAULT_MP4_RANGE_BLOCK_BYTES, DEFAULT_MP4_RANGE_MIN_FLUSH_BYTES)
        assertEquals(fourMiB.toLong(), Mp4RangeCache.MAX_PRE_UNLOCK_BYTES)
    }

    @Test
    fun dataSource_midStreamCloseUnderFourMiBProducesNoFragmentsIncludingStartZero() {
        val dir = tempDir.newFolder("ds-no-frag")
        val store = Mp4RangeCacheStore(dir)
        val totalSize = 10 * 1024 * 1024 // 10 MiB
        val payload = ByteArray(totalSize) { (it % 251).toByte() }
        val meta = Mp4RangeEntryMeta(
            cacheKey = "guru:nofrag#0:/get_file/0/nofrag.mp4/",
            videoId = "guru:nofrag",
            siteId = "guru"
        )
        val upstream = FakeByteRangeDataSource(payload)

        // 1. 从 start == 0L 读取 1 MiB 后中途 close（非 EOF）-> 不得产生任何 .blk 碎文件
        val sessionStart0 = Mp4RangeStreamSession(
            storeProvider = { store },
            upstream = upstream,
            metaProvider = { meta },
            canWriteDisk = { true }
        )
        val head1MiB = ByteArray(1024 * 1024)
        sessionStart0.open("https://www.guru.porn/get_file/0/nofrag.mp4/", 0L, C.LENGTH_UNSET.toLong())
        var readTotal = 0
        while (readTotal < head1MiB.size) {
            val n = sessionStart0.read(head1MiB, readTotal, minOf(64 * 1024, head1MiB.size - readTotal))
            assertTrue(n > 0)
            readTotal += n
        }
        sessionStart0.close()
        assertEquals(0L, store.totalBytes())
        assertTrue(store.listEntries().isEmpty())

        // 2. 从 start == 0L 连续读取 9.5 MiB 后中途 close -> 仅落盘 2 个完整的 4 MiB 块，丢弃末尾 1.5 MiB 非 EOF 缓冲
        val sessionMid = Mp4RangeStreamSession(
            storeProvider = { store },
            upstream = upstream,
            metaProvider = { meta },
            canWriteDisk = { true }
        )
        val buf = ByteArray(64 * 1024)
        val targetRead = 9 * 1024 * 1024 + 512 * 1024
        sessionMid.open("https://www.guru.porn/get_file/0/nofrag.mp4/", 0L, C.LENGTH_UNSET.toLong())
        var readMid = 0
        while (readMid < targetRead) {
            val n = sessionMid.read(buf, 0, minOf(buf.size, targetRead - readMid))
            assertTrue(n > 0)
            readMid += n
        }
        sessionMid.close()
        val midSpans = store.listEntries().single().spans
        assertEquals(2, midSpans.size)
        assertEquals(0L to 4L * 1024L * 1024L, midSpans[0].start to midSpans[0].end)
        assertEquals(4L * 1024L * 1024L to 8L * 1024L * 1024L, midSpans[1].start to midSpans[1].end)
        assertEquals(8L * 1024L * 1024L, store.totalBytes())

        // 3. 读取剩余 [8 MiB, 10 MiB) 直至真实 EOF -> 尾块 2 MiB 正常落盘
        val sessionEof = Mp4RangeStreamSession(
            storeProvider = { store },
            upstream = upstream,
            metaProvider = { meta },
            canWriteDisk = { true }
        )
        val tail = readAll(sessionEof, "https://www.guru.porn/get_file/0/nofrag.mp4/", 8L * 1024L * 1024L, C.LENGTH_UNSET.toLong())
        assertArrayEquals(payload.copyOfRange(8 * 1024 * 1024, totalSize), tail)
        val finalSpans = store.listEntries().single().spans
        assertEquals(3, finalSpans.size)
        assertEquals(8L * 1024L * 1024L to totalSize.toLong(), finalSpans[2].start to finalSpans[2].end)
        assertEquals(totalSize.toLong(), store.totalBytes())
    }

    @Test
    fun dataSource_lazyStoreProviderDefersStoreCreationUntilOpen() {
        val dir = tempDir.newFolder("ds-lazy")
        var initCount = 0
        val payload = ByteArray(128 * 1024) { (it % 113).toByte() }
        val meta = Mp4RangeEntryMeta(cacheKey = "guru:lazy#0:/lazy.mp4/", videoId = "guru:lazy", siteId = "guru")
        val session = Mp4RangeStreamSession(
            storeProvider = {
                initCount++
                Mp4RangeCacheStore(dir)
            },
            upstream = FakeByteRangeDataSource(payload),
            metaProvider = { meta },
            canWriteDisk = { false },
            isMemoryOnlyMode = { true }
        )
        assertEquals("Store must not initialize on construction", 0, initCount)
        session.close()
        assertEquals("Closing unopened session must not initialize store", 0, initCount)
        assertArrayEquals(payload, readAll(session, "https://www.guru.porn/lazy.mp4/", 0L, C.LENGTH_UNSET.toLong()))
        assertEquals(1, initCount)
    }

    @Test
    fun mergeContiguousByteIntervals_mergesAdjacentAndOverlapping() {
        val merged = mergeContiguousByteIntervals(
            listOf(
                ByteInterval(200, 300),
                ByteInterval(0, 100),
                ByteInterval(100, 150),
                ByteInterval(140, 180),
                ByteInterval(400, 400) // empty ignored
            )
        )
        assertEquals(listOf(ByteInterval(0, 180), ByteInterval(200, 300)), merged)
    }

    @Test
    fun store_cachedIntervalsAndCopyRangeToFile_strictlyMatchesTotalLengthAndCopiesAtomically() {
        val cacheDir = tempDir.newFolder("copy-cache")
        val outDir = tempDir.newFolder("copy-out")
        val store = Mp4RangeCacheStore(cacheDir)
        val total = 150_000
        val payload = ByteArray(total) { idx -> ((idx * 17 + 3) and 0xFF).toByte() }
        val meta = Mp4RangeEntryMeta(
            cacheKey = "guru:copy#0:/get_file/0/copy.mp4/",
            videoId = "guru:copy",
            siteId = "guru"
        )
        // 写入相邻两块 [0, 50_000) 与 [50_000, 100_000) + 独立尾块 [120_000, 150_000)
        store.commitChunk(meta, 0L, payload.copyOfRange(0, 50_000), 50_000, total.toLong())
        store.commitChunk(meta, 50_000L, payload.copyOfRange(50_000, 100_000), 50_000, total.toLong())
        store.commitChunk(meta, 120_000L, payload.copyOfRange(120_000, 150_000), 30_000, total.toLong())

        // totalLength 不匹配时严格拒绝
        assertTrue(store.cachedContiguousIntervals(meta.cacheKey, total.toLong() + 1L).isEmpty())
        assertTrue(store.cachedContiguousIntervals(meta.cacheKey, -1L).isEmpty())

        // 严格匹配时应将相邻两块合并为 [0, 100_000)
        assertEquals(
            listOf(ByteInterval(0L, 100_000L), ByteInterval(120_000L, 150_000L)),
            store.cachedContiguousIntervals(meta.cacheKey, total.toLong())
        )

        // 跨两块精确子区间拷贝 [20_000, 80_000)
        val destOk = File(outDir, "part.0")
        assertTrue(store.copyRangeToFile(meta.cacheKey, total.toLong(), 20_000L, 80_000L, destOk))
        assertArrayEquals(payload.copyOfRange(20_000, 80_000), destOk.readBytes())
        assertTrue(outDir.listFiles()?.none { it.name.endsWith(".copytmp") } == true)

        // totalLength 不匹配拒绝拷贝
        val destBadLen = File(outDir, "part.badlen")
        assertFalse(store.copyRangeToFile(meta.cacheKey, total.toLong() + 1L, 0L, 50_000L, destBadLen))
        assertFalse(destBadLen.exists())

        // 请求区间跨未缓存空洞 [90_000, 130_000) 拒绝拷贝
        val destGap = File(outDir, "part.gap")
        assertFalse(store.copyRangeToFile(meta.cacheKey, total.toLong(), 90_000L, 130_000L, destGap))
        assertFalse(destGap.exists())
    }

    private fun readAll(ds: Mp4RangeStreamSession, uri: String, start: Long, length: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        ds.open(uri, start, length)
        try {
            while (true) {
                val n = ds.read(buf, 0, buf.size)
                if (n == C.RESULT_END_OF_INPUT) break
                if (n > 0) out.write(buf, 0, n)
            }
        } finally {
            ds.close()
        }
        return out.toByteArray()
    }

    private class FakeByteRangeDataSource(
        private val payload: ByteArray,
        private val onOpen: (position: Long, length: Long) -> Unit = { _, _ -> }
    ) : Mp4RangeUpstream {
        private var pos = 0
        private var remaining = 0
        private var headers: Map<String, List<String>> = emptyMap()

        override fun open(position: Long, length: Long): Long {
            onOpen(position, length)
            pos = position.toInt().coerceIn(0, payload.size)
            remaining = if (length == C.LENGTH_UNSET.toLong()) {
                payload.size - pos
            } else {
                minOf(length.toInt(), payload.size - pos).coerceAtLeast(0)
            }
            val endInclusive = (pos + remaining - 1).coerceAtLeast(pos)
            headers = mapOf(
                "Content-Range" to listOf("bytes $pos-$endInclusive/${payload.size}")
            )
            return remaining.toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (remaining <= 0) return C.RESULT_END_OF_INPUT
            val n = minOf(length, remaining)
            System.arraycopy(payload, pos, buffer, offset, n)
            pos += n
            remaining -= n
            return n
        }

        override fun currentUriString(): String = "https://www.guru.porn/fake.mp4/"

        override fun responseHeaders(): Map<String, List<String>> = headers

        override fun close() = Unit
    }
}
