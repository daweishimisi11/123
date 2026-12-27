package com.av123.video.data.repository

import com.av123.video.data.db.AppJson
import com.av123.video.data.db.DbTransactionRunner
import com.av123.video.data.db.HistoryDao
import com.av123.video.data.db.HistoryEntity
import com.av123.video.data.db.WatchDailyDao
import com.av123.video.data.db.WatchDailyEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.model.WatchRecord
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.data.source.VideoCodeNormalizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 观看历史仓库：按 `(siteId, videoId)` 复合主键持久化，按观看时间倒序。
 */
class HistoryRepository(
    private val historyDao: HistoryDao,
    private val dailyDao: WatchDailyDao,
    private val externalScope: CoroutineScope,
    private val transactionRunner: DbTransactionRunner = DbTransactionRunner.Direct
) {

    val records: Flow<List<WatchRecord>> =
        historyDao.observeAll().map { entities -> entities.map { it.toRecord() } }

    val recordCount: Flow<Int> =
        historyDao.observeCount().distinctUntilChanged()

    fun observeDayPlayMs(day: String = watchDayKey()): Flow<Long> =
        dailyDao.observeDayPlayMs(day)

    val totalPlayMs: Flow<Long> = dailyDao.observeTotalPlayMs()

    suspend fun addRecord(video: Video, positionMs: Long = 0L, durationMs: Long = 0L) {
        val siteId = video.siteId.trim().ifBlank { DEFAULT_SITE_ID }
        val normalizedVideo = if (video.siteId == siteId) video else video.copy(siteId = siteId)
        transactionRunner.run {
            val existing = historyDao.get(siteId, normalizedVideo.id)
            val persistedVideo = existing?.let {
                CoverUrlPolicy.mergePreferBetterCover(normalizedVideo, it.toRecord().video)
            } ?: normalizedVideo
            historyDao.upsert(
                HistoryEntity(
                    siteId = siteId,
                    videoId = persistedVideo.id,
                    videoJson = persistedVideo.toJson(),
                    positionMs = existing?.positionMs ?: positionMs.coerceAtLeast(0L),
                    durationMs = existing?.durationMs ?: durationMs.coerceAtLeast(0L),
                    watchedAt = System.currentTimeMillis(),
                    episodeIndex = existing?.episodeIndex ?: 0
                )
            )
            trim()
        }
    }

    suspend fun updateProgress(
        video: Video,
        positionMs: Long,
        durationMs: Long,
        episodeIndex: Int = 0
    ) {
        val siteId = video.siteId.trim().ifBlank { DEFAULT_SITE_ID }
        val normalizedVideo = if (video.siteId == siteId) video else video.copy(siteId = siteId)
        transactionRunner.run {
            val existing = historyDao.get(siteId, normalizedVideo.id)
            val persistedVideo = existing?.let {
                CoverUrlPolicy.mergePreferBetterCover(normalizedVideo, it.toRecord().video)
            } ?: normalizedVideo
            // 播放器尚未 READY 或退出兜底路径可能回传 durationMs=0。此时必须保留已有有效时长，
            // 否则首页「继续观看」的 durationMs>0 准入条件会把该条记录直接过滤掉（表现为记录丢失）。
            val effectiveDurationMs = if (durationMs > 0L) durationMs else (existing?.durationMs ?: 0L)
            historyDao.upsert(
                HistoryEntity(
                    siteId = siteId,
                    videoId = persistedVideo.id,
                    videoJson = persistedVideo.toJson(),
                    positionMs = positionMs.coerceAtLeast(0L),
                    durationMs = effectiveDurationMs.coerceAtLeast(0L),
                    // 每次进度写回都代表一次真实观看，刷新观看时间让最新播放的记录排到最前。
                    // 短于 5s 的复播不会走 addRecord，若不在此处更新时间就不会重新排序。
                    watchedAt = System.currentTimeMillis(),
                    episodeIndex = episodeIndex.coerceAtLeast(0)
                )
            )
            trim()
        }
    }

    /** 轻量存在性判断：只查一行，避免为了判断"是否已有历史"把整表读出来再反序列化 */
    suspend fun hasRecord(videoId: String, siteId: String = DEFAULT_SITE_ID): Boolean =
        historyDao.get(siteId.trim().ifBlank { DEFAULT_SITE_ID }, videoId) != null

    suspend fun getSavedProgress(
        videoId: String,
        siteId: String = DEFAULT_SITE_ID
    ): SavedProgress {
        val targetSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        val entity = historyDao.get(targetSite, videoId) ?: return SavedProgress(0L, 0)
        val ended = entity.durationMs > 0L && entity.positionMs >= entity.durationMs
        return SavedProgress(
            positionMs = if (ended) 0L else entity.positionMs,
            episodeIndex = entity.episodeIndex
        )
    }

    suspend fun addPlayTime(day: String, deltaMs: Long) {
        if (deltaMs <= 0L) return
        transactionRunner.run {
            dailyDao.insertIfAbsent(
                WatchDailyEntity(day = day, playMs = 0L, updatedAt = System.currentTimeMillis())
            )
            dailyDao.addPlayTime(day, deltaMs, System.currentTimeMillis())
        }
    }

    fun addPlayTimeAsync(day: String, deltaMs: Long) {
        if (deltaMs <= 0L) return
        externalScope.launch { addPlayTime(day, deltaMs) }
    }

    suspend fun getWatchStatsSnapshot(workspaceId: String = ""): WorkspaceStatsSnapshot =
        WorkspaceStatsSnapshot(
            workspaceId = workspaceId,
            daily = dailyDao.all(),
            records = historyDao.getAll().map { it.toRecord() }
        )

    suspend fun getWatchStats(today: LocalDate = LocalDate.now()): WatchStats {
        val snapshot = getWatchStatsSnapshot()
        return buildWatchStats(snapshot.daily, snapshot.records, today)
    }

    suspend fun getAllRecords(): List<WatchRecord> =
        historyDao.getAll().map { it.toRecord() }

    suspend fun delete(videoId: String, siteId: String = DEFAULT_SITE_ID) {
        historyDao.delete(siteId.trim().ifBlank { DEFAULT_SITE_ID }, videoId)
    }

    suspend fun delete(videoIds: Collection<String>, siteId: String = DEFAULT_SITE_ID) {
        if (videoIds.isNotEmpty()) {
            historyDao.delete(siteId.trim().ifBlank { DEFAULT_SITE_ID }, videoIds)
        }
    }

    suspend fun deleteKeys(keys: Collection<Pair<String, String>>) {
        if (keys.isNotEmpty()) {
            historyDao.deleteKeys(keys.map { it.first.ifBlank { DEFAULT_SITE_ID } to it.second })
        }
    }

    suspend fun restoreRecord(record: WatchRecord) {
        val siteId = record.video.siteId.trim().ifBlank { DEFAULT_SITE_ID }
        val normalizedVideo = if (record.video.siteId == siteId) record.video else record.video.copy(siteId = siteId)
        historyDao.upsert(
            HistoryEntity(
                siteId = siteId,
                videoId = normalizedVideo.id,
                videoJson = normalizedVideo.toJson(),
                positionMs = record.positionMs,
                durationMs = record.durationMs,
                watchedAt = record.watchedAt,
                episodeIndex = record.episodeIndex
            )
        )
    }

    suspend fun clear() {
        historyDao.clear()
    }

    private suspend fun trim() {
        val count = historyDao.count()
        if (count > MAX_RECORDS) {
            val staleKeys = historyDao.oldest(count - MAX_RECORDS).map { it.siteId to it.videoId }
            historyDao.deleteKeys(staleKeys)
        }
    }

    private companion object {
        const val MAX_RECORDS = 500
    }
}

data class SavedProgress(
    val positionMs: Long,
    val episodeIndex: Int
)

internal fun HistoryEntity.toRecord(): WatchRecord {
    val decoded = runCatching {
        AppJson.decodeFromString(Video.serializer(), videoJson)
    }.getOrNull() ?: Video(id = videoId, title = videoId, category = "", siteId = siteId)
    val withSite = if (decoded.siteId.isBlank()) decoded.copy(siteId = siteId) else decoded
    val resolvedVideo = VideoCodeNormalizer.normalizeVideoPresentation(withSite)
    return WatchRecord(
        video = resolvedVideo,
        positionMs = positionMs,
        durationMs = durationMs,
        watchedAt = watchedAt,
        episodeIndex = episodeIndex
    )
}

internal fun Video.toJson(): String =
    AppJson.encodeToString(Video.serializer(), this)

fun watchDayKey(date: LocalDate = LocalDate.now()): String =
    date.format(DateTimeFormatter.ISO_LOCAL_DATE)
