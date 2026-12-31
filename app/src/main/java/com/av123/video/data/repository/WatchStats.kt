package com.av123.video.data.repository

import com.av123.video.data.db.WatchDailyEntity
import com.av123.video.data.model.WatchRecord
import com.av123.video.data.source.extractVideoCategories
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/** 某一天的观看时长（统计页近 7 天柱图单元） */
data class DayWatch(
    val date: LocalDate,
    val playMs: Long
)

/** 分类维度的影片数量 */
data class CategoryStat(
    val category: String,
    val count: Int
)

/**
 * 观看统计快照（全部由纯函数 [buildWatchStats] 计算，无 Android 依赖、可单测）：
 * - [todayMs] 今日播放墙钟时长
 * - [last7DaysMs] 近 7 天（含今天）总时长
 * - [week7] 近 7 天逐日时长，最旧→今天，缺测日期补 0
 * - [totalVideos] 历史累计影片数（观看历史条数）
 * - [finishedVideos] 已看完影片数（进度 ≥ [FINISHED_THRESHOLD]）
 * - [streakDays] 截至今天/昨天的连续观看天数
 * - [activeDays] 有观看时长记录的总天数
 * - [categories] 类别（infoRows「类别」行）出现影片数，按数量降序、名称升序，UI 取前 3
 * - [totalMs] 全部日期累计播放时长
 * - [longestStreak] 历史上最长的连续观看天数
 * - [continueWatching] 已起播但未看完的影片数（0 < 进度 < [FINISHED_THRESHOLD]）
 * - [heatmap] 最近 [HEATMAP_DAYS] 天逐日时长，最旧→今天，缺测补 0
 */
data class WatchStats(
    val todayMs: Long,
    val last7DaysMs: Long,
    val week7: List<DayWatch>,
    val totalVideos: Int,
    val finishedVideos: Int,
    val streakDays: Int,
    val activeDays: Int,
    val categories: List<CategoryStat>,
    val totalMs: Long = 0L,
    val longestStreak: Int = 0,
    val continueWatching: Int = 0,
    val heatmap: List<DayWatch> = emptyList()
) {
    /** 已看完比例 0f..1f（无历史时为 0） */
    val finishedRatio: Float
        get() = if (totalVideos == 0) 0f else finishedVideos.toFloat() / totalVideos
}

/** 是否已有任何观看数据：历史记录或每日时长任一非空（仅有 watch_daily 时不视为空态） */
val WatchStats.hasWatchData: Boolean
    get() = totalVideos > 0 || totalMs > 0L

/** 单个空间的统计原始快照（每日时长行 + 观看历史记录），供跨空间总览聚合。 */
data class WorkspaceStatsSnapshot(
    val workspaceId: String,
    val daily: List<WatchDailyEntity>,
    val records: List<WatchRecord>
)

/**
 * 跨空间统计总览：并行读取各空间快照后合并计算。
 * - 同一日期在多个空间产生的 `watch_daily` 时长按天相加；
 * - 观看历史记录直接拼接（不同空间主键隔离，不会重复）；
 * - 其余指标（连续天数、完成度、分类偏好、热力图）复用 [buildWatchStats] 统一口径。
 */
fun buildCombinedWatchStats(
    snapshots: List<WorkspaceStatsSnapshot>,
    today: LocalDate
): WatchStats {
    if (snapshots.isEmpty()) return buildWatchStats(emptyList(), emptyList(), today)
    val mergedDaily = LinkedHashMap<String, WatchDailyEntity>()
    val mergedRecords = ArrayList<WatchRecord>()
    for (snapshot in snapshots) {
        for (row in snapshot.daily) {
            val existing = mergedDaily[row.day]
            mergedDaily[row.day] = if (existing == null) {
                row
            } else {
                existing.copy(
                    playMs = existing.playMs + row.playMs,
                    updatedAt = maxOf(existing.updatedAt, row.updatedAt)
                )
            }
        }
        mergedRecords += snapshot.records
    }
    return buildWatchStats(mergedDaily.values.toList(), mergedRecords, today)
}

/** 看完判定阈值：保存的播放进度达到时长 90% 视为看完 */
const val FINISHED_THRESHOLD = 0.9f

