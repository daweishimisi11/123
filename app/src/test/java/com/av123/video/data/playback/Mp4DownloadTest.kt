package com.av123.video.data.playback

import com.av123.video.data.model.Episode
import com.av123.video.data.model.Video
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
            assertTrue(rangeHeadersSeen.any { it == "bytes=$pausedBytes-" })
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
