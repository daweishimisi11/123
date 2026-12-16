package com.av123.video.data.playback

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * R21b 回归：MediaCache 待删分片桶在 queue / cancel / onPlayerReleased 并发交错时
 * 不得丢失 key，也不得残留空桶。
 */
class MediaCachePendingBucketConcurrencyTest {

    private val videoIdPrefix = "r21b-concurrency-"
    private val usedVideoIds = ArrayList<String>()
    private val executor = Executors.newFixedThreadPool(4)

    @After
    fun tearDown() {
        executor.shutdownNow()
        executor.awaitTermination(5, TimeUnit.SECONDS)
        // 清理测试自身使用的 videoId，避免污染其他测试（appContextRef 为空，释放不会触发 IO 清理）
        for (videoId in usedVideoIds) {
            repeat(4) { MediaCache.onPlayerReleased(videoId) }
            MediaCache.cancelPendingAutoCleanup(videoId, null)
        }
    }

    private fun newVideoId(suffix: String): String =
        "$videoIdPrefix$suffix".also { usedVideoIds.add(it) }

    /**
     * 先放入 seed key 使桶存在，再并发执行「queue 新 key」与「cancel seed key」。
     * 正确实现下，无论两者先后，新 key 都必须保留在待删集合中；
     * 旧实现中若 cancel 在 getOrPut 与 synchronized(bucket) 之间摘除桶，新 key 会落入孤立桶而丢失。
     */
    @Test
    fun `concurrent queue and cancel on offline unpin bucket never loses keys`() {
        val videoId = newVideoId("offline-cancel")
        val rounds = 8_000
        repeat(rounds) { round ->
            val seedKey = "$videoId#$round-seed"
            val queuedKey = "$videoId#$round-queued"
            MediaCache.queuePendingOfflineUnpin(videoId, listOf(seedKey))

            val start = CountDownLatch(1)
            val queueDone = CountDownLatch(1)
            val cancelDone = CountDownLatch(1)
            val queueTask = executor.submit {
                start.await()
                try {
                    MediaCache.queuePendingOfflineUnpin(videoId, listOf(queuedKey))
                } finally {
                    queueDone.countDown()
                }
            }
            val cancelTask = executor.submit {
                start.await()
                try {
                    MediaCache.cancelPendingOfflineUnpin(videoId, listOf(seedKey))
                } finally {
                    cancelDone.countDown()
                }
            }
            start.countDown()
            assertTrue(queueDone.await(5, TimeUnit.SECONDS))
            assertTrue(cancelDone.await(5, TimeUnit.SECONDS))
            queueTask.get(5, TimeUnit.SECONDS)
            cancelTask.get(5, TimeUnit.SECONDS)

            val pending = MediaCache.pendingUnpinsFor(videoId)
            assertTrue(
                "round $round lost queued key $queuedKey, pending=$pending",
                queuedKey in pending
            )
            assertFalse("seed key should be cancelled at round $round", seedKey in pending)

            MediaCache.cancelPendingOfflineUnpin(videoId, listOf(queuedKey))
        }
        assertEquals(0, MediaCache.pendingOfflineUnpinBucketCountForTest(videoIdPrefix))
        assertEquals(0, MediaCache.pendingOfflineUnpinEmptyBucketCountForTest(videoIdPrefix))
    }