/** 长期热力图覆盖天数：12 周 */
const val HEATMAP_DAYS = 84

private val DAY_FORMATTER: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

/**
 * 由每日时长聚合行与观看历史快照计算统计结果。
 *
 * 看完统一按「进度 ≥ [FINISHED_THRESHOLD]」判定：播放器 STATE_ENDED 时进度回传
 * 完整时长（而非 0），因此不再需要「0 进度兜底」去区分看完与从未播放，
 * 也不会把「缓冲完但从未起播」误判成已看完。
 *
 * @param today 注入“今天”便于单测；生产传 [LocalDate.now]
 */
fun buildWatchStats(
    daily: List<WatchDailyEntity>,
    records: List<WatchRecord>,
    today: LocalDate
): WatchStats {
    val msByDay = HashMap<LocalDate, Long>()
    for (row in daily) {
        val date = try {
            LocalDate.parse(row.day, DAY_FORMATTER)
        } catch (e: DateTimeParseException) {
            continue
        }
        if (row.playMs > 0L) msByDay[date] = (msByDay[date] ?: 0L) + row.playMs
    }

    val weekStart = today.minusDays(6)
    val week7 = (0..6).map { offset ->
        val date = weekStart.plusDays(offset.toLong())
        DayWatch(date = date, playMs = msByDay[date] ?: 0L)
    }

    val streak = run {
        // 今天尚未观看时连续打卡可以从昨天算起，今天稍后产生时长后自然接上
        var cursor = if ((msByDay[today] ?: 0L) > 0L) today else today.minusDays(1)
        var count = 0
        while ((msByDay[cursor] ?: 0L) > 0L) {
            count++
            cursor = cursor.minusDays(1)
        }
        count
    }

    val finished = records.count { record ->
        record.durationMs > 0L &&
            record.positionMs.toFloat() / record.durationMs >= FINISHED_THRESHOLD
    }

    val categoryCounts = HashMap<String, Int>()
    val categoryDisplayCounts = HashMap<String, MutableMap<String, Int>>()
    for (record in records) {
        for (category in extractVideoCategories(record.video)) {
            val key = category.lowercase(Locale.ROOT)
            categoryCounts[key] = (categoryCounts[key] ?: 0) + 1
            val variants = categoryDisplayCounts.getOrPut(key) { LinkedHashMap() }
            variants[category] = (variants[category] ?: 0) + 1
        }
    }
    val categories = categoryCounts
        .map { (key, count) ->
            val display = categoryDisplayCounts[key]
                ?.maxByOrNull { it.value }
                ?.key
                ?: key
            CategoryStat(display, count)
        }
        .sortedWith(compareByDescending<CategoryStat> { it.count }.thenBy { it.category })

    // 历史最长连续：按有观看时长的日期升序，逐段数连续天数
    val longestStreak = run {
        var longest = 0
        var run = 0
        var previous: LocalDate? = null
        for (day in msByDay.keys.sorted()) {
            run = if (previous != null && day == previous.plusDays(1)) run + 1 else 1
            if (run > longest) longest = run
            previous = day
        }
        longest
    }

    // 已起播但未看完：0 进度且有时长视为播完（ENDED 写 0），不计入
    val continueWatching = records.count { record ->
        record.durationMs > 0L &&
            record.positionMs > 0L &&
            record.positionMs.toFloat() / record.durationMs < FINISHED_THRESHOLD
    }

    val heatmap = (HEATMAP_DAYS - 1 downTo 0).map { offset ->
        val date = today.minusDays(offset.toLong())
        DayWatch(date = date, playMs = msByDay[date] ?: 0L)
    }

    return WatchStats(
        todayMs = msByDay[today] ?: 0L,
        last7DaysMs = week7.sumOf { it.playMs },
        week7 = week7,
        totalVideos = records.size,
        finishedVideos = finished,
        streakDays = streak,
        activeDays = msByDay.size,
        categories = categories,
        totalMs = msByDay.values.sum(),
        longestStreak = longestStreak,
        continueWatching = continueWatching,
        heatmap = heatmap
    )
}
