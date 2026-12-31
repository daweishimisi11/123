package com.av123.video.data.importing

import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.VideoCodeNormalizer
import kotlinx.serialization.Serializable

/** 导入可选片源与版本（按用户勾选及排序顺位命中第 1 个即停） */
@Serializable
enum class ImportSourceOption {
    LTX,
    AV123_UNCENSORED,
    AV123_CENSORED;

    /** 判断某已收藏/已解析视频是否精确属于当前片源与版本槽位 */
    fun matches(video: Video): Boolean {
        val siteId = video.siteId.ifBlank { DEFAULT_SITE_ID }
        return when (this) {
            LTX -> siteId == LTXJAV_SITE_ID
            AV123_UNCENSORED -> siteId == DEFAULT_SITE_ID && isUncensored123(video)
            AV123_CENSORED -> siteId == DEFAULT_SITE_ID && !isUncensored123(video)
        }
    }

    companion object {
        val DEFAULT_ORDER: List<ImportSourceOption> = listOf(
            LTX,
            AV123_UNCENSORED,
            AV123_CENSORED
        )

        internal fun isUncensored123(video: Video): Boolean {
            val label = VideoCodeNormalizer.inferVersionLabel(
                siteId = DEFAULT_SITE_ID,
                slug = video.id,
                code = video.code
            )
            return label == "123无码"
        }
    }
}

/** 常用版本优先级预设（一键填入，仍可在下方勾选与调序） */
enum class ImportPreset(val sources: List<ImportSourceOption>) {
    LTX_FIRST(
        listOf(
            ImportSourceOption.LTX,
            ImportSourceOption.AV123_UNCENSORED,
            ImportSourceOption.AV123_CENSORED
        )
    ),
    AV123_UNCENSORED_FIRST(
        listOf(
            ImportSourceOption.AV123_UNCENSORED,
            ImportSourceOption.LTX,
            ImportSourceOption.AV123_CENSORED
        )
    ),
    AV123_CENSORED_FIRST(
        listOf(
            ImportSourceOption.AV123_CENSORED,
            ImportSourceOption.AV123_UNCENSORED,
            ImportSourceOption.LTX
        )
    ),
    LTX_ONLY(listOf(ImportSourceOption.LTX)),
    AV123_ONLY(
        listOf(
            ImportSourceOption.AV123_UNCENSORED,
            ImportSourceOption.AV123_CENSORED
        )
    )
}

@Serializable
enum class ImportTaskStatus {
    RUNNING,
    PAUSED,
    COMPLETED
}

@Serializable
enum class ImportItemStatus {
    PENDING,
    IMPORTED,
    REPLACED,
    SKIPPED,
    NOT_FOUND,
    FAILED
}

@Serializable
data class FavoriteImportItem(
    val normalizedCode: String,
    val status: ImportItemStatus = ImportItemStatus.PENDING,
    val matchedSiteId: String = "",
    val matchedVideoId: String = "",
    val matchedSource: ImportSourceOption? = null,
    val errorMessage: String = ""
)

@Serializable
data class FavoriteImportTask(
    val taskId: String,
    val groupId: Long,
    val groupName: String,
    val sources: List<ImportSourceOption>,
    val items: List<FavoriteImportItem>,
    val status: ImportTaskStatus = ImportTaskStatus.RUNNING,
    val baseOrderTimestampMs: Long,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val currentCode: String = "",
    val pauseReason: String = "",
    val backoffActive: Boolean = false
) {
    val totalCount: Int get() = items.size
    val importedCount: Int get() = items.count { it.status == ImportItemStatus.IMPORTED }
    val replacedCount: Int get() = items.count { it.status == ImportItemStatus.REPLACED }
    val skippedCount: Int get() = items.count { it.status == ImportItemStatus.SKIPPED }
    val notFoundCount: Int get() = items.count { it.status == ImportItemStatus.NOT_FOUND }
    val failedCount: Int get() = items.count { it.status == ImportItemStatus.FAILED }
    val pendingCount: Int get() = items.count { it.status == ImportItemStatus.PENDING }
    val processedCount: Int get() = totalCount - pendingCount
    val progressFraction: Float
        get() = if (totalCount == 0) 1f else (processedCount.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f)
    val isRunning: Boolean get() = status == ImportTaskStatus.RUNNING
    val isPaused: Boolean get() = status == ImportTaskStatus.PAUSED
    val isCompleted: Boolean get() = status == ImportTaskStatus.COMPLETED
    val canResume: Boolean get() = status == ImportTaskStatus.PAUSED && pendingCount > 0
    val canRetryFailed: Boolean get() = status != ImportTaskStatus.RUNNING && failedCount > 0
    val notFoundCodes: List<String>
        get() = items.filter { it.status == ImportItemStatus.NOT_FOUND }.map { it.normalizedCode }
    val failedCodes: List<String>
        get() = items.filter { it.status == ImportItemStatus.FAILED }.map { it.normalizedCode }
}

/** 文本解析预览结果 */
data class FavoriteImportParseResult(
    val codes: List<String>,
    val duplicateCount: Int,
    val ignoredLines: List<String>
)
