package com.av123.video.data.playback

import com.av123.video.data.model.Episode
import com.av123.video.data.model.Video
import com.av123.video.data.prefs.DEFAULT_MP4_MULTI_THREAD_COUNT
import com.av123.video.data.prefs.DEFAULT_MP4_MULTI_THREAD_ENABLED
import com.av123.video.data.prefs.MP4_DOWNLOAD_THREAD_OPTIONS
import com.av123.video.data.prefs.normalizeMp4DownloadThreadCount
import com.av123.video.data.repository.PlaybackSource
import com.av123.video.data.source.GURU_SITE_ID
import com.av123.video.data.source.GuruWrongIpException
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class Mp4DownloadTest {

    @Test
    fun `parseContentRangeHeader parses partial, open total, and unsatisfied headers`() {
        assertEquals(
            ParsedContentRange(start = 100L, end = 199L, total = 500L),
            parseContentRangeHeader("bytes 100-199/500")
        )
        assertEquals(
            ParsedContentRange(start = 0L, end = 63L, total = -1L),
            parseContentRangeHeader("BYTES 0-63/*")
        )
        assertEquals(
            ParsedContentRange(start = -1L, end = -1L, total = 2048L),
            parseContentRangeHeader("bytes */2048")
        )
        assertNull(parseContentRangeHeader("items 0-10/20"))
        assertNull(parseContentRangeHeader("bytes 20-10/50"))
        assertNull(parseContentRangeHeader(null))
    }

    @Test
    fun `decideMp4RangeAction handles 206, 200, and 416 accurately`() {
        assertEquals(
            Mp4RangeResponseAction.APPEND,
            decideMp4RangeAction(206, 1024L, ParsedContentRange(1024L, 2047L, 4096L))
        )
        assertEquals(
            Mp4RangeResponseAction.INVALID_RANGE,
            decideMp4RangeAction(206, 1024L, ParsedContentRange(0L, 2047L, 4096L))
        )
        assertEquals(
            Mp4RangeResponseAction.RESTART_FROM_ZERO,
            decideMp4RangeAction(200, 1024L, null)
        )
        assertEquals(
            Mp4RangeResponseAction.ALREADY_COMPLETE,
            decideMp4RangeAction(416, 4096L, ParsedContentRange(-1L, -1L, 4096L))
        )
        assertEquals(
            Mp4RangeResponseAction.RESTART_FROM_ZERO,
            decideMp4RangeAction(416, 5000L, ParsedContentRange(-1L, -1L, 4096L))
        )
    }

    @Test
    fun `reconcileMp4EntriesOnStartup converts downloading to paused and drops missing completed files`() {
        val entries = listOf(
            Mp4DownloadEntry(
                taskKey = "guru:a#0",
                videoId = "guru:a",
                rawVideoId = "a",
                siteId = GURU_SITE_ID,
                title = "Downloading",
                fileName = "a.mp4",
                totalBytes = 1000L,
                downloadedBytes = 100L,
                status = OfflineDownloadStatus.DOWNLOADING
            ),
            Mp4DownloadEntry(
                taskKey = "guru:b#0",
                videoId = "guru:b",
                rawVideoId = "b",
                siteId = GURU_SITE_ID,
                title = "Promoted after rename",
                fileName = "b.mp4",
                totalBytes = 500L,
                downloadedBytes = 400L,
                status = OfflineDownloadStatus.DOWNLOADING
            ),
            Mp4DownloadEntry(
                taskKey = "guru:c#0",
                videoId = "guru:c",
                rawVideoId = "c",
                siteId = GURU_SITE_ID,
                title = "Missing final",
                fileName = "c.mp4",
                totalBytes = 500L,
                downloadedBytes = 500L,
                status = OfflineDownloadStatus.COMPLETED
            )
        )
        val reconciled = reconcileMp4EntriesOnStartup(
            entries = entries,
            fileLengthProvider = { name -> if (name == "b.mp4") 500L else 0L },
            partLengthProvider = { name -> if (name == "a.mp4") 320L else 0L }
        )
        assertEquals(2, reconciled.size)
        assertEquals(OfflineDownloadStatus.PAUSED, reconciled[0].status)
        assertEquals(320L, reconciled[0].downloadedBytes)
        assertEquals(OfflineDownloadStatus.COMPLETED, reconciled[1].status)
        assertEquals(500L, reconciled[1].downloadedBytes)
    }

    @Test
    fun `OfflineDownloadTask progress uses bytes when isByteProgress is true`() {
        val mp4Task = OfflineDownloadTask(
            taskKey = "guru:v#0",
            videoId = "guru:v",
            episodeIndex = 0,
            title = "Video",
            mode = OfflineDownloadMode.FULL_EPISODE,
            bytesDownloaded = 250L,
            totalBytes = 1000L,
            isByteProgress = true
        )
        assertEquals(0.25f, mp4Task.progress, 0.0001f)

        val hlsTask = OfflineDownloadTask(
            taskKey = "123:v#0",
            videoId = "v",
            episodeIndex = 0,
            title = "HLS",
            mode = OfflineDownloadMode.FULL_EPISODE,
            completedSegments = 3,
            totalSegments = 10,
            isByteProgress = false
        )
        assertEquals(0.3f, hlsTask.progress, 0.0001f)
    }

    @Test
    fun `toVideoSnapshot preserves quality label at episodeIndex`() {
        val entry = Mp4DownloadEntry(
            taskKey = "guru:slug#1",
            videoId = "guru:slug",
            rawVideoId = "slug",
            siteId = GURU_SITE_ID,
            episodeIndex = 1,
            episodeLabel = "720p",
            episodeCount = 3,
            title = "Sample",
            sourcePageUrl = "https://www.guru.porn/videos/slug/",
            fileName = "abc.mp4"
        )
        val snapshot = entry.toVideoSnapshot()
        assertEquals("slug", snapshot.id)
        assertEquals(GURU_SITE_ID, snapshot.siteId)
        assertEquals(3, snapshot.episodes.size)
        assertEquals("720p", snapshot.episodes[1].name)
        assertEquals("https://www.guru.porn/videos/slug/", snapshot.sourcePageUrl)
    }

    @Test
    fun `download full file, verify bytes, block delete while active, then delete`() = runBlocking {
        val dir = Files.createTempDirectory("mp4-dl-full").toFile()
        val payload = ByteArray(128 * 1024) { idx -> (idx % 251).toByte() }
        val server = startRangeServer(payload)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val isActive = AtomicReference(true)
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}/video.mp4"
            val manager = Mp4DownloadManager(
                baseDir = dir,
                scope = scope,
                httpClient = OkHttpClient(),
                isVideoPlaybackActive = { isActive.get() }
            )
            val video = sampleGuruVideo("vid-full")
            val storageKey = MediaStorageKeys.storageKey(GURU_SITE_ID, video.id)
            val key = OfflineDownloadManager.taskKey(storageKey, 0)
            manager.startDownload(video, 0, PlaybackSource(baseUrl))

            val done = withTimeout(10_000L) {
                manager.tasks.first { it[key]?.status == OfflineDownloadStatus.COMPLETED }
            }
            assertEquals(payload.size.toLong(), done[key]?.bytesDownloaded)
            val file = manager.getCompletedFile(storageKey, 0)
            assertNotNull(file)
            assertArrayEquals(payload, file!!.readBytes())
            assertTrue(manager.getCompletedPlaybackSource(storageKey, 0)?.url?.startsWith("file:") == true)
            assertEquals(payload.size.toLong() to 1, manager.completedUsage())

            // 播放中禁止删除
            assertFalse(manager.deleteDownload(storageKey, 0))
            assertTrue(file.isFile)

            // 释放后可删除
            isActive.set(false)
            assertTrue(manager.deleteDownload(storageKey, 0))
            assertFalse(file.exists())
            assertEquals(0L to 0, manager.completedUsage())
            assertNull(manager.getCompletedFile(storageKey, 0))
        } finally {
            scope.cancel()
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    @Test
    fun `pause mid-stream, restart manager, and resume with Range 206 append`() = runBlocking {
        val dir = Files.createTempDirectory("mp4-dl-resume").toFile()
        val payload = ByteArray(256 * 1024) { idx -> ((idx * 3) % 253).toByte() }
        val firstChunkSent = CountDownLatch(1)
        val allowContinue = CountDownLatch(1)
        val rangeHeadersSeen = mutableListOf<String?>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/video.mp4") { exchange ->
            val rangeHeader = exchange.requestHeaders.getFirst("Range")
            synchronized(rangeHeadersSeen) { rangeHeadersSeen += rangeHeader }
            if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                val start = rangeHeader.removePrefix("bytes=").substringBefore('-').toInt()
                val remaining = payload.size - start
                exchange.responseHeaders.add("Content-Range", "bytes $start-${payload.size - 1}/${payload.size}")
                exchange.sendResponseHeaders(206, remaining.toLong())
                exchange.responseBody.use { out ->
                    out.write(payload, start, remaining)
                }
            } else {
                exchange.sendResponseHeaders(200, payload.size.toLong())
                exchange.responseBody.use { out ->
                    out.write(payload, 0, 64 * 1024)
                    out.flush()
                    firstChunkSent.countDown()
                    allowContinue.await(5, TimeUnit.SECONDS)
                    out.write(payload, 64 * 1024, payload.size - 64 * 1024)
                }
            }
        }
        server.start()

        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}/video.mp4"
            val video = sampleGuruVideo("vid-resume")
            val storageKey = MediaStorageKeys.storageKey(GURU_SITE_ID, video.id)
            val key = OfflineDownloadManager.taskKey(storageKey, 0)

            val manager1 = Mp4DownloadManager(
                baseDir = dir,
                scope = scope1,
                httpClient = OkHttpClient()
            )
            manager1.startDownload(video, 0, PlaybackSource(baseUrl))
            assertTrue(firstChunkSent.await(5, TimeUnit.SECONDS))
            // 等待少量字节落盘后暂停
            val partFile = File(dir, "${buildMp4FileName(key)}.part")
            val deadline = System.currentTimeMillis() + 5_000L
            while ((!partFile.exists() || partFile.length() == 0L) && System.currentTimeMillis() < deadline) {
                Thread.sleep(20)
            }
            manager1.pauseDownload(storageKey, 0)
            allowContinue.countDown()
            scope1.cancel()

            val pausedBytes = partFile.length()
            assertTrue("Expected partial bytes on disk, got $pausedBytes", pausedBytes in 1L until payload.size.toLong())

            // 模拟进程重启：新建实例从索引恢复为 PAUSED，并通过 sourceResolver 刷新直链继续下载
            val refreshedCount = AtomicInteger(0)
            val manager2 = Mp4DownloadManager(
                baseDir = dir,
                scope = scope2,
                httpClient = OkHttpClient(),
                sourceResolver = { _, _ ->
                    refreshedCount.incrementAndGet()
                    PlaybackSource(baseUrl)
                }
            )
            val restored = manager2.tasks.value[key]
            assertNotNull(restored)
            assertEquals(OfflineDownloadStatus.PAUSED, restored?.status)
            assertEquals(pausedBytes, restored?.bytesDownloaded)

            assertTrue(manager2.resumeDownload(storageKey, 0))
            withTimeout(10_000L) {
                manager2.tasks.first { it[key]?.status == OfflineDownloadStatus.COMPLETED }
            }
            assertEquals(1, refreshedCount.get())
            assertTrue(synchronized(rangeHeadersSeen) { rangeHeadersSeen.any { it == "bytes=$pausedBytes-" } })
            val finalFile = manager2.getCompletedFile(storageKey, 0)
            assertNotNull(finalFile)
            assertArrayEquals(payload, finalFile!!.readBytes())
        } finally {
            allowContinue.countDown()
            scope1.cancel()
            scope2.cancel()
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    @Test
    fun `ordinary 403 refreshes source once while Wrong IP circuit-breaks immediately`() = runBlocking {
        val dir = Files.createTempDirectory("mp4-dl-403").toFile()
        val payload = ByteArray(16 * 1024) { idx -> (idx % 199).toByte() }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/stale.mp4") { exchange ->
            val msg = "Forbidden".toByteArray()
            exchange.sendResponseHeaders(403, msg.size.toLong())
            exchange.responseBody.use { it.write(msg) }
        }
        server.createContext("/wrong-ip.mp4") { exchange ->
            val msg = "Wrong IP".toByteArray()
            exchange.sendResponseHeaders(403, msg.size.toLong())
            exchange.responseBody.use { it.write(msg) }
        }
        server.createContext("/fresh.mp4") { exchange ->
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { it.write(payload) }
        }
        server.start()

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val port = server.address.port
            val resolverCalls = AtomicInteger(0)
            val manager = Mp4DownloadManager(
                baseDir = dir,
                scope = scope,
                httpClient = OkHttpClient(),
                sourceResolver = { _, _ ->
                    resolverCalls.incrementAndGet()
                    PlaybackSource("http://127.0.0.1:$port/fresh.mp4")
                }
            )

            // 1. 普通 403 -> 自动刷新一次后成功完成
            val video1 = sampleGuruVideo("vid-403-refresh")
            val key1 = OfflineDownloadManager.taskKey(MediaStorageKeys.storageKey(GURU_SITE_ID, video1.id), 0)
            manager.startDownload(video1, 0, PlaybackSource("http://127.0.0.1:$port/stale.mp4"))
            withTimeout(10_000L) {
                manager.tasks.first { it[key1]?.status == OfflineDownloadStatus.COMPLETED }
            }
            assertEquals(1, resolverCalls.get())

            // 2. 403 'Wrong IP' -> 直接熔断，不再调用 sourceResolver
            val video2 = sampleGuruVideo("vid-wrong-ip")
            val key2 = OfflineDownloadManager.taskKey(MediaStorageKeys.storageKey(GURU_SITE_ID, video2.id), 0)
            manager.startDownload(video2, 0, PlaybackSource("http://127.0.0.1:$port/wrong-ip.mp4"))
            val failed = withTimeout(10_000L) {
                manager.tasks.first { it[key2]?.status == OfflineDownloadStatus.FAILED }
            }
            assertEquals(1, resolverCalls.get())
            assertEquals(MP4_WRONG_IP_MESSAGE, failed[key2]?.errorMessage)

            // 3. sourceResolver 抛出 GuruWrongIpException -> 同样熔断
            val manager3 = Mp4DownloadManager(
                baseDir = Files.createTempDirectory("mp4-dl-wrongip-ex").toFile(),
                scope = scope,
                httpClient = OkHttpClient(),
                sourceResolver = { _, _ -> throw GuruWrongIpException("https://www.guru.porn/videos/x/") }
            )
            val video3 = sampleGuruVideo("vid-wrong-ip-ex")
            val key3 = OfflineDownloadManager.taskKey(MediaStorageKeys.storageKey(GURU_SITE_ID, video3.id), 0)
            manager3.startDownload(video3, 0, source = null)
            val failed3 = withTimeout(10_000L) {
                manager3.tasks.first { it[key3]?.status == OfflineDownloadStatus.FAILED }
            }
            assertEquals(MP4_WRONG_IP_MESSAGE, failed3[key3]?.errorMessage)
        } finally {
            scope.cancel()
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    @Test
    fun `server returning 200 on resume resets part file cleanly instead of corrupting`() = runBlocking {
        val dir = Files.createTempDirectory("mp4-dl-200-reset").toFile()
        val payload = ByteArray(32 * 1024) { idx -> (idx % 127).toByte() }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/no-range.mp4") { exchange ->
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { it.write(payload) }
        }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val video = sampleGuruVideo("vid-reset")
            val storageKey = MediaStorageKeys.storageKey(GURU_SITE_ID, video.id)
            val key = OfflineDownloadManager.taskKey(storageKey, 0)
            val partFile = File(dir, "${buildMp4FileName(key)}.part")
            partFile.writeBytes(ByteArray(1234) { 9 })

            val manager = Mp4DownloadManager(
                baseDir = dir,
                scope = scope,
                httpClient = OkHttpClient()
            )
            manager.startDownload(video, 0, PlaybackSource("http://127.0.0.1:${server.address.port}/no-range.mp4"))
            withTimeout(10_000L) {
                manager.tasks.first { it[key]?.status == OfflineDownloadStatus.COMPLETED }
            }
            val finalFile = manager.getCompletedFile(storageKey, 0)
            assertNotNull(finalFile)
            assertArrayEquals(payload, finalFile!!.readBytes())
        } finally {
            scope.cancel()
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    @Test
    fun `buildDownloadHttpClient disables inherited callTimeout while keeping connect and read timeouts`() {
        val base = OkHttpClient.Builder()
            .callTimeout(30L, TimeUnit.SECONDS)
            .connectTimeout(10L, TimeUnit.SECONDS)
            .readTimeout(10L, TimeUnit.SECONDS)
            .build()
        val download = Mp4DownloadManager.buildDownloadHttpClient(base)
        assertEquals(0, download.callTimeoutMillis)
        assertEquals(25_000, download.connectTimeoutMillis)
        assertEquals(30_000, download.readTimeoutMillis)
        assertTrue(download.followRedirects)
        assertTrue(download.followSslRedirects)
    }

    @Test
    fun `transient mid-stream IO drop auto-resumes via Range and completes`() = runBlocking {
        val dir = Files.createTempDirectory("mp4-dl-io-retry").toFile()
        val payload = ByteArray(128 * 1024) { idx -> ((idx * 7) % 241).toByte() }
        val attemptCount = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/flaky.mp4") { exchange ->
            val attempt = attemptCount.incrementAndGet()
            val range = exchange.requestHeaders.getFirst("Range")
            if (attempt == 1) {
                // 声明完整长度但只发前 32 KB 后直接断开，触发客户端重连续传
                exchange.sendResponseHeaders(200, payload.size.toLong())
                exchange.responseBody.use { out ->
                    out.write(payload, 0, 32 * 1024)
                }
            } else {
                val start = range?.removePrefix("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
                val remaining = payload.size - start
                exchange.responseHeaders.add("Content-Range", "bytes $start-${payload.size - 1}/${payload.size}")
                exchange.sendResponseHeaders(206, remaining.toLong())
                exchange.responseBody.use { out ->
                    out.write(payload, start, remaining)
                }
            }
        }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val video = sampleGuruVideo("vid-flaky")
            val storageKey = MediaStorageKeys.storageKey(GURU_SITE_ID, video.id)
            val key = OfflineDownloadManager.taskKey(storageKey, 0)
            val manager = Mp4DownloadManager(
                baseDir = dir,
                scope = scope,
                httpClient = OkHttpClient()
            )
            manager.startDownload(video, 0, PlaybackSource("http://127.0.0.1:${server.address.port}/flaky.mp4"))
            withTimeout(15_000L) {
                manager.tasks.first { it[key]?.status == OfflineDownloadStatus.COMPLETED }
            }
            assertTrue("Expected retry attempt >= 2, got ${attemptCount.get()}", attemptCount.get() >= 2)
            val finalFile = manager.getCompletedFile(storageKey, 0)
            assertNotNull(finalFile)
            assertArrayEquals(payload, finalFile!!.readBytes())
        } finally {
            scope.cancel()
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    @Test
    fun `in-flight progress updates keep updatedAtMs stable to prevent list reordering`() = runBlocking {
        val dir = Files.createTempDirectory("mp4-dl-stable-ts").toFile()
        val chunk = ByteArray(64 * 1024) { idx -> (idx % 181).toByte() }
        val allowFinish = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/slow.mp4") { exchange ->
            exchange.sendResponseHeaders(200, (chunk.size * 2).toLong())
            exchange.responseBody.use { out ->
                out.write(chunk)
                out.flush()
                allowFinish.await(5, TimeUnit.SECONDS)
                out.write(chunk)
            }
        }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val video = sampleGuruVideo("vid-stable-ts")
            val storageKey = MediaStorageKeys.storageKey(GURU_SITE_ID, video.id)
            val key = OfflineDownloadManager.taskKey(storageKey, 0)
            val manager = Mp4DownloadManager(
                baseDir = dir,
                scope = scope,
                httpClient = OkHttpClient()
            )
            manager.startDownload(video, 0, PlaybackSource("http://127.0.0.1:${server.address.port}/slow.mp4"))
            val initialUpdatedAt = manager.tasks.value[key]!!.updatedAtMs
            val progressed = withTimeout(5_000L) {
                manager.tasks.first {
                    val task = it[key]
                    task != null && task.status == OfflineDownloadStatus.DOWNLOADING && task.bytesDownloaded > 0L
                }
            }
            assertEquals(initialUpdatedAt, progressed[key]!!.updatedAtMs)
            allowFinish.countDown()
            val completed = withTimeout(10_000L) {
                manager.tasks.first { it[key]?.status == OfflineDownloadStatus.COMPLETED }
            }
            assertTrue(completed[key]!!.updatedAtMs >= initialUpdatedAt)
        } finally {
            allowFinish.countDown()
            scope.cancel()
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    @Test
    fun `multi-thread settings defaults and thread option normalization`() {
        assertFalse(DEFAULT_MP4_MULTI_THREAD_ENABLED)
        assertEquals(4, DEFAULT_MP4_MULTI_THREAD_COUNT)
        assertEquals(listOf(2, 4, 8, 16, 32), MP4_DOWNLOAD_THREAD_OPTIONS)
        assertEquals(2, normalizeMp4DownloadThreadCount(1))
        assertEquals(4, normalizeMp4DownloadThreadCount(4))
        assertEquals(16, normalizeMp4DownloadThreadCount(15))
        assertEquals(32, normalizeMp4DownloadThreadCount(64))
    }

    @Test
    fun `planMp4Segments splits evenly with remainder in last segment and clamps small files`() {
        assertTrue(planMp4Segments(1000L, 1, minSegmentBytes = 100L).isEmpty())
        assertTrue(planMp4Segments(150L, 4, minSegmentBytes = 100L).isEmpty())
        val four = planMp4Segments(1003L, 4, minSegmentBytes = 100L)
        assertEquals(4, four.size)
        assertEquals(0L, four.first().start)
        assertEquals(1002L, four.last().end)
        assertEquals(1003L, four.sumOf { it.totalBytes })
        for (i in 1 until four.size) {
            assertEquals(four[i - 1].end + 1L, four[i].start)
        }
        val clamped = planMp4Segments(500L, 32, minSegmentBytes = 100L)
        assertEquals(5, clamped.size)
        assertEquals(500L, clamped.sumOf { it.totalBytes })
    }

    @Test
    fun `reconcileMp4EntriesOnStartup reconciles segmented part files accurately`() {
        val segs = listOf(
            Mp4SegmentState(index = 0, start = 0L, end = 99L, downloaded = 10L, completed = false),
            Mp4SegmentState(index = 1, start = 100L, end = 199L, downloaded = 100L, completed = true),
            Mp4SegmentState(index = 2, start = 200L, end = 299L, downloaded = 0L, completed = false)
        )
        val entry = Mp4DownloadEntry(
            taskKey = "guru:seg#0",
            videoId = "guru:seg",
            rawVideoId = "seg",
            siteId = GURU_SITE_ID,
            title = "Segmented",
            fileName = "seg.mp4",
            totalBytes = 300L,
            downloadedBytes = 110L,
            status = OfflineDownloadStatus.DOWNLOADING,
            threadCount = 3,
            segments = segs
        )
        val reconciled = reconcileMp4EntriesOnStartup(
            entries = listOf(entry),
            fileLengthProvider = { 0L },
            partLengthProvider = { 0L },
            segmentPartLengthProvider = { _, idx ->
                when (idx) {
                    0 -> 100L // 完成
                    1 -> 80L  // 磁盘实际仅 80B，应回退未完成
                    else -> 250L // 超出区间应夹紧至 100B
                }
            }
        )
        val item = reconciled.single()
        assertEquals(OfflineDownloadStatus.PAUSED, item.status)
        assertEquals(280L, item.downloadedBytes)
        assertTrue(item.segments[0].completed)
        assertEquals(80L, item.segments[1].downloaded)
        assertFalse(item.segments[1].completed)
        assertEquals(100L, item.segments[2].downloaded)
        assertTrue(item.segments[2].completed)
    }

    @Test
    fun `multi-thread download with 4, 16, and 32 threads matches SHA-256 and leaves no part files`() = runBlocking {
        for (threads in listOf(4, 16, 32)) {
            val dir = Files.createTempDirectory("mp4-dl-mt-$threads").toFile()
            val payload = ByteArray(128 * 1024 + 37) { idx -> ((idx * 7 + threads) % 251).toByte() }
            val expectedHash = sha256Hex(payload)
            val server = startClosedRangeServer(payload)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val manager = Mp4DownloadManager(
                    baseDir = dir,
                    scope = scope,
                    httpClient = OkHttpClient(),
                    minMultiThreadFileBytes = 16 * 1024L,
                    minSegmentBytes = 2 * 1024L
                )
                val video = sampleGuruVideo("vid-mt-$threads")
                val storageKey = MediaStorageKeys.storageKey(GURU_SITE_ID, video.id)
                val key = OfflineDownloadManager.taskKey(storageKey, 0)
                manager.startDownload(
                    video = video,
                    episodeIndex = 0,
                    source = PlaybackSource("http://127.0.0.1:${server.address.port}/video.mp4"),
                    threadCount = threads
                )
                val done = withTimeout(15_000L) {
                    manager.tasks.first { it[key]?.status == OfflineDownloadStatus.COMPLETED }
                }
                assertEquals(payload.size.toLong(), done[key]?.bytesDownloaded)
                val finalFile = manager.getCompletedFile(storageKey, 0)
                assertNotNull(finalFile)
                assertEquals(expectedHash, sha256Hex(finalFile!!.readBytes()))
                assertTrue(
                    "Unexpected leftover part files for $threads threads",
                    dir.listFiles()?.none { it.name.contains(".part") || it.name.endsWith(".merge") } == true
                )
            } finally {
                scope.cancel()
                server.stop(0)
                dir.deleteRecursively()
            }
        }
    }

    @Test
    fun `multi-thread pre-resolves 302 redirect once so workers hit CDN directly`() = runBlocking {
        val dir = Files.createTempDirectory("mp4-dl-302").toFile()
        val payload = ByteArray(64 * 1024) { idx -> (idx % 199).toByte() }
        val redirectHits = AtomicInteger(0)
        val cdnHits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        val port = server.address.port
        server.createContext("/redirect") { exchange ->
            redirectHits.incrementAndGet()
            exchange.responseHeaders.add("Location", "http://127.0.0.1:$port/cdn.mp4")
            exchange.sendResponseHeaders(302, -1L)
            exchange.close()
        }
        server.createContext("/cdn.mp4") { exchange ->
            cdnHits.incrementAndGet()
            serveByteRange(exchange, payload)
        }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val manager = Mp4DownloadManager(
                baseDir = dir,
                scope = scope,
                httpClient = OkHttpClient(),
                minMultiThreadFileBytes = 8 * 1024L,
                minSegmentBytes = 8 * 1024L
            )
            val video = sampleGuruVideo("vid-302")
            val storageKey = MediaStorageKeys.storageKey(GURU_SITE_ID, video.id)
            val key = OfflineDownloadManager.taskKey(storageKey, 0)
            manager.startDownload(
                video = video,
                episodeIndex = 0,
                source = PlaybackSource("http://127.0.0.1:$port/redirect"),
                threadCount = 4
            )
            withTimeout(15_000L) {
                manager.tasks.first { it[key]?.status == OfflineDownloadStatus.COMPLETED }
            }
            assertEquals("Expected only 1 redirect probe hit", 1, redirectHits.get())
            assertTrue("Expected probe + 4 segment hits on CDN, got ${cdnHits.get()}", cdnHits.get() >= 5)
            assertArrayEquals(payload, manager.getCompletedFile(storageKey, 0)!!.readBytes())
        } finally {
            scope.cancel()
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    @Test
    fun `multi-thread falls back to single-thread when server returns 200 without Range`() = runBlocking {
        val dir = Files.createTempDirectory("mp4-dl-fallback").toFile()
        val payload = ByteArray(48 * 1024) { idx -> ((idx * 5) % 241).toByte() }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/no-range.mp4") { exchange ->
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { it.write(payload) }
        }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val manager = Mp4DownloadManager(
                baseDir = dir,
                scope = scope,
                httpClient = OkHttpClient(),
                minMultiThreadFileBytes = 8 * 1024L,
                minSegmentBytes = 8 * 1024L
            )
            val video = sampleGuruVideo("vid-fallback")
            val storageKey = MediaStorageKeys.storageKey(GURU_SITE_ID, video.id)
            val key = OfflineDownloadManager.taskKey(storageKey, 0)
            manager.startDownload(
                video = video,
                episodeIndex = 0,
                source = PlaybackSource("http://127.0.0.1:${server.address.port}/no-range.mp4"),
                threadCount = 8
            )
            val done = withTimeout(10_000L) {
                manager.tasks.first { it[key]?.status == OfflineDownloadStatus.COMPLETED }
            }
            assertEquals(1, done[key]?.threadCount)
            assertArrayEquals(payload, manager.getCompletedFile(storageKey, 0)!!.readBytes())
        } finally {
            scope.cancel()
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    @Test
    fun `multi-thread pause, restart manager, and resume completes with exact SHA-256`() = runBlocking {
        val dir = Files.createTempDirectory("mp4-dl-mt-resume").toFile()
        val payload = ByteArray(128 * 1024) { idx -> ((idx * 11) % 251).toByte() }
        val firstChunkWritten = CountDownLatch(1)
        val allowFinish = CountDownLatch(1)
        val pausedOnce = AtomicBoolean(false)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/video.mp4") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            if (range == "bytes=0-0") {
                exchange.responseHeaders.add("Content-Range", "bytes 0-0/${payload.size}")
                exchange.sendResponseHeaders(206, 1L)
                exchange.responseBody.use { it.write(payload, 0, 1) }
                return@createContext
            }
            if (range != null && range.startsWith("bytes=")) {
                val bounds = range.removePrefix("bytes=").split('-')
                val start = bounds[0].toInt()
                val end = bounds.getOrNull(1)?.toIntOrNull() ?: (payload.size - 1)
                val len = end - start + 1
                exchange.responseHeaders.add("Content-Range", "bytes $start-$end/${payload.size}")
                exchange.sendResponseHeaders(206, len.toLong())
                exchange.responseBody.use { out ->
                    if (!pausedOnce.get() && len > 8192) {
                        out.write(payload, start, 8192)
                        out.flush()
                        firstChunkWritten.countDown()
                        allowFinish.await(5, TimeUnit.SECONDS)
                        out.write(payload, start + 8192, len - 8192)
                    } else {
                        out.write(payload, start, len)
                    }
                }
            } else {
                exchange.sendResponseHeaders(200, payload.size.toLong())
                exchange.responseBody.use { it.write(payload) }
            }
        }
        server.start()
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val url = "http://127.0.0.1:${server.address.port}/video.mp4"
            val video = sampleGuruVideo("vid-mt-resume")
            val storageKey = MediaStorageKeys.storageKey(GURU_SITE_ID, video.id)
            val key = OfflineDownloadManager.taskKey(storageKey, 0)

            val m1 = Mp4DownloadManager(
                baseDir = dir,
                scope = scope1,
                httpClient = OkHttpClient(),
                minMultiThreadFileBytes = 16 * 1024L,
                minSegmentBytes = 16 * 1024L
            )
            m1.startDownload(video, 0, PlaybackSource(url), threadCount = 4)
            assertTrue(firstChunkWritten.await(5, TimeUnit.SECONDS))
            withTimeout(5_000L) {
                m1.tasks.first { (it[key]?.bytesDownloaded ?: 0L) > 0L }
            }
            pausedOnce.set(true)
            m1.pauseDownload(storageKey, 0)
            allowFinish.countDown()
            scope1.cancel()

            // 模拟强杀重启：新实例读取磁盘 `.part.*` 精确恢复为 PAUSED
            val m2 = Mp4DownloadManager(
                baseDir = dir,
                scope = scope2,
                httpClient = OkHttpClient(),
                minMultiThreadFileBytes = 16 * 1024L,
                minSegmentBytes = 16 * 1024L
            )
            val restored = m2.tasks.value[key]
            assertNotNull(restored)
            assertEquals(OfflineDownloadStatus.PAUSED, restored!!.status)
            assertTrue(restored.bytesDownloaded > 0L)
            assertTrue(m2.resumeDownload(storageKey, 0, fallbackSource = PlaybackSource(url)))

            withTimeout(15_000L) {
                m2.tasks.first { it[key]?.status == OfflineDownloadStatus.COMPLETED }
            }
            assertEquals(sha256Hex(payload), sha256Hex(m2.getCompletedFile(storageKey, 0)!!.readBytes()))
            assertTrue(dir.listFiles()?.none { it.name.contains(".part") || it.name.endsWith(".merge") } == true)
        } finally {
            allowFinish.countDown()
            scope1.cancel()
            scope2.cancel()
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    @Test
    fun `multi-thread coordinates single-flight 403 refresh and cancels cleanly`() = runBlocking {
        val dir = Files.createTempDirectory("mp4-dl-mt-403").toFile()
        val payload = ByteArray(64 * 1024) { idx -> (idx % 233).toByte() }
        val resolverCalls = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        val port = server.address.port
        server.createContext("/video.mp4") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            val token = exchange.requestURI.query.orEmpty()
            if (range == "bytes=0-0") {
                exchange.responseHeaders.add("Content-Range", "bytes 0-0/${payload.size}")
                exchange.sendResponseHeaders(206, 1L)
                exchange.responseBody.use { it.write(payload, 0, 1) }
                return@createContext
            }
            if (!token.contains("tok=fresh")) {
                val msg = "Expired".toByteArray()
                exchange.sendResponseHeaders(403, msg.size.toLong())
                exchange.responseBody.use { it.write(msg) }
                return@createContext
            }
            serveByteRange(exchange, payload)
        }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val video = sampleGuruVideo("vid-mt-403")
            val storageKey = MediaStorageKeys.storageKey(GURU_SITE_ID, video.id)
            val key = OfflineDownloadManager.taskKey(storageKey, 0)
            val manager = Mp4DownloadManager(
                baseDir = dir,
                scope = scope,
                httpClient = OkHttpClient(),
                sourceResolver = { _, _ ->
                    resolverCalls.incrementAndGet()
                    PlaybackSource("http://127.0.0.1:$port/video.mp4?tok=fresh")
                },
                minMultiThreadFileBytes = 8 * 1024L,
                minSegmentBytes = 8 * 1024L
            )
            manager.startDownload(
                video = video,
                episodeIndex = 0,
                source = PlaybackSource("http://127.0.0.1:$port/video.mp4?tok=old"),
                threadCount = 4
            )
            withTimeout(15_000L) {
                manager.tasks.first { it[key]?.status == OfflineDownloadStatus.COMPLETED }
            }
            assertEquals("Expected single-flight 403 refresh to call resolver once", 1, resolverCalls.get())
            assertArrayEquals(payload, manager.getCompletedFile(storageKey, 0)!!.readBytes())
        } finally {
            scope.cancel()
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    @Test
    fun `multi-thread melts down immediately on Wrong IP without invoking resolver`() = runBlocking {
        val dir = Files.createTempDirectory("mp4-dl-mt-wrongip").toFile()
        val payload = ByteArray(64 * 1024) { idx -> (idx % 173).toByte() }
        val resolverCalls = AtomicInteger(0)
        val othersInFlight = CountDownLatch(3)
        val wrongIpReplied = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/video.mp4") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            if (range == "bytes=0-0") {
                exchange.responseHeaders.add("Content-Range", "bytes 0-0/${payload.size}")
                exchange.sendResponseHeaders(206, 1L)
                exchange.responseBody.use { it.write(payload, 0, 1) }
                return@createContext
            }
            if (range?.startsWith("bytes=0-") == true) {
                // 等其余 3 个分片请求都进入服务端后再返回 Wrong IP，
                // 确保它们仍挂在客户端在途请求上，稳定触发 cancelAllCalls() 取消竞态
                othersInFlight.await(5, TimeUnit.SECONDS)
                val msg = "Wrong IP".toByteArray()
                exchange.sendResponseHeaders(403, msg.size.toLong())
                exchange.responseBody.use { it.write(msg) }
                wrongIpReplied.countDown()
                return@createContext
            }
            othersInFlight.countDown()
            wrongIpReplied.await(5, TimeUnit.SECONDS)
            runCatching {
                val msg = "Wrong IP".toByteArray()
                exchange.sendResponseHeaders(403, msg.size.toLong())
                exchange.responseBody.use { it.write(msg) }
            }
        }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val video = sampleGuruVideo("vid-mt-wrongip")
            val storageKey = MediaStorageKeys.storageKey(GURU_SITE_ID, video.id)
            val key = OfflineDownloadManager.taskKey(storageKey, 0)
            val manager = Mp4DownloadManager(
                baseDir = dir,
                scope = scope,
                httpClient = OkHttpClient(),
                sourceResolver = { _, _ ->
                    resolverCalls.incrementAndGet()
                    null
                },
                minMultiThreadFileBytes = 8 * 1024L,
                minSegmentBytes = 8 * 1024L
            )
            manager.startDownload(
                video = video,
                episodeIndex = 0,
                source = PlaybackSource("http://127.0.0.1:${server.address.port}/video.mp4"),
                threadCount = 4
            )
            val failed = withTimeout(10_000L) {
                manager.tasks.first { it[key]?.status == OfflineDownloadStatus.FAILED }
            }
            assertEquals(MP4_WRONG_IP_MESSAGE, failed[key]?.errorMessage)
            assertEquals(0, resolverCalls.get())
            manager.cancelDownload(storageKey, 0)
            assertTrue(dir.listFiles()?.none { it.name.contains(".part") } == true)
        } finally {
            scope.cancel()
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    @Test
    fun `planMp4SegmentsWithCache marks hit ranges and splits remaining holes evenly`() {
        val (segs, cachedIdx) = planMp4SegmentsWithCache(
            totalBytes = 1000L,
            requestedThreads = 4,
            cachedIntervals = listOf(ByteInterval(0L, 200L), ByteInterval(500L, 600L)),
            minSegmentBytes = 100L
        )
        assertEquals(1000L, segs.sumOf { it.totalBytes })
        assertEquals(0L, segs.first().start)
        assertEquals(999L, segs.last().end)
        for (i in 1 until segs.size) {
            assertEquals(segs[i - 1].end + 1L, segs[i].start)
        }
        val cachedRanges = cachedIdx.map { segs[it].start to (segs[it].end + 1L) }
        assertEquals(listOf(0L to 200L, 500L to 600L), cachedRanges)
        val networkCount = segs.size - cachedIdx.size
        assertTrue("Expected network chunks <= requestedThreads, got $networkCount", networkCount in 2..4)

        // 100% 命中时无网络分片
        val (fullSegs, fullCached) = planMp4SegmentsWithCache(
            totalBytes = 1000L,
            requestedThreads = 4,
            cachedIntervals = listOf(ByteInterval(0L, 1000L)),
            minSegmentBytes = 100L
        )
        assertEquals(1, fullSegs.size)
        assertEquals(setOf(0), fullCached)
    }

    @Test
    fun `download reuses online cache skipping hit ranges matches SHA-256 and clears cache on complete`() = runBlocking {
        val dir = Files.createTempDirectory("mp4-dl-reuse-ok").toFile()
        val cacheDir = Files.createTempDirectory("mp4-cache-reuse-ok").toFile()
        val payload = ByteArray(192 * 1024 + 19) { idx -> ((idx * 13 + 7) % 251).toByte() }
        val expectedHash = sha256Hex(payload)
        val requestedRanges = mutableListOf<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/video.mp4") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            if (range != null) {
                synchronized(requestedRanges) { requestedRanges += range }
            }
            serveByteRange(exchange, payload)
        }
        server.start()

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val url = "http://127.0.0.1:${server.address.port}/video.mp4?v-acctoken=fresh123"
            val video = sampleGuruVideo("vid-reuse-ok")
            val storageKey = MediaStorageKeys.storageKey(GURU_SITE_ID, video.id)
            val key = OfflineDownloadManager.taskKey(storageKey, 0)
            val cacheStore = Mp4RangeCacheStore(cacheDir)
            val bridge = createTestOnlineCacheBridge(cacheStore)
            val cacheKey = bridge.cacheKeyFor(url, video, 0)
            val meta = Mp4RangeEntryMeta(cacheKey = cacheKey, videoId = storageKey, siteId = GURU_SITE_ID)

            // 预置在线缓存：[0, 64KB) 与 [128KB, 160KB)（模拟在线观看后中途 Seek）
            cacheStore.commitChunk(meta, 0L, payload.copyOfRange(0, 64 * 1024), 64 * 1024, payload.size.toLong())
            cacheStore.commitChunk(meta, 128L * 1024L, payload.copyOfRange(128 * 1024, 160 * 1024), 32 * 1024, payload.size.toLong())
            assertEquals(96L * 1024L, cacheStore.totalBytes())

            val manager = Mp4DownloadManager(
                baseDir = dir,
                scope = scope,
                httpClient = OkHttpClient(),
                minMultiThreadFileBytes = 16 * 1024L,
                minSegmentBytes = 16 * 1024L,
                onlineCacheBridge = bridge
            )
            manager.startDownload(video, 0, PlaybackSource(url), threadCount = 4)
            withTimeout(15_000L) {
                manager.tasks.first { it[key]?.status == OfflineDownloadStatus.COMPLETED }
            }

            // 1. 校验最终文件 SHA-256 与全量下载完全一致，无残余 .part / .merge
            val finalFile = manager.getCompletedFile(storageKey, 0)
            assertNotNull(finalFile)
            assertEquals(expectedHash, sha256Hex(finalFile!!.readBytes()))
            assertTrue(dir.listFiles()?.none { it.name.contains(".part") || it.name.endsWith(".merge") } == true)

            // 2. 校验除 probe (bytes=0-0) 外，网络请求严格跳过 [0, 64KB) 和 [128KB, 160KB)
            val recordedRanges = synchronized(requestedRanges) { requestedRanges.toList() }
            val bodyRanges = recordedRanges.filterNot { it == "bytes=0-0" }.map { r ->
                val parts = r.removePrefix("bytes=").split('-')
                parts[0].toLong() to parts[1].toLong()
            }
            assertTrue("Expected network download for holes only", bodyRanges.isNotEmpty())
            val cachedByteCount = 64L * 1024L + 32L * 1024L
            val downloadedBytes = bodyRanges.sumOf { (s, e) -> e - s + 1L }
            assertEquals(payload.size.toLong() - cachedByteCount, downloadedBytes)
            assertTrue(bodyRanges.none { (s, e) -> s < 64L * 1024L && e >= 0L })
            assertTrue(bodyRanges.none { (s, e) -> s < 160L * 1024L && e >= 128L * 1024L })

            // 3. 完成后在线缓存池对应视频字节块立即被清空
            assertEquals(0L, cacheStore.totalBytes())
            assertTrue(cacheStore.listEntries().isEmpty())
        } finally {
            scope.cancel()
            server.stop(0)
            dir.deleteRecursively()
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `download ignores online cache when totalLength mismatches and clears cache on complete`() = runBlocking {
        val dir = Files.createTempDirectory("mp4-dl-reuse-mismatch").toFile()
        val cacheDir = Files.createTempDirectory("mp4-cache-reuse-mismatch").toFile()
        val payload = ByteArray(96 * 1024) { idx -> (idx % 239).toByte() }
        val requestedRanges = mutableListOf<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/video.mp4") { exchange ->
            exchange.requestHeaders.getFirst("Range")?.let { r ->
                synchronized(requestedRanges) { requestedRanges += r }
            }
            serveByteRange(exchange, payload)
        }
        server.start()

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val url = "http://127.0.0.1:${server.address.port}/video.mp4"
            val video = sampleGuruVideo("vid-reuse-mismatch")
            val storageKey = MediaStorageKeys.storageKey(GURU_SITE_ID, video.id)
            val key = OfflineDownloadManager.taskKey(storageKey, 0)
            val cacheStore = Mp4RangeCacheStore(cacheDir)
            val bridge = createTestOnlineCacheBridge(cacheStore)
            val cacheKey = bridge.cacheKeyFor(url, video, 0)
            val meta = Mp4RangeEntryMeta(cacheKey = cacheKey, videoId = storageKey, siteId = GURU_SITE_ID)

            // 写入错误的 totalLength（比真实文件大 100 字节）和错误内容
            cacheStore.commitChunk(meta, 0L, ByteArray(32 * 1024) { 0x55 }, 32 * 1024, payload.size.toLong() + 100L)

            val manager = Mp4DownloadManager(
                baseDir = dir,
                scope = scope,
                httpClient = OkHttpClient(),
                minMultiThreadFileBytes = 16 * 1024L,
                minSegmentBytes = 16 * 1024L,
                onlineCacheBridge = bridge
            )
            manager.startDownload(video, 0, PlaybackSource(url), threadCount = 4)
            withTimeout(15_000L) {
                manager.tasks.first { it[key]?.status == OfflineDownloadStatus.COMPLETED }
            }

            // 必须全量下载（字节数等于 payload.size），绝不复用脏缓存
            val recordedRanges = synchronized(requestedRanges) { requestedRanges.toList() }
            val bodyBytes = recordedRanges.filterNot { it == "bytes=0-0" }.sumOf { r ->
                val parts = r.removePrefix("bytes=").split('-')
                parts[1].toLong() - parts[0].toLong() + 1L
            }
            assertEquals(payload.size.toLong(), bodyBytes)
            assertArrayEquals(payload, manager.getCompletedFile(storageKey, 0)!!.readBytes())
            assertEquals(0L, cacheStore.totalBytes())
        } finally {
            scope.cancel()
            server.stop(0)
            dir.deleteRecursively()
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `download discards pre-filled cache segments on 200 OK fallback and clears online cache`() = runBlocking {
        val dir = Files.createTempDirectory("mp4-dl-reuse-200").toFile()
        val cacheDir = Files.createTempDirectory("mp4-cache-reuse-200").toFile()
        val payload = ByteArray(96 * 1024) { idx -> ((idx * 9) % 241).toByte() }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/video.mp4") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            if (range == "bytes=0-0") {
                // probe 返回 206 使缓存预填生效，后续正文请求返回 200 模拟忽略 Range 降级
                exchange.responseHeaders.add("Content-Range", "bytes 0-0/${payload.size}")
                exchange.sendResponseHeaders(206, 1L)
                exchange.responseBody.use { it.write(payload, 0, 1) }
            } else {
                exchange.sendResponseHeaders(200, payload.size.toLong())
                exchange.responseBody.use { it.write(payload) }
            }
        }
        server.start()

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val url = "http://127.0.0.1:${server.address.port}/video.mp4"
            val video = sampleGuruVideo("vid-reuse-200")
            val storageKey = MediaStorageKeys.storageKey(GURU_SITE_ID, video.id)
            val key = OfflineDownloadManager.taskKey(storageKey, 0)
            val cacheStore = Mp4RangeCacheStore(cacheDir)
            val bridge = createTestOnlineCacheBridge(cacheStore)
            val cacheKey = bridge.cacheKeyFor(url, video, 0)
            val meta = Mp4RangeEntryMeta(cacheKey = cacheKey, videoId = storageKey, siteId = GURU_SITE_ID)

            // 预置前 32KB 在线缓存
            cacheStore.commitChunk(meta, 0L, payload.copyOfRange(0, 32 * 1024), 32 * 1024, payload.size.toLong())

            val manager = Mp4DownloadManager(
                baseDir = dir,
                scope = scope,
                httpClient = OkHttpClient(),
                minMultiThreadFileBytes = 16 * 1024L,
                minSegmentBytes = 16 * 1024L,
                onlineCacheBridge = bridge
            )
            manager.startDownload(video, 0, PlaybackSource(url), threadCount = 1)
            val done = withTimeout(15_000L) {
                manager.tasks.first { it[key]?.status == OfflineDownloadStatus.COMPLETED }
            }

            assertEquals(1, done[key]?.threadCount)
            assertEquals(sha256Hex(payload), sha256Hex(manager.getCompletedFile(storageKey, 0)!!.readBytes()))
            assertTrue(dir.listFiles()?.none { it.name.contains(".part") || it.name.endsWith(".merge") } == true)
            assertEquals(0L, cacheStore.totalBytes())
        } finally {
            scope.cancel()
            server.stop(0)
            dir.deleteRecursively()
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `fully cached online video completes with zero body requests and clears duplicate cache`() = runBlocking {
        val dir = Files.createTempDirectory("mp4-dl-reuse-full").toFile()
        val cacheDir = Files.createTempDirectory("mp4-cache-reuse-full").toFile()
        val payload = ByteArray(64 * 1024) { idx -> (idx % 197).toByte() }
        val nonProbeHits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/video.mp4") { exchange ->
            if (exchange.requestHeaders.getFirst("Range") != "bytes=0-0") {
                nonProbeHits.incrementAndGet()
            }
            serveByteRange(exchange, payload)
        }
        server.start()

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val url = "http://127.0.0.1:${server.address.port}/video.mp4"
            val video = sampleGuruVideo("vid-reuse-full")
            val storageKey = MediaStorageKeys.storageKey(GURU_SITE_ID, video.id)
            val key = OfflineDownloadManager.taskKey(storageKey, 0)
            val cacheStore = Mp4RangeCacheStore(cacheDir)
            val bridge = createTestOnlineCacheBridge(cacheStore)
            val cacheKey = bridge.cacheKeyFor(url, video, 0)
            val meta = Mp4RangeEntryMeta(cacheKey = cacheKey, videoId = storageKey, siteId = GURU_SITE_ID)
            cacheStore.commitChunk(meta, 0L, payload, payload.size, payload.size.toLong())

            val manager = Mp4DownloadManager(
                baseDir = dir,
                scope = scope,
                httpClient = OkHttpClient(),
                onlineCacheBridge = bridge
            )
            manager.startDownload(video, 0, PlaybackSource(url), threadCount = 1)
            withTimeout(10_000L) {
                manager.tasks.first { it[key]?.status == OfflineDownloadStatus.COMPLETED }
            }

            assertEquals(0, nonProbeHits.get())
            assertEquals(sha256Hex(payload), sha256Hex(manager.getCompletedFile(storageKey, 0)!!.readBytes()))
            assertEquals(0L, cacheStore.totalBytes())
        } finally {
            scope.cancel()
            server.stop(0)
            dir.deleteRecursively()
            cacheDir.deleteRecursively()
        }
    }

    private fun createTestOnlineCacheBridge(cacheStore: Mp4RangeCacheStore): Mp4OnlineCacheBridge =
        object : Mp4OnlineCacheBridge {
            override fun cacheKeyFor(uriString: String, video: Video, episodeIndex: Int): String {
                val storageId = MediaStorageKeys.storageKey(video.siteId, video.id)
                return buildMediaCacheKey(
                    uriString = uriString,
                    videoScope = "$storageId#$episodeIndex",
                    extraEphemeralQueryParams = setOf("v-acctoken")
                )
            }

            override fun hasPotentialCache(cacheKey: String): Boolean =
                cacheStore.hasPotentialCache(cacheKey)

            override fun cachedContiguousIntervals(
                cacheKey: String,
                expectedTotalLength: Long
            ): List<ByteInterval> = cacheStore.cachedContiguousIntervals(cacheKey, expectedTotalLength)

            override fun copyRangeToFile(
                cacheKey: String,
                expectedTotalLength: Long,
                start: Long,
                endExclusive: Long,
                destFile: File
            ): Boolean = cacheStore.copyRangeToFile(cacheKey, expectedTotalLength, start, endExclusive, destFile)

            override fun removeVideo(storageVideoKey: String) {
                cacheStore.removeVideo(storageVideoKey)
            }
        }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun serveByteRange(exchange: com.sun.net.httpserver.HttpExchange, payload: ByteArray) {
        val range = exchange.requestHeaders.getFirst("Range")
        if (range != null && range.startsWith("bytes=")) {
            val bounds = range.removePrefix("bytes=").split('-')
            val start = bounds[0].toInt()
            val end = bounds.getOrNull(1)?.toIntOrNull() ?: (payload.size - 1)
            val len = end - start + 1
            exchange.responseHeaders.add("Content-Range", "bytes $start-$end/${payload.size}")
            exchange.sendResponseHeaders(206, len.toLong())
            exchange.responseBody.use { it.write(payload, start, len) }
        } else {
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { it.write(payload) }
        }
    }

    @Test
    fun `isLocalFilePlaybackUrl handles both canonical file triple slash and Java single slash`() {
        assertTrue(isLocalFilePlaybackUrl("file:///data/user/0/pkg/files/offline-mp4/a.mp4"))
        assertTrue(isLocalFilePlaybackUrl("file:/data/user/0/pkg/files/offline-mp4/a.mp4"))
        assertTrue(isLocalFilePlaybackUrl("  FILE:/data/a.mp4"))
        assertFalse(isLocalFilePlaybackUrl("https://cdn.example.com/a.mp4"))
        assertFalse(isLocalFilePlaybackUrl("file:not-a-path"))
    }

    @Test
    fun `getCompletedPlaybackSource returns canonical triple slash file URI`() = runBlocking {
        val dir = Files.createTempDirectory("mp4-dl-uri").toFile()
        val payload = ByteArray(1024) { idx -> (idx % 127).toByte() }
        val server = startRangeServer(payload)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val manager = Mp4DownloadManager(
                baseDir = dir,
                httpClient = OkHttpClient(),
                scope = scope
            )
            val video = sampleGuruVideo("vid-uri")
            val storageKey = MediaStorageKeys.storageKey(GURU_SITE_ID, video.id)
            val key = OfflineDownloadManager.taskKey(storageKey, 0)
            manager.startDownload(
                video = video,
                episodeIndex = 0,
                source = PlaybackSource("http://127.0.0.1:${server.address.port}/video.mp4"),
                threadCount = 1
            )
            withTimeout(10_000L) {
                manager.tasks.first { it[key]?.status == OfflineDownloadStatus.COMPLETED }
            }
            val source = manager.getCompletedPlaybackSource(storageKey, 0)
            assertNotNull(source)
            assertTrue(
                "期望标准 file:/// 前缀，实际为: ${source!!.url}",
                source.url.startsWith("file:///")
            )
            assertTrue(isLocalFilePlaybackUrl(source.url))
        } finally {
            scope.cancel()
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    private fun startClosedRangeServer(payload: ByteArray): HttpServer {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/video.mp4") { exchange ->
            serveByteRange(exchange, payload)
        }
        server.start()
        return server
    }

    private fun sampleGuruVideo(id: String): Video = Video(
        id = id,
        title = "Sample $id",
        category = "test",
        siteId = GURU_SITE_ID,
        sourcePageUrl = "https://www.guru.porn/videos/$id/",
        episodes = listOf(Episode(name = "720p", url = ""))
    )

    private fun startRangeServer(payload: ByteArray): HttpServer {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/video.mp4") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            if (range != null && range.startsWith("bytes=")) {
                val start = range.removePrefix("bytes=").substringBefore('-').toInt()
                val remaining = payload.size - start
                exchange.responseHeaders.add("Content-Range", "bytes $start-${payload.size - 1}/${payload.size}")
                exchange.sendResponseHeaders(206, remaining.toLong())
                exchange.responseBody.use { it.write(payload, start, remaining) }
            } else {
                exchange.sendResponseHeaders(200, payload.size.toLong())
                exchange.responseBody.use { it.write(payload) }
            }
        }
        server.start()
        return server
    }
}