    @Test
    fun `concurrent queue and cancel on auto cleanup bucket never loses keys`() {
        val videoId = newVideoId("auto-cancel")
        val rounds = 8_000
        repeat(rounds) { round ->
            val seedKey = "$videoId#$round-seed"
            val queuedKey = "$videoId#$round-queued"
            MediaCache.queuePendingAutoCleanup(videoId, listOf(seedKey))

            val start = CountDownLatch(1)
            val queueDone = CountDownLatch(1)
            val cancelDone = CountDownLatch(1)
            val queueTask = executor.submit {
                start.await()
                try {
                    MediaCache.queuePendingAutoCleanup(videoId, listOf(queuedKey))
                } finally {
                    queueDone.countDown()
                }
            }
            val cancelTask = executor.submit {
                start.await()
                try {
                    MediaCache.cancelPendingAutoCleanup(videoId, listOf(seedKey))
                } finally {
                    cancelDone.countDown()
                }
            }
            start.countDown()
            assertTrue(queueDone.await(5, TimeUnit.SECONDS))
            assertTrue(cancelDone.await(5, TimeUnit.SECONDS))
            queueTask.get(5, TimeUnit.SECONDS)
            cancelTask.get(5, TimeUnit.SECONDS)

            val pending = MediaCache.pendingAutoCleanupKeysForTest(videoId)
            assertTrue(
                "round $round lost queued key $queuedKey, pending=$pending",
                queuedKey in pending
            )
            assertFalse("seed key should be cancelled at round $round", seedKey in pending)

            MediaCache.cancelPendingAutoCleanup(videoId, listOf(queuedKey))
        }
        assertEquals(0, MediaCache.pendingAutoCleanupBucketCountForTest(videoIdPrefix))
        assertEquals(0, MediaCache.pendingAutoCleanupEmptyBucketCountForTest(videoIdPrefix))
    }

    @Test
    fun `concurrent queue and player release keeps all keys accounted for`() {
        val videoId = newVideoId("release-race")
        val rounds = 4_000
        repeat(rounds) { round ->
            MediaCache.onPlayerCreated(videoId)
            val seedKey = "$videoId#$round-seed"
            val queuedKey = "$videoId#$round-queued"
            MediaCache.queuePendingOfflineUnpin(videoId, listOf(seedKey))

            val start = CountDownLatch(1)
            val queueDone = CountDownLatch(1)
            val releaseDone = CountDownLatch(1)
            val queueTask = executor.submit {
                start.await()
                try {
                    MediaCache.queuePendingOfflineUnpin(videoId, listOf(queuedKey))
                } finally {
                    queueDone.countDown()
                }
            }
            val releaseTask = executor.submit {
                start.await()
                try {
                    MediaCache.onPlayerReleased(videoId)
                } finally {
                    releaseDone.countDown()
                }
            }
            start.countDown()
            assertTrue(queueDone.await(5, TimeUnit.SECONDS))
            assertTrue(releaseDone.await(5, TimeUnit.SECONDS))
            queueTask.get(5, TimeUnit.SECONDS)
            releaseTask.get(5, TimeUnit.SECONDS)

            // 释放后可能已清理，也可能在释放后重新入队；但若仍待删则必须是完整的一批，
            // 且不得因桶被摘除而丢失本次 queue 的 key（下一次循环或最终批次会验证）。
            if (MediaCache.isVideoPlaybackActive(videoId)) {
                MediaCache.onPlayerReleased(videoId)
            }
            val pending = MediaCache.pendingUnpinsFor(videoId)
            if (pending.isNotEmpty()) {
                assertTrue(
                    "round $round partially lost keys, pending=$pending",
                    pending.containsAll(setOf(seedKey, queuedKey)) || pending.contains(queuedKey)
                )
            }
            MediaCache.cancelPendingOfflineUnpin(videoId, listOf(seedKey, queuedKey))
        }

        // 并发交错结束后再 queue 一批 key 且不再 remove：必须全部可查询到
        val finalKeys = (0 until 32).map { "$videoId#final-$it" }
        MediaCache.queuePendingOfflineUnpin(videoId, finalKeys)
        assertEquals(finalKeys.toSet(), MediaCache.pendingUnpinsFor(videoId))
        assertEquals(1, MediaCache.pendingOfflineUnpinBucketCountForTest(videoId))

        // 释放后整桶被取走，不残留空桶
        MediaCache.onPlayerReleased(videoId)
        assertTrue(MediaCache.pendingUnpinsFor(videoId).isEmpty())
        assertEquals(0, MediaCache.pendingOfflineUnpinBucketCountForTest(videoId))
        assertEquals(0, MediaCache.pendingOfflineUnpinEmptyBucketCountForTest(videoIdPrefix))
    }

