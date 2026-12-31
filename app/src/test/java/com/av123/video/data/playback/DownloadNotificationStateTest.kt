package com.av123.video.data.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadNotificationStateTest {

    private fun hlsTask(
        key: String,
        status: OfflineDownloadStatus,
        completedSegments: Int = 0,
        totalSegments: Int = 0
    ) = OfflineDownloadTask(
        taskKey = key,
        videoId = key,
        episodeIndex = 0,
        title = "敏感标题不应影响通知汇总",
        mode = OfflineDownloadMode.FULL_EPISODE,
        completedSegments = completedSegments,
        totalSegments = totalSegments,
        status = status,
        isByteProgress = false
    )

    private fun mp4Task(
        key: String,
        status: OfflineDownloadStatus,
        bytesDownloaded: Long = 0L,
        totalBytes: Long = 0L
    ) = OfflineDownloadTask(
        taskKey = key,
        videoId = key,
        episodeIndex = 0,
        title = "敏感 MP4 标题",
        mode = OfflineDownloadMode.FULL_EPISODE,
        bytesDownloaded = bytesDownloaded,
        totalBytes = totalBytes,
        status = status,
        isByteProgress = true
    )

    @Test
    fun `无活跃任务时返回 null`() {
        val hls = mapOf(
            "a#0" to hlsTask("a#0", OfflineDownloadStatus.PAUSED, 5, 10),
            "b#0" to hlsTask("b#0", OfflineDownloadStatus.COMPLETED, 10, 10)
        )
        val mp4 = mapOf(
            "c#0" to mp4Task("c#0", OfflineDownloadStatus.FAILED, 100L, 1000L)
        )
        assertNull(summarizeActiveDownloads(hls, mp4))
    }

    @Test
    fun `活跃任务总量均未知时返回不确定进度`() {
        val summary = summarizeActiveDownloads(
            hlsTasks = mapOf("a#0" to hlsTask("a#0", OfflineDownloadStatus.DOWNLOADING, 0, 0)),
            mp4Tasks = mapOf("b#0" to mp4Task("b#0", OfflineDownloadStatus.DOWNLOADING, 0L, -1L))
        )
        assertEquals(DownloadNotificationSummary(activeCount = 2, progressPercent = null), summary)
    }

    @Test
    fun `纯 MP4 活跃任务按字节加权计算总进度`() {
        val summary = summarizeActiveDownloads(
            hlsTasks = emptyMap(),
            mp4Tasks = mapOf(
                "a#0" to mp4Task("a#0", OfflineDownloadStatus.DOWNLOADING, 100L, 100L),
                "b#0" to mp4Task("b#0", OfflineDownloadStatus.DOWNLOADING, 0L, 300L),
                "c#0" to mp4Task("c#0", OfflineDownloadStatus.PAUSED, 500L, 500L)
            )
        )
        assertEquals(DownloadNotificationSummary(activeCount = 2, progressPercent = 25), summary)
    }

    @Test
    fun `混合 HLS 与 MP4 任务按任务等权平均`() {
        val summary = summarizeActiveDownloads(
            hlsTasks = mapOf(
                "a#0" to hlsTask("a#0", OfflineDownloadStatus.DOWNLOADING, 5, 10)
            ),
            mp4Tasks = mapOf(
                "b#0" to mp4Task("b#0", OfflineDownloadStatus.DOWNLOADING, 300L, 1000L)
            )
        )
        assertEquals(DownloadNotificationSummary(activeCount = 2, progressPercent = 40), summary)
    }

    @Test
    fun `同 key 时 MP4 任务覆盖 HLS 状态`() {
        val summary = summarizeActiveDownloads(
            hlsTasks = mapOf("x#0" to hlsTask("x#0", OfflineDownloadStatus.DOWNLOADING, 1, 10)),
            mp4Tasks = mapOf("x#0" to mp4Task("x#0", OfflineDownloadStatus.PAUSED, 50L, 100L))
        )
        assertNull(summary)
    }

    @Test
    fun `通知刷新节流在任务数变化时立即放行`() {
        val prev = DownloadNotificationSummary(activeCount = 1, progressPercent = 50)
        val sameCount = DownloadNotificationSummary(activeCount = 1, progressPercent = 51)
        val diffCount = DownloadNotificationSummary(activeCount = 2, progressPercent = 25)

        assertFalse(
            shouldEmitDownloadNotificationUpdate(
                previous = prev,
                current = sameCount,
                lastEmitAtMs = 1_000L,
                nowMs = 1_500L,
                minIntervalMs = 1_000L
            )
        )
        assertTrue(
            shouldEmitDownloadNotificationUpdate(
                previous = prev,
                current = sameCount,
                lastEmitAtMs = 1_000L,
                nowMs = 2_000L,
                minIntervalMs = 1_000L
            )
        )
        assertTrue(
            shouldEmitDownloadNotificationUpdate(
                previous = prev,
                current = diffCount,
                lastEmitAtMs = 1_000L,
                nowMs = 1_100L,
                minIntervalMs = 1_000L
            )
        )
        assertFalse(
            shouldEmitDownloadNotificationUpdate(
                previous = prev,
                current = prev,
                lastEmitAtMs = 1_000L,
                nowMs = 5_000L,
                minIntervalMs = 1_000L
            )
        )
    }
}