    @Test
    fun `player release only drains pending keys when active count reaches zero`() {
        val videoId = newVideoId("release-count")
        val offlineKey = "$videoId#0:/seg0.ts"
        val autoKey = "$videoId#0:/auto-seg0.ts"
        MediaCache.onPlayerCreated(videoId)
        MediaCache.onPlayerCreated(videoId)
        try {
            MediaCache.queuePendingOfflineUnpin(videoId, listOf(offlineKey))
            MediaCache.queuePendingAutoCleanup(videoId, listOf(autoKey))

            MediaCache.onPlayerReleased(videoId)
            assertTrue(MediaCache.isVideoPlaybackActive(videoId))
            assertEquals(setOf(offlineKey), MediaCache.pendingUnpinsFor(videoId))
            assertEquals(setOf(autoKey), MediaCache.pendingAutoCleanupKeysForTest(videoId))

            MediaCache.onPlayerReleased(videoId)
        } finally {
            // 确保异常路径下活跃计数归零
            if (MediaCache.isVideoPlaybackActive(videoId)) {
                MediaCache.onPlayerReleased(videoId)
            }
        }
        assertFalse(MediaCache.isVideoPlaybackActive(videoId))
        assertTrue(MediaCache.pendingUnpinsFor(videoId).isEmpty())
        assertTrue(MediaCache.pendingAutoCleanupKeysForTest(videoId).isEmpty())
        assertEquals(0, MediaCache.pendingOfflineUnpinBucketCountForTest(videoId))
        assertEquals(0, MediaCache.pendingAutoCleanupBucketCountForTest(videoId))
    }

    @Test
    fun `cancel auto cleanup with null keys clears all and empty keys is no-op`() {
        val videoId = newVideoId("auto-clear")
        val keys = listOf("$videoId#0:/a.ts", "$videoId#0:/b.ts")
        MediaCache.queuePendingAutoCleanup(videoId, keys)

        MediaCache.cancelPendingAutoCleanup(videoId, emptyList())
        assertEquals(keys.toSet(), MediaCache.pendingAutoCleanupKeysForTest(videoId))

        MediaCache.cancelPendingAutoCleanup(videoId, null)
        assertTrue(MediaCache.pendingAutoCleanupKeysForTest(videoId).isEmpty())
        assertEquals(0, MediaCache.pendingAutoCleanupBucketCountForTest(videoId))
    }

    @Test
    fun `concurrent mark and clear manual download generation never loses active token`() {
        val videoId = newVideoId("manual-dl-gen")
        val rounds = 8_000
        repeat(rounds) { round ->
            val oldToken = round * 2L + 1L
            val newToken = round * 2L + 2L
            MediaCache.markManualDownloadActive(videoId, 0, oldToken)

            val start = CountDownLatch(1)
            val markDone = CountDownLatch(1)
            val clearDone = CountDownLatch(1)
            val markTask = executor.submit {
                start.await()
                try {
                    MediaCache.markManualDownloadActive(videoId, 0, newToken)
                } finally {
                    markDone.countDown()
                }
            }
            val clearTask = executor.submit {
                start.await()
                try {
                    MediaCache.clearManualDownloadActive(videoId, 0, oldToken)
                } finally {
                    clearDone.countDown()
                }
            }
            start.countDown()
            assertTrue(markDone.await(5, TimeUnit.SECONDS))
            assertTrue(clearDone.await(5, TimeUnit.SECONDS))
            markTask.get(5, TimeUnit.SECONDS)
            clearTask.get(5, TimeUnit.SECONDS)

            assertTrue(
                "round $round lost active download token $newToken",
                MediaCache.isManualDownloadActive(videoId, 0)
            )
            MediaCache.clearManualDownloadActive(videoId, 0, newToken)
            assertFalse(MediaCache.isManualDownloadActive(videoId, 0))
        }
    }
}
