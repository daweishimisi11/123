package com.av123.video.data.prefs

import android.content.Context
import com.av123.video.BuildConfig
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.av123.video.data.db.AppJson
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Episode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

private val Context.settingsDataStore by preferencesDataStore(name = "app_settings")

/** 支持在设置中勾选的倍速候选列表（升序） */
val AVAILABLE_PLAYBACK_SPEEDS: List<Float> =
    listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)

/** 默认展示的倍速选项 */
val DEFAULT_PLAYBACK_SPEEDS: List<Float> =
    listOf(0.5f, 1f, 1.25f, 1.5f, 2f, 3f)

/** 格式化倍速数值（2.0 -> "2"，1.25 -> "1.25"） */
fun formatPlaybackSpeed(speed: Float): String =
    if (speed % 1f == 0f) speed.toInt().toString() else speed.toString()

/** 从存储字符串反序列化倍速选项；非法或空值时回退到默认集合 */
fun parsePlaybackSpeedOptions(raw: String?): List<Float> {
    if (raw.isNullOrBlank()) return DEFAULT_PLAYBACK_SPEEDS
    val parsed = raw.split(',')
        .mapNotNull { token ->
            val value = token.trim().toFloatOrNull() ?: return@mapNotNull null
            AVAILABLE_PLAYBACK_SPEEDS.firstOrNull { abs(it - value) < 0.001f }
        }
        .distinct()
        .sorted()
    return parsed.ifEmpty { DEFAULT_PLAYBACK_SPEEDS }
}

/** 将已选倍速选项规范化并序列化为逗号分隔字符串 */
fun serializePlaybackSpeedOptions(speeds: List<Float>): String {
    val normalized = speeds
        .mapNotNull { value ->
            AVAILABLE_PLAYBACK_SPEEDS.firstOrNull { abs(it - value) < 0.001f }
        }
        .distinct()
        .sorted()
        .ifEmpty { DEFAULT_PLAYBACK_SPEEDS }
    return normalized.joinToString(",") { formatPlaybackSpeed(it) }
}

/** 切换某个倍速选项的显示状态；至少保留 1 个选项，避免倍速菜单为空 */
fun togglePlaybackSpeedOption(current: List<Float>, target: Float): List<Float> {
    val canonical = AVAILABLE_PLAYBACK_SPEEDS.firstOrNull { abs(it - target) < 0.001f }
        ?: return current
    val normalizedCurrent = AVAILABLE_PLAYBACK_SPEEDS.filter { candidate ->
        current.any { abs(it - candidate) < 0.001f }
    }
    val exists = normalizedCurrent.any { abs(it - canonical) < 0.001f }
    if (exists) {
        if (normalizedCurrent.size <= 1) return normalizedCurrent
        return normalizedCurrent.filterNot { abs(it - canonical) < 0.001f }
    }
    return (normalizedCurrent + canonical).distinct().sorted()
}

/** 深色模式偏好 */
enum class DarkMode { SYSTEM, LIGHT, DARK }

/** 液态玻璃光学效果档位 */
enum class LiquidGlassMode { NONE, STANDARD, ULTRA }

/** 一级 Tab 切换动画模式 */
enum class TabAnimationMode { FADE, SLIDE }

/** 解析液态玻璃档位；空值、大小写差异或未知字符串均回退至默认 [LiquidGlassMode.ULTRA] */
internal fun parseLiquidGlassMode(raw: String?): LiquidGlassMode {
    val normalized = raw?.trim()?.uppercase(Locale.ROOT) ?: return LiquidGlassMode.ULTRA
    return LiquidGlassMode.entries.firstOrNull { it.name == normalized } ?: LiquidGlassMode.ULTRA
}

/** 解析一级 Tab 动画模式；空值、大小写差异或未知字符串均回退至默认 [TabAnimationMode.SLIDE] */
internal fun parseTabAnimationMode(raw: String?): TabAnimationMode {
    val normalized = raw?.trim()?.uppercase(Locale.ROOT) ?: return TabAnimationMode.SLIDE
    return TabAnimationMode.entries.firstOrNull { it.name == normalized } ?: TabAnimationMode.SLIDE
}

/** 视频条目布局：双列网格 / 单列一行一条 */
enum class VideoLayout { GRID, LIST }

/** 「我的关注」二级页视频卡片布局：单列横卡 / 单列大图卡片 */
enum class FollowedCardLayout { COMPACT_ROW, LARGE_CARD }

/** 「我的关注」各筛选视图独立的优先显示站源偏好 */
enum class FollowedSitePreference {
    FOLLOW_CURRENT,
    PREFER_123,
    PREFER_LTX
}

/** 「我的关注」二级列表未显式设置时的默认站源：优先 LTX，仅手动切换才会改为 123 / 跟随当前站 */
val DEFAULT_FOLLOWED_SITE_PREFERENCE: FollowedSitePreference = FollowedSitePreference.PREFER_LTX

private val FollowedSitePrefsSerializer = MapSerializer(String.serializer(), String.serializer())

fun parseFollowedViewSitePreferences(raw: String?): Map<String, FollowedSitePreference> {
    if (raw.isNullOrBlank()) return emptyMap()
    val decoded = runCatching {
        AppJson.decodeFromString(FollowedSitePrefsSerializer, raw)
    }.getOrNull() ?: return emptyMap()
    return buildMap {
        decoded.forEach { (key, value) ->
            val cleanKey = key.trim()
            if (cleanKey.isBlank()) return@forEach
            val pref = runCatching { FollowedSitePreference.valueOf(value) }.getOrNull() ?: return@forEach
            if (pref != DEFAULT_FOLLOWED_SITE_PREFERENCE) {
                put(cleanKey, pref)
            }
        }
    }
}

fun serializeFollowedViewSitePreferences(prefs: Map<String, FollowedSitePreference>): String {
    val cleaned = buildMap {
        prefs.forEach { (key, pref) ->
            val cleanKey = key.trim()
            if (cleanKey.isNotBlank() && pref != DEFAULT_FOLLOWED_SITE_PREFERENCE) {
                put(cleanKey, pref.name)
            }
        }
    }
    return if (cleaned.isEmpty()) "" else AppJson.encodeToString(FollowedSitePrefsSerializer, cleaned)
}

/** 应用锁离开后多久重新验证 */
enum class AppLockTimeout(val millis: Long) {
    IMMEDIATE(0L),
    THIRTY_SECONDS(30_000L),
    ONE_MINUTE(60_000L),
    FIVE_MINUTES(300_000L)
}

/** 播放器横向滑动手势快进/快退灵敏度（划满全屏对应的微调跨度，秒） */
enum class SeekGestureSensitivity(val fullSwipeSeconds: Int) {
    FINE(60),
    STANDARD(90),
    FAST(180)
}

/**
 * 视频播放缓冲大小档位（ExoPlayer 向前预缓冲时长阈值）：
 * - [SMALL] 15 秒（省流）：min 10s / max 15s，起播 1.5s / 重缓冲恢复 3s
 * - [STANDARD] 30 秒（适中）：min 20s / max 30s，起播 2s / 重缓冲恢复 4s
 * - [LARGE] 60 秒（畅享）：min 40s / max 60s，起播 2.5s / 重缓冲恢复 5s
 * - [ULTRA] 120 秒（超大）：min 60s / max 120s，起播 2.5s / 重缓冲恢复 5s
 */
enum class VideoBufferSize(
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val bufferForPlaybackMs: Int,
    val bufferForPlaybackAfterRebufferMs: Int
) {
    SMALL(
        minBufferMs = 10_000,
        maxBufferMs = 15_000,
        bufferForPlaybackMs = 1_500,
        bufferForPlaybackAfterRebufferMs = 3_000
    ),
    STANDARD(
        minBufferMs = 20_000,
        maxBufferMs = 30_000,
        bufferForPlaybackMs = 2_000,
        bufferForPlaybackAfterRebufferMs = 4_000
    ),
    LARGE(
        minBufferMs = 40_000,
        maxBufferMs = 60_000,
        bufferForPlaybackMs = 2_500,
        bufferForPlaybackAfterRebufferMs = 5_000
    ),
    ULTRA(
        minBufferMs = 60_000,
        maxBufferMs = 120_000,
        bufferForPlaybackMs = 2_500,
        bufferForPlaybackAfterRebufferMs = 5_000
    );

    val maxSeconds: Int get() = maxBufferMs / 1_000

    companion object {
        val DEFAULT_WIFI = LARGE
        val DEFAULT_CELLULAR = SMALL
    }
}

/**
 * 内存回退缓冲时长（ExoPlayer Back Buffer）：
 * 保留已播位置之前的解封装样本帧，进度条往回拖或短距 A-B 循环时直接命中内存。
 */
enum class VideoBackBufferSize(val durationMs: Int) {
    OFF(0),
    FIFTEEN_SECONDS(15_000),
    THIRTY_SECONDS(30_000),
    SIXTY_SECONDS(60_000),
    ONE_TWENTY_SECONDS(120_000),
    ONE_EIGHTY_SECONDS(180_000);

    val seconds: Int get() = durationMs / 1_000

    companion object {
        val DEFAULT = THIRTY_SECONDS
    }
}

const val BYTES_PER_MB: Long = 1024L * 1024L
const val BYTES_PER_GB: Long = 1024L * 1024L * 1024L

/** 媒体分片（视频自动缓存）上限快捷档位（GB）及上下限 */
val MEDIA_CACHE_LIMIT_PRESETS_GB: List<Double> = listOf(0.5, 1.0, 2.0, 4.0)
const val MIN_MEDIA_CACHE_GB: Double = 0.1
const val MAX_MEDIA_CACHE_GB: Double = 64.0
const val DEFAULT_MEDIA_CACHE_GB: Double = 1.0
val MIN_MEDIA_CACHE_BYTES: Long = gbToBytes(MIN_MEDIA_CACHE_GB)
val MAX_MEDIA_CACHE_BYTES: Long = gbToBytes(MAX_MEDIA_CACHE_GB)
val DEFAULT_MEDIA_CACHE_BYTES: Long = gbToBytes(DEFAULT_MEDIA_CACHE_GB)
val MEDIA_CACHE_LIMIT_PRESETS_BYTES: List<Long> = MEDIA_CACHE_LIMIT_PRESETS_GB.map(::gbToBytes)

/** 图片缓存（封面与头像）上限快捷档位（MB）及上下限 */
val IMAGE_CACHE_LIMIT_PRESETS_MB: List<Int> = listOf(100, 256, 512)
const val MIN_IMAGE_CACHE_MB: Int = 32
const val MAX_IMAGE_CACHE_MB: Int = 4096
const val DEFAULT_IMAGE_CACHE_MB: Int = 256
val DEFAULT_IMAGE_CACHE_BYTES: Long = DEFAULT_IMAGE_CACHE_MB * BYTES_PER_MB

/** 页面缓存（首页/列表/详情 JSON）最多保留条数快捷档位及上下限 */
val PAGE_CACHE_LIMIT_PRESETS: List<Int> = listOf(100, 300, 500)
const val MIN_PAGE_CACHE_ENTRIES: Int = 20
const val MAX_PAGE_CACHE_ENTRIES: Int = 5000
const val DEFAULT_PAGE_CACHE_ENTRIES: Int = 300

/** 进度条女优头像圆点直径范围与默认值（dp，全屏基准；竖屏按 9/16 向上取整） */
const val MIN_PROGRESS_BAR_ACTRESS_AVATAR_DP: Int = 16
const val MAX_PROGRESS_BAR_ACTRESS_AVATAR_DP: Int = 42
const val DEFAULT_PROGRESS_BAR_ACTRESS_AVATAR_DP: Int = 22

/** 进度条女优头像白边描边档位（dp）与默认值（极细 0.5dp） */
val PROGRESS_BAR_AVATAR_BORDER_OPTIONS_DP: List<Float> = listOf(0f, 0.5f, 1f, 1.5f, 2f)
const val DEFAULT_PROGRESS_BAR_AVATAR_BORDER_DP: Float = 0.5f

fun clampProgressBarActressAvatarSizeDp(dp: Int): Int =
    dp.coerceIn(MIN_PROGRESS_BAR_ACTRESS_AVATAR_DP, MAX_PROGRESS_BAR_ACTRESS_AVATAR_DP)

fun normalizeProgressBarAvatarBorderDp(dp: Float): Float =
    if (!dp.isFinite()) {
        DEFAULT_PROGRESS_BAR_AVATAR_BORDER_DP
    } else {
        PROGRESS_BAR_AVATAR_BORDER_OPTIONS_DP.minByOrNull { abs(it - dp) }
            ?: DEFAULT_PROGRESS_BAR_AVATAR_BORDER_DP
    }

sealed interface CacheLimitParseResult<out T> {
    data class Valid<T>(val value: T) : CacheLimitParseResult<T>
    data object InvalidFormat : CacheLimitParseResult<Nothing>
    data object OutOfRange : CacheLimitParseResult<Nothing>
}

fun gbToBytes(gb: Double): Long = (gb * BYTES_PER_GB).roundToLong()

fun bytesToGb(bytes: Long): Double = bytes.toDouble() / BYTES_PER_GB

fun clampMediaCacheLimitBytes(bytes: Long): Long =
    bytes.coerceIn(MIN_MEDIA_CACHE_BYTES, MAX_MEDIA_CACHE_BYTES)

fun clampImageCacheLimitMb(mb: Int): Int =
    mb.coerceIn(MIN_IMAGE_CACHE_MB, MAX_IMAGE_CACHE_MB)

fun imageMbToBytes(mb: Int): Long =
    clampImageCacheLimitMb(mb).toLong() * BYTES_PER_MB

fun clampPageCacheMaxEntries(entries: Int): Int =
    entries.coerceIn(MIN_PAGE_CACHE_ENTRIES, MAX_PAGE_CACHE_ENTRIES)

fun formatMediaCacheInputGb(bytes: Long): String {
    val raw = String.format(Locale.ROOT, "%.2f", bytesToGb(bytes))
    return if ('.' in raw) raw.trimEnd('0').trimEnd('.') else raw
}

fun formatMediaCacheLimitGb(bytes: Long): String = "${formatMediaCacheInputGb(bytes)} GB"

fun formatImageCacheLimitMb(mb: Int): String = "$mb MB"

fun parseMediaCacheLimitGbInput(raw: String): CacheLimitParseResult<Long> {
    val gb = raw.trim().toDoubleOrNull()?.takeIf { it.isFinite() }
        ?: return CacheLimitParseResult.InvalidFormat
    if (gb < MIN_MEDIA_CACHE_GB || gb > MAX_MEDIA_CACHE_GB) {
        return CacheLimitParseResult.OutOfRange
    }
    return CacheLimitParseResult.Valid(clampMediaCacheLimitBytes(gbToBytes(gb)))
}

fun parseImageCacheLimitMbInput(raw: String): CacheLimitParseResult<Int> {
    val mb = raw.trim().toIntOrNull() ?: return CacheLimitParseResult.InvalidFormat
    if (mb < MIN_IMAGE_CACHE_MB || mb > MAX_IMAGE_CACHE_MB) {
        return CacheLimitParseResult.OutOfRange
    }
    return CacheLimitParseResult.Valid(mb)
}

fun parsePageCacheEntriesInput(raw: String): CacheLimitParseResult<Int> {
    val count = raw.trim().toIntOrNull() ?: return CacheLimitParseResult.InvalidFormat
    if (count < MIN_PAGE_CACHE_ENTRIES || count > MAX_PAGE_CACHE_ENTRIES) {
        return CacheLimitParseResult.OutOfRange
    }
    return CacheLimitParseResult.Valid(count)
}

internal fun resolveLegacyMediaLimitBytes(legacyPresetName: String?): Long? {
    val bytes = when (legacyPresetName) {
        "MB_512" -> 512L * BYTES_PER_MB
        "GB_1" -> 1L * BYTES_PER_GB
        "GB_2" -> 2L * BYTES_PER_GB
        "GB_4" -> 4L * BYTES_PER_GB
        "GB_8" -> 8L * BYTES_PER_GB
        else -> null
    }
    return bytes?.let(::clampMediaCacheLimitBytes)
}

/** 阻止截屏默认值：release 默认开启；debug 与 benchmark 包默认关闭，便于真机调试、截图与性能采样 */
internal val DEFAULT_SECURE_SCREEN_ENABLED: Boolean =
    !BuildConfig.DEBUG && !BuildConfig.BENCHMARK_BUILD

/** 应用锁默认值：debug 与 release 均默认关闭 */
internal const val DEFAULT_APP_LOCK_ENABLED: Boolean = false

/** MP4 多线程分片下载可选线程数档位 */
val MP4_DOWNLOAD_THREAD_OPTIONS: List<Int> = listOf(2, 4, 8, 16, 32)
internal const val DEFAULT_MP4_MULTI_THREAD_ENABLED: Boolean = false
internal const val DEFAULT_MP4_MULTI_THREAD_COUNT: Int = 4

fun normalizeMp4DownloadThreadCount(count: Int): Int =
    MP4_DOWNLOAD_THREAD_OPTIONS.minByOrNull { abs(it - count) } ?: DEFAULT_MP4_MULTI_THREAD_COUNT

/** MP4 多清晰度站点（如 Guru）首次打开视频时的默认清晰度策略 */
enum class DefaultVideoQuality {
    HIGHEST,
    P720,
    P480,
    SITE_DEFAULT
}

/** 从清晰度标签解析垂直像素高度（`"2160p"`/`"4K"` → 2160，`"1080p"` → 1080，其余无匹配 → 0） */
internal fun parseQualityHeight(label: String): Int {
    val clean = label.trim().lowercase(Locale.ROOT)
    if (clean == "4k" || clean == "uhd") return 2160
    val match = Regex("""(\d{3,4})\s*p?""").find(clean)
    return match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
}

/**
 * 按用户偏好的 [DefaultVideoQuality] 从可用清晰度列表选择默认档位下标（无匹配时优雅降级）。
 * - [DefaultVideoQuality.HIGHEST]：最高分辨率（并列取最前项）
 * - [DefaultVideoQuality.P720]：优先 720p，其次不超过 720p 的最高档，最后回退最低档
 * - [DefaultVideoQuality.P480]：优先 480p，其次不超过 480p 的最高档，最后回退最低档
 * - [DefaultVideoQuality.SITE_DEFAULT]：优先匹配 [preferredUrlHint]（网页默认 `selected` 源），其次 720p，最后回退首项
 */
internal fun selectPreferredQualityIndex(
    episodes: List<Episode>,
    preference: DefaultVideoQuality,
    preferredUrlHint: String = ""
): Int {
    if (episodes.size <= 1) return 0
    val heights = episodes.map { parseQualityHeight(it.name) }
    return when (preference) {
        DefaultVideoQuality.HIGHEST -> {
            heights.withIndex().maxByOrNull { it.value }?.index ?: 0
        }
        DefaultVideoQuality.P720 -> pickClosestTargetQuality(heights, targetHeight = 720)
        DefaultVideoQuality.P480 -> pickClosestTargetQuality(heights, targetHeight = 480)
        DefaultVideoQuality.SITE_DEFAULT -> {
            if (preferredUrlHint.isNotBlank()) {
                val hintIdx = episodes.indexOfFirst { it.url.isNotBlank() && it.url == preferredUrlHint }
                if (hintIdx >= 0) return hintIdx
            }
            val exact720 = heights.indexOfFirst { it == 720 }
            if (exact720 >= 0) exact720 else 0
        }
    }
}

private fun pickClosestTargetQuality(heights: List<Int>, targetHeight: Int): Int {
    val exact = heights.indexOfFirst { it == targetHeight }
    if (exact >= 0) return exact
    val atOrBelow = heights.withIndex()
        .filter { it.value in 1..targetHeight }
        .maxByOrNull { it.value }
    if (atOrBelow != null) return atOrBelow.index
    return heights.withIndex()
        .filter { it.value > 0 }
        .minByOrNull { it.value }
        ?.index ?: 0
}

/** 全局外观与播放设置 */
data class AppSettings(
    val dynamicColor: Boolean = false,
    /** 是否启用悬浮毛玻璃底栏（默认开启） */
    val floatingNavBar: Boolean = true,
    /** 液态玻璃光学渲染档位（默认极致） */
    val liquidGlassMode: LiquidGlassMode = LiquidGlassMode.ULTRA,
    /** 一级 Tab 切换动画模式（默认滑动） */
    val tabAnimationMode: TabAnimationMode = TabAnimationMode.SLIDE,
    /** 底栏槽位配置（3 或 4 个 Tab，中间项支持在关注/历史/收藏中自选与调序） */
    val bottomBarConfig: BottomBarConfig = DEFAULT_BOTTOM_BAR_CONFIG,
    /** 全局触感反馈开关；关闭后全 App 不再震动（默认开启，保持既有手感） */
    val hapticsEnabled: Boolean = true,
    val darkMode: DarkMode = DarkMode.SYSTEM,
    /** 全屏播放回桌面时是否自动进入画中画小窗 */
    val pipEnabled: Boolean = true,
    /** 当前选集播放结束后是否自动连播下一集 */
    val autoPlayNext: Boolean = true,
    /** 全屏播放时将手机屏幕朝下，是否停止播放并结束应用 */
    val flipToExitEnabled: Boolean = false,
    /** 视频列表布局：双列网格 / 单列；一处切换，四个网格页同步 */
    val videoLayout: VideoLayout = VideoLayout.GRID,
    /** 冷启动是否需要生物识别/设备凭据解锁（debug/release 均默认关闭） */
    val appLockEnabled: Boolean = DEFAULT_APP_LOCK_ENABLED,
    /** 离开应用超过该时长后重新上锁 */
    val appLockTimeout: AppLockTimeout = AppLockTimeout.THIRTY_SECONDS,
    /** 阻止截屏/录屏，并在最近任务中隐藏预览（release 默认开启，debug 默认关闭以便调试截图） */
    val secureScreenEnabled: Boolean = DEFAULT_SECURE_SCREEN_ENABLED,
    /** 横滑快进/快退手势灵敏度，默认适中（适合几秒到几十秒微调） */
    val seekGestureSensitivity: SeekGestureSensitivity = SeekGestureSensitivity.STANDARD,
    /** 全屏播放时是否在左上角常驻显示缓冲健康秒数 */
    val showBufferHealth: Boolean = false,
    /** 是否在全屏状态栏与缓冲提示下方显示实时网速 */
    val showNetworkSpeed: Boolean = true,
    /** 全屏播放时是否在右上角常驻显示实时网速（不呼出控制栏也可见） */
    val showFullscreenNetworkSpeed: Boolean = false,
    /** Wi-Fi（及有线等非计费网络）下的视频向前预缓冲大小 */
    val wifiBufferSize: VideoBufferSize = VideoBufferSize.DEFAULT_WIFI,
    /** 数据流量（蜂窝/计费网络）下的视频向前预缓冲大小 */
    val cellularBufferSize: VideoBufferSize = VideoBufferSize.DEFAULT_CELLULAR,
    /** 内存回退缓冲时长（方便进度条往回拖或短距 A-B 循环直接命中内存） */
    val backBufferSize: VideoBackBufferSize = VideoBackBufferSize.DEFAULT,
    /** 是否在播放器底栏显示倍速按钮 */
    val showSpeedButton: Boolean = true,
    /** 是否在全屏播放器底栏显示选集按钮 */
    val showEpisodeButton: Boolean = true,
    /** 是否在全屏播放器底栏显示清晰度按钮 */
    val showTrackButton: Boolean = true,
    /** 倍速菜单中显示的可选倍速列表 */
    val speedOptions: List<Float> = DEFAULT_PLAYBACK_SPEEDS,
    /** 播放进度条圆点是否替换为当前影片女优头像（竖屏按 9/16 比例缩放） */
    val progressBarActressAvatarEnabled: Boolean = true,
    /** 全屏播放进度条女优头像圆点直径（dp，16..42） */
    val progressBarActressAvatarSizeDp: Int = DEFAULT_PROGRESS_BAR_ACTRESS_AVATAR_DP,
    /** 拖动进度条时是否平滑放大女优头像圆点 */
    val progressBarActressAvatarDragZoomEnabled: Boolean = true,
    /** 进度条女优头像外圈白边粗细（dp） */
    val progressBarActressAvatarBorderDp: Float = DEFAULT_PROGRESS_BAR_AVATAR_BORDER_DP,
    /** 媒体分片（自动视频缓存）上限，单位字节（不含独立离线/锁定视频缓存池） */
    val mediaCacheLimitBytes: Long = DEFAULT_MEDIA_CACHE_BYTES,
    /** 在线 MP4 Range 字节块缓存上限，单位字节（独立于 HLS 视频分片与手动离线 MP4） */
    val mp4RangeCacheLimitBytes: Long = DEFAULT_MEDIA_CACHE_BYTES,
    /** 图片缓存（封面与头像磁盘缓存）上限，单位 MB */
    val imageCacheLimitMb: Int = DEFAULT_IMAGE_CACHE_MB,
    /** 页面缓存（首页/列表/详情 JSON）最多保留条数 */
    val pageCacheMaxEntries: Int = DEFAULT_PAGE_CACHE_ENTRIES,
    /** 手动离线缓存是否仅允许在 Wi-Fi 下执行 */
    val wifiOnlyOfflineDownload: Boolean = true,
    /** 普通播放的视频分片是否仅缓存在内存中，不写入闪存（不影响手动离线下载，已有闪存缓存保留只读） */
    val memoryOnlySegmentCache: Boolean = false,
    /** 当前激活的视频站点标识（"123av" / "ltxjav"） */
    val activeSiteId: String = DEFAULT_SITE_ID,
    /** 是否启用 TPDB 创作者资料补全高级功能（默认关闭） */
    val tpdbEnrichmentEnabled: Boolean = false,
    /** Guru 等 WESTERN 站点新打开视频是否默认自动精确查询 TPDB（需已配置 Token；默认开启） */
    val guruTpdbAutoEnrichEnabled: Boolean = true,
    /** 用户自备的 TPDB Bearer API Token（仅在用户主动勾选「导出密钥」时以明文写入备份） */
    val tpdbApiToken: String = "",
    /** 「我的关注」各筛选视图独立的优先显示站源（key = "all" / "ungrouped" / "group:<id>"，未设置时默认优先 LTX） */
    val followedViewSitePreferences: Map<String, FollowedSitePreference> = emptyMap(),
    /** 「我的关注」二级页视频卡片样式（单列横卡 / 单列大图卡片） */
    val followedCardLayout: FollowedCardLayout = FollowedCardLayout.COMPACT_ROW,
    /** MP4 多清晰度站点（如 Guru）首次打开视频时的默认清晰度 */
    val defaultVideoQuality: DefaultVideoQuality = DefaultVideoQuality.HIGHEST,
    /** MP4 整片下载是否启用多线程分片并发（默认关闭，记住用户上次选择） */
    val mp4MultiThreadEnabled: Boolean = DEFAULT_MP4_MULTI_THREAD_ENABLED,
    /** MP4 整片多线程下载线程数档位（2/4/8/16/32，默认 4，记住用户上次选择） */
    val mp4MultiThreadCount: Int = DEFAULT_MP4_MULTI_THREAD_COUNT
) {
    val imageCacheLimitBytes: Long
        get() = imageMbToBytes(imageCacheLimitMb)
}

/**
 * 启动早期同步读取的最小设置快照：覆盖首帧主题、防截屏、激活站点及图片/页面缓存初始上限。
 * DataStore 是唯一事实源，这里只是给 `attachBaseContext` / 容器初始化用的镜像。
 */
data class StartupSettings(
    val darkMode: DarkMode = DarkMode.SYSTEM,
    val secureScreenEnabled: Boolean = DEFAULT_SECURE_SCREEN_ENABLED,
    val activeSiteId: String = DEFAULT_SITE_ID,
    val imageCacheLimitBytes: Long = DEFAULT_IMAGE_CACHE_BYTES,
    val pageCacheMaxEntries: Int = DEFAULT_PAGE_CACHE_ENTRIES,
    val memoryOnlySegmentCache: Boolean = false
)

/** 用户偏好仓库（动态取色开关、深色模式、画中画开关） */
class SettingsStore(context: Context) {

    private val appContext = context.applicationContext
    private val store = appContext.settingsDataStore

    /** 极小的启动镜像：避免 Activity 创建时阻塞读取 DataStore */
    private val startupPrefs =
        appContext.getSharedPreferences(STARTUP_PREFS, Context.MODE_PRIVATE)

    /**
     * 同步读取启动快照（只读 SharedPreferences，不触碰 DataStore），
     * 供 `MainActivity.attachBaseContext` 在 Compose 初始化前确定首帧主题。
     */
    fun readStartupSettings(): StartupSettings {
        val storedMode = startupPrefs.getString(STARTUP_KEY_DARK_MODE, null)
        val darkMode = storedMode
            ?.let { runCatching { DarkMode.valueOf(it) }.getOrNull() }
            ?: DarkMode.SYSTEM
        val imageLimitMb = clampImageCacheLimitMb(
            startupPrefs.getInt(STARTUP_KEY_IMAGE_CACHE_LIMIT_MB, DEFAULT_IMAGE_CACHE_MB)
        )
        val pageMaxEntries = clampPageCacheMaxEntries(
            startupPrefs.getInt(STARTUP_KEY_PAGE_CACHE_MAX_ENTRIES, DEFAULT_PAGE_CACHE_ENTRIES)
        )
        return StartupSettings(
            darkMode = darkMode,
            secureScreenEnabled = startupPrefs.getBoolean(STARTUP_KEY_SECURE_SCREEN, DEFAULT_SECURE_SCREEN_ENABLED),
            activeSiteId = startupPrefs.getString(STARTUP_KEY_ACTIVE_SITE_ID, DEFAULT_SITE_ID)
                ?.trim()?.ifBlank { DEFAULT_SITE_ID } ?: DEFAULT_SITE_ID,
            imageCacheLimitBytes = imageMbToBytes(imageLimitMb),
            pageCacheMaxEntries = pageMaxEntries,
            memoryOnlySegmentCache = startupPrefs.getBoolean(STARTUP_KEY_MEMORY_ONLY_SEGMENT_CACHE, false)
        )
    }

    /**
     * DataStore 冷流。页面请使用 `AppContainer.appSettingsState`（进程内热 StateFlow），
     * 避免每个页面各自订阅、重复读盘。
     * 每次设置变化顺带刷新启动镜像，供下次冷启动同步读取。
     */
    val settings: Flow<AppSettings> = store.data.map(::mapPreferencesToSettings)
        .onEach { writeStartupMirror(it) }

    private fun mapPreferencesToSettings(prefs: Preferences): AppSettings = AppSettings(
            dynamicColor = prefs[KEY_DYNAMIC_COLOR] ?: false,
            floatingNavBar = prefs[KEY_FLOATING_NAV_BAR] ?: true,
            liquidGlassMode = parseLiquidGlassMode(prefs[KEY_LIQUID_GLASS_MODE]),
            tabAnimationMode = parseTabAnimationMode(prefs[KEY_TAB_ANIMATION_MODE]),
            bottomBarConfig = parseBottomBarConfig(prefs[KEY_BOTTOM_BAR_CONFIG]),
            hapticsEnabled = prefs[KEY_HAPTICS_ENABLED] ?: true,
            darkMode = runCatching {
                DarkMode.valueOf(prefs[KEY_DARK_MODE] ?: DarkMode.SYSTEM.name)
            }.getOrDefault(DarkMode.SYSTEM),
            pipEnabled = prefs[KEY_PIP_ENABLED] ?: true,
            autoPlayNext = prefs[KEY_AUTO_PLAY_NEXT] ?: true,
            flipToExitEnabled = prefs[KEY_FLIP_TO_EXIT] ?: false,
            videoLayout = runCatching {
                VideoLayout.valueOf(prefs[KEY_VIDEO_LAYOUT] ?: VideoLayout.GRID.name)
            }.getOrDefault(VideoLayout.GRID),
            appLockEnabled = prefs[KEY_APP_LOCK_ENABLED] ?: DEFAULT_APP_LOCK_ENABLED,
            appLockTimeout = runCatching {
                AppLockTimeout.valueOf(
                    prefs[KEY_APP_LOCK_TIMEOUT] ?: AppLockTimeout.THIRTY_SECONDS.name
                )
            }.getOrDefault(AppLockTimeout.THIRTY_SECONDS),
            secureScreenEnabled = prefs[KEY_SECURE_SCREEN] ?: DEFAULT_SECURE_SCREEN_ENABLED,
            seekGestureSensitivity = runCatching {
                SeekGestureSensitivity.valueOf(
                    prefs[KEY_SEEK_GESTURE_SENSITIVITY] ?: SeekGestureSensitivity.STANDARD.name
                )
            }.getOrDefault(SeekGestureSensitivity.STANDARD),
            showBufferHealth = prefs[KEY_SHOW_BUFFER_HEALTH] ?: false,
            showNetworkSpeed = prefs[KEY_SHOW_NETWORK_SPEED] ?: true,
            showFullscreenNetworkSpeed = prefs[KEY_SHOW_FULLSCREEN_NETWORK_SPEED] ?: false,
            wifiBufferSize = runCatching {
                VideoBufferSize.valueOf(
                    prefs[KEY_WIFI_BUFFER_SIZE] ?: VideoBufferSize.DEFAULT_WIFI.name
                )
            }.getOrDefault(VideoBufferSize.DEFAULT_WIFI),
            cellularBufferSize = runCatching {
                VideoBufferSize.valueOf(
                    prefs[KEY_CELLULAR_BUFFER_SIZE] ?: VideoBufferSize.DEFAULT_CELLULAR.name
                )
            }.getOrDefault(VideoBufferSize.DEFAULT_CELLULAR),
            backBufferSize = runCatching {
                VideoBackBufferSize.valueOf(
                    prefs[KEY_BACK_BUFFER_SIZE] ?: VideoBackBufferSize.DEFAULT.name
                )
            }.getOrDefault(VideoBackBufferSize.DEFAULT),
            showSpeedButton = prefs[KEY_SHOW_SPEED_BUTTON] ?: true,
            showEpisodeButton = prefs[KEY_SHOW_EPISODE_BUTTON] ?: true,
            showTrackButton = prefs[KEY_SHOW_TRACK_BUTTON] ?: true,
            speedOptions = parsePlaybackSpeedOptions(prefs[KEY_SPEED_OPTIONS]),
            progressBarActressAvatarEnabled = prefs[KEY_PROGRESS_BAR_ACTRESS_AVATAR_ENABLED] ?: true,
            progressBarActressAvatarSizeDp = clampProgressBarActressAvatarSizeDp(
                prefs[KEY_PROGRESS_BAR_ACTRESS_AVATAR_SIZE_DP]
                    ?: DEFAULT_PROGRESS_BAR_ACTRESS_AVATAR_DP
            ),
            progressBarActressAvatarDragZoomEnabled =
                prefs[KEY_PROGRESS_BAR_ACTRESS_AVATAR_DRAG_ZOOM_ENABLED] ?: true,
            progressBarActressAvatarBorderDp = normalizeProgressBarAvatarBorderDp(
                prefs[KEY_PROGRESS_BAR_ACTRESS_AVATAR_BORDER_DP]
                    ?: DEFAULT_PROGRESS_BAR_AVATAR_BORDER_DP
            ),
            mediaCacheLimitBytes = resolveMediaCacheLimitBytes(prefs),
            mp4RangeCacheLimitBytes = prefs[KEY_MP4_RANGE_CACHE_LIMIT_BYTES]
                ?.let(::clampMediaCacheLimitBytes)
                ?: DEFAULT_MEDIA_CACHE_BYTES,
            imageCacheLimitMb = clampImageCacheLimitMb(
                prefs[KEY_IMAGE_CACHE_LIMIT_MB] ?: DEFAULT_IMAGE_CACHE_MB
            ),
            pageCacheMaxEntries = clampPageCacheMaxEntries(
                prefs[KEY_PAGE_CACHE_MAX_ENTRIES] ?: DEFAULT_PAGE_CACHE_ENTRIES
            ),
            wifiOnlyOfflineDownload = prefs[KEY_WIFI_ONLY_OFFLINE_DOWNLOAD] ?: true,
            memoryOnlySegmentCache = prefs[KEY_MEMORY_ONLY_SEGMENT_CACHE] ?: false,
            activeSiteId = prefs[KEY_ACTIVE_SITE_ID]?.trim()?.ifBlank { DEFAULT_SITE_ID } ?: DEFAULT_SITE_ID,
            tpdbEnrichmentEnabled = prefs[KEY_TPDB_ENRICHMENT_ENABLED] ?: false,
            guruTpdbAutoEnrichEnabled = prefs[KEY_GURU_TPDB_AUTO_ENRICH_ENABLED] ?: true,
            tpdbApiToken = prefs[KEY_TPDB_API_TOKEN]?.trim().orEmpty(),
            followedViewSitePreferences = parseFollowedViewSitePreferences(prefs[KEY_FOLLOWED_VIEW_SITE_PREFS]),
            followedCardLayout = prefs[KEY_FOLLOWED_CARD_LAYOUT]
                ?.let { raw -> runCatching { FollowedCardLayout.valueOf(raw) }.getOrNull() }
                ?: FollowedCardLayout.COMPACT_ROW,
            defaultVideoQuality = prefs[KEY_DEFAULT_VIDEO_QUALITY]
                ?.let { raw -> runCatching { DefaultVideoQuality.valueOf(raw) }.getOrNull() }
                ?: DefaultVideoQuality.HIGHEST,
            mp4MultiThreadEnabled = prefs[KEY_MP4_MULTI_THREAD_ENABLED] ?: DEFAULT_MP4_MULTI_THREAD_ENABLED,
            mp4MultiThreadCount = normalizeMp4DownloadThreadCount(
                prefs[KEY_MP4_MULTI_THREAD_COUNT] ?: DEFAULT_MP4_MULTI_THREAD_COUNT
            )
    )

    private fun resolveMediaCacheLimitBytes(prefs: Preferences): Long {
        prefs[KEY_MEDIA_CACHE_LIMIT_BYTES]?.let { return clampMediaCacheLimitBytes(it) }
        return resolveLegacyMediaLimitBytes(prefs[KEY_CACHE_BUDGET_PRESET])
            ?: DEFAULT_MEDIA_CACHE_BYTES
    }

    /** 每次设置变化刷新启动镜像；下次冷启动由 [readStartupSettings] 同步读取 */
    private fun writeStartupMirror(settings: AppSettings) {
        startupPrefs.edit()
            .putString(STARTUP_KEY_DARK_MODE, settings.darkMode.name)
            .putBoolean(STARTUP_KEY_SECURE_SCREEN, settings.secureScreenEnabled)
            .putString(STARTUP_KEY_ACTIVE_SITE_ID, settings.activeSiteId)
            .putInt(STARTUP_KEY_IMAGE_CACHE_LIMIT_MB, settings.imageCacheLimitMb)
            .putInt(STARTUP_KEY_PAGE_CACHE_MAX_ENTRIES, settings.pageCacheMaxEntries)
            .putBoolean(STARTUP_KEY_MEMORY_ONLY_SEGMENT_CACHE, settings.memoryOnlySegmentCache)
            .apply()
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        store.edit { it[KEY_DYNAMIC_COLOR] = enabled }
    }

    suspend fun setFloatingNavBar(enabled: Boolean) {
        store.edit { it[KEY_FLOATING_NAV_BAR] = enabled }
    }

    suspend fun setLiquidGlassMode(mode: LiquidGlassMode) {
        store.edit { it[KEY_LIQUID_GLASS_MODE] = mode.name }
    }

    suspend fun setTabAnimationMode(mode: TabAnimationMode) {
        store.edit { it[KEY_TAB_ANIMATION_MODE] = mode.name }
    }

    suspend fun setBottomBarConfig(config: BottomBarConfig) {
        store.edit { it[KEY_BOTTOM_BAR_CONFIG] = serializeBottomBarConfig(config) }
    }

    suspend fun setHapticsEnabled(enabled: Boolean) {
        store.edit { it[KEY_HAPTICS_ENABLED] = enabled }
    }

    suspend fun setDarkMode(mode: DarkMode) {
        store.edit { it[KEY_DARK_MODE] = mode.name }
    }

    suspend fun setPipEnabled(enabled: Boolean) {
        store.edit { it[KEY_PIP_ENABLED] = enabled }
    }

    suspend fun setAutoPlayNext(enabled: Boolean) {
        store.edit { it[KEY_AUTO_PLAY_NEXT] = enabled }
    }

    suspend fun setFlipToExitEnabled(enabled: Boolean) {
        store.edit { it[KEY_FLIP_TO_EXIT] = enabled }
    }

    suspend fun setVideoLayout(layout: VideoLayout) {
        store.edit { it[KEY_VIDEO_LAYOUT] = layout.name }
    }

    suspend fun setAppLockEnabled(enabled: Boolean) {
        store.edit { it[KEY_APP_LOCK_ENABLED] = enabled }
    }

    suspend fun setAppLockTimeout(timeout: AppLockTimeout) {
        store.edit { it[KEY_APP_LOCK_TIMEOUT] = timeout.name }
    }

    suspend fun setSecureScreenEnabled(enabled: Boolean) {
        store.edit { it[KEY_SECURE_SCREEN] = enabled }
    }

    suspend fun setSeekGestureSensitivity(sensitivity: SeekGestureSensitivity) {
        store.edit { it[KEY_SEEK_GESTURE_SENSITIVITY] = sensitivity.name }
    }

    suspend fun setShowBufferHealth(enabled: Boolean) {
        store.edit { it[KEY_SHOW_BUFFER_HEALTH] = enabled }
    }

    suspend fun setShowNetworkSpeed(enabled: Boolean) {
        store.edit { it[KEY_SHOW_NETWORK_SPEED] = enabled }
    }

    suspend fun setShowFullscreenNetworkSpeed(enabled: Boolean) {
        store.edit { it[KEY_SHOW_FULLSCREEN_NETWORK_SPEED] = enabled }
    }

    suspend fun setWifiBufferSize(size: VideoBufferSize) {
        store.edit { it[KEY_WIFI_BUFFER_SIZE] = size.name }
    }

    suspend fun setCellularBufferSize(size: VideoBufferSize) {
        store.edit { it[KEY_CELLULAR_BUFFER_SIZE] = size.name }
    }

    suspend fun setBackBufferSize(size: VideoBackBufferSize) {
        store.edit { it[KEY_BACK_BUFFER_SIZE] = size.name }
    }

    suspend fun setShowSpeedButton(enabled: Boolean) {
        store.edit { it[KEY_SHOW_SPEED_BUTTON] = enabled }
    }

    suspend fun setShowEpisodeButton(enabled: Boolean) {
        store.edit { it[KEY_SHOW_EPISODE_BUTTON] = enabled }
    }

    suspend fun setShowTrackButton(enabled: Boolean) {
        store.edit { it[KEY_SHOW_TRACK_BUTTON] = enabled }
    }

    suspend fun setSpeedOptions(speeds: List<Float>) {
        store.edit { it[KEY_SPEED_OPTIONS] = serializePlaybackSpeedOptions(speeds) }
    }

    suspend fun setProgressBarActressAvatarEnabled(enabled: Boolean) {
        store.edit { it[KEY_PROGRESS_BAR_ACTRESS_AVATAR_ENABLED] = enabled }
    }

    suspend fun setProgressBarActressAvatarSizeDp(sizeDp: Int) {
        val clamped = clampProgressBarActressAvatarSizeDp(sizeDp)
        store.edit { it[KEY_PROGRESS_BAR_ACTRESS_AVATAR_SIZE_DP] = clamped }
    }

    suspend fun setProgressBarActressAvatarDragZoomEnabled(enabled: Boolean) {
        store.edit { it[KEY_PROGRESS_BAR_ACTRESS_AVATAR_DRAG_ZOOM_ENABLED] = enabled }
    }

    suspend fun setProgressBarActressAvatarBorderDp(borderDp: Float) {
        val normalized = normalizeProgressBarAvatarBorderDp(borderDp)
        store.edit { it[KEY_PROGRESS_BAR_ACTRESS_AVATAR_BORDER_DP] = normalized }
    }

    suspend fun setMediaCacheLimitBytes(bytes: Long) {
        val clamped = clampMediaCacheLimitBytes(bytes)
        store.edit { it[KEY_MEDIA_CACHE_LIMIT_BYTES] = clamped }
    }

    suspend fun setMp4RangeCacheLimitBytes(bytes: Long) {
        val clamped = clampMediaCacheLimitBytes(bytes)
        store.edit { it[KEY_MP4_RANGE_CACHE_LIMIT_BYTES] = clamped }
    }

    suspend fun setImageCacheLimitMb(mb: Int) {
        val clamped = clampImageCacheLimitMb(mb)
        startupPrefs.edit().putInt(STARTUP_KEY_IMAGE_CACHE_LIMIT_MB, clamped).apply()
        store.edit { it[KEY_IMAGE_CACHE_LIMIT_MB] = clamped }
    }

    suspend fun setPageCacheMaxEntries(entries: Int) {
        val clamped = clampPageCacheMaxEntries(entries)
        startupPrefs.edit().putInt(STARTUP_KEY_PAGE_CACHE_MAX_ENTRIES, clamped).apply()
        store.edit { it[KEY_PAGE_CACHE_MAX_ENTRIES] = clamped }
    }

    suspend fun setWifiOnlyOfflineDownload(wifiOnly: Boolean) {
        store.edit { it[KEY_WIFI_ONLY_OFFLINE_DOWNLOAD] = wifiOnly }
    }

    suspend fun setMemoryOnlySegmentCache(enabled: Boolean) {
        startupPrefs.edit().putBoolean(STARTUP_KEY_MEMORY_ONLY_SEGMENT_CACHE, enabled).apply()
        store.edit { it[KEY_MEMORY_ONLY_SEGMENT_CACHE] = enabled }
    }

    suspend fun setActiveSiteId(siteId: String) {
        val clean = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        startupPrefs.edit().putString(STARTUP_KEY_ACTIVE_SITE_ID, clean).apply()
        store.edit { it[KEY_ACTIVE_SITE_ID] = clean }
    }

    suspend fun setTpdbEnrichmentEnabled(enabled: Boolean) {
        store.edit { it[KEY_TPDB_ENRICHMENT_ENABLED] = enabled }
    }

    suspend fun setGuruTpdbAutoEnrichEnabled(enabled: Boolean) {
        store.edit { it[KEY_GURU_TPDB_AUTO_ENRICH_ENABLED] = enabled }
    }

    suspend fun setDefaultVideoQuality(quality: DefaultVideoQuality) {
        store.edit { it[KEY_DEFAULT_VIDEO_QUALITY] = quality.name }
    }

    suspend fun setMp4MultiThreadEnabled(enabled: Boolean) {
        store.edit { it[KEY_MP4_MULTI_THREAD_ENABLED] = enabled }
    }

    suspend fun setMp4MultiThreadCount(count: Int) {
        val normalized = normalizeMp4DownloadThreadCount(count)
        store.edit { it[KEY_MP4_MULTI_THREAD_COUNT] = normalized }
    }

    suspend fun setTpdbApiToken(token: String) {
        store.edit { it[KEY_TPDB_API_TOKEN] = token.trim() }
    }

    suspend fun setFollowedViewSitePreference(viewKey: String, preference: FollowedSitePreference) {
        val cleanKey = viewKey.trim()
        if (cleanKey.isBlank()) return
        store.edit { prefs ->
            val current = parseFollowedViewSitePreferences(prefs[KEY_FOLLOWED_VIEW_SITE_PREFS]).toMutableMap()
            if (preference == DEFAULT_FOLLOWED_SITE_PREFERENCE) {
                current.remove(cleanKey)
            } else {
                current[cleanKey] = preference
            }
            val serialized = serializeFollowedViewSitePreferences(current)
            if (serialized.isBlank()) {
                prefs.remove(KEY_FOLLOWED_VIEW_SITE_PREFS)
            } else {
                prefs[KEY_FOLLOWED_VIEW_SITE_PREFS] = serialized
            }
        }
    }

    suspend fun setFollowedCardLayout(layout: FollowedCardLayout) {
        store.edit { it[KEY_FOLLOWED_CARD_LAYOUT] = layout.name }
    }

    suspend fun readSettings(): AppSettings = settings.first()

    /** 统计当前 DataStore 中可随非密钥设置备份导出的条目数（自动排除密钥与遗留键）。 */
    suspend fun countBackupSettings(): Int =
        countExportablePreferences(store.data.first(), BACKUP_EXCLUDED_PREF_KEY_NAMES)

    /** 自动导出 DataStore 中所有非密钥、非遗留设置项；新增 `KEY_*` 无需再改此处。 */
    suspend fun exportPreferencesBackup(): Map<String, BackupPrefValue> =
        encodePreferencesBackup(store.data.first(), BACKUP_EXCLUDED_PREF_KEY_NAMES)

    /**
     * 合并导入非密钥设置项到 DataStore，并立即刷新启动镜像。
     * 始终忽略 [BACKUP_EXCLUDED_PREF_KEY_NAMES]（防止误覆盖密钥或导入遗留键）。
     */
    suspend fun applyBackup(entries: Map<String, BackupPrefValue>): Int {
        var applied = 0
        val updated = store.edit { prefs ->
            applied = applyPreferencesBackup(prefs, entries, BACKUP_EXCLUDED_PREF_KEY_NAMES)
        }
        if (applied > 0) {
            writeStartupMirror(mapPreferencesToSettings(updated))
        }
        return applied
    }

    /**
     * 应用从备份还原的个人密钥；空值会被忽略，避免误清空本机已保存的 Token。
     */
    suspend fun applySecrets(secrets: BackupSecrets): Boolean {
        val cleaned = secrets.tpdbApiToken.trim()
        if (cleaned.isBlank()) return false
        store.edit { it[KEY_TPDB_API_TOKEN] = cleaned }
        return true
    }

    suspend fun removeFollowedViewSitePreference(viewKey: String) {
        setFollowedViewSitePreference(viewKey, DEFAULT_FOLLOWED_SITE_PREFERENCE)
    }

    internal companion object {
        const val STARTUP_PREFS = "startup_settings"
        const val STARTUP_KEY_DARK_MODE = "dark_mode"
        const val STARTUP_KEY_SECURE_SCREEN = "secure_screen"
        const val STARTUP_KEY_ACTIVE_SITE_ID = "active_site_id"
        const val STARTUP_KEY_IMAGE_CACHE_LIMIT_MB = "image_cache_limit_mb"
        const val STARTUP_KEY_PAGE_CACHE_MAX_ENTRIES = "page_cache_max_entries"
        const val STARTUP_KEY_MEMORY_ONLY_SEGMENT_CACHE = "memory_only_segment_cache"

        val KEY_DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val KEY_FLOATING_NAV_BAR = booleanPreferencesKey("floating_nav_bar")
        val KEY_LIQUID_GLASS_MODE = stringPreferencesKey("liquid_glass_mode")
        val KEY_TAB_ANIMATION_MODE = stringPreferencesKey("tab_animation_mode")
        val KEY_BOTTOM_BAR_CONFIG = stringPreferencesKey("bottom_bar_config")
        val KEY_HAPTICS_ENABLED = booleanPreferencesKey("haptics_enabled")
        val KEY_DARK_MODE = stringPreferencesKey("dark_mode")
        val KEY_PIP_ENABLED = booleanPreferencesKey("pip_enabled")
        val KEY_AUTO_PLAY_NEXT = booleanPreferencesKey("auto_play_next")
        val KEY_FLIP_TO_EXIT = booleanPreferencesKey("flip_to_exit_enabled")
        val KEY_VIDEO_LAYOUT = stringPreferencesKey("video_layout")
        val KEY_APP_LOCK_ENABLED = booleanPreferencesKey("app_lock_enabled")
        val KEY_APP_LOCK_TIMEOUT = stringPreferencesKey("app_lock_timeout")
        val KEY_SECURE_SCREEN = booleanPreferencesKey("secure_screen")
        val KEY_SEEK_GESTURE_SENSITIVITY = stringPreferencesKey("seek_gesture_sensitivity")
        val KEY_SHOW_BUFFER_HEALTH = booleanPreferencesKey("show_buffer_health")
        val KEY_SHOW_NETWORK_SPEED = booleanPreferencesKey("show_network_speed")
        val KEY_SHOW_FULLSCREEN_NETWORK_SPEED = booleanPreferencesKey("show_fullscreen_network_speed")
        val KEY_WIFI_BUFFER_SIZE = stringPreferencesKey("wifi_buffer_size")
        val KEY_CELLULAR_BUFFER_SIZE = stringPreferencesKey("cellular_buffer_size")
        val KEY_BACK_BUFFER_SIZE = stringPreferencesKey("back_buffer_size")
        val KEY_SHOW_SPEED_BUTTON = booleanPreferencesKey("show_speed_button")
        val KEY_SHOW_EPISODE_BUTTON = booleanPreferencesKey("show_episode_button")
        val KEY_SHOW_TRACK_BUTTON = booleanPreferencesKey("show_track_button")
        val KEY_SPEED_OPTIONS = stringPreferencesKey("playback_speed_options")
        val KEY_PROGRESS_BAR_ACTRESS_AVATAR_ENABLED =
            booleanPreferencesKey("progress_bar_actress_avatar_enabled")
        val KEY_PROGRESS_BAR_ACTRESS_AVATAR_SIZE_DP =
            intPreferencesKey("progress_bar_actress_avatar_size_dp")
        val KEY_PROGRESS_BAR_ACTRESS_AVATAR_DRAG_ZOOM_ENABLED =
            booleanPreferencesKey("progress_bar_actress_avatar_drag_zoom_enabled")
        val KEY_PROGRESS_BAR_ACTRESS_AVATAR_BORDER_DP =
            floatPreferencesKey("progress_bar_actress_avatar_border_dp")
        val KEY_CACHE_BUDGET_PRESET = stringPreferencesKey("cache_budget_preset")
        val KEY_MEDIA_CACHE_LIMIT_BYTES = longPreferencesKey("media_cache_limit_bytes")
        val KEY_MP4_RANGE_CACHE_LIMIT_BYTES = longPreferencesKey("mp4_range_cache_limit_bytes")
        val KEY_IMAGE_CACHE_LIMIT_MB = intPreferencesKey("image_cache_limit_mb")
        val KEY_PAGE_CACHE_MAX_ENTRIES = intPreferencesKey("page_cache_max_entries")
        val KEY_WIFI_ONLY_OFFLINE_DOWNLOAD = booleanPreferencesKey("wifi_only_offline_download")
        val KEY_MEMORY_ONLY_SEGMENT_CACHE = booleanPreferencesKey("memory_only_segment_cache")
        val KEY_ACTIVE_SITE_ID = stringPreferencesKey("active_site_id")
        val KEY_TPDB_ENRICHMENT_ENABLED = booleanPreferencesKey("tpdb_enrichment_enabled")
        val KEY_GURU_TPDB_AUTO_ENRICH_ENABLED = booleanPreferencesKey("guru_tpdb_auto_enrich_enabled")
        val KEY_TPDB_API_TOKEN = stringPreferencesKey("tpdb_api_token")
        val KEY_FOLLOWED_VIEW_SITE_PREFS = stringPreferencesKey("followed_view_site_prefs")
        val KEY_FOLLOWED_CARD_LAYOUT = stringPreferencesKey("followed_card_layout")
        val KEY_DEFAULT_VIDEO_QUALITY = stringPreferencesKey("default_video_quality")
        val KEY_MP4_MULTI_THREAD_ENABLED = booleanPreferencesKey("mp4_multi_thread_enabled")
        val KEY_MP4_MULTI_THREAD_COUNT = intPreferencesKey("mp4_multi_thread_count")

        /** 密钥类键：绝不进入非密钥设置备份，仅走独立的 `BackupSecrets`。 */
        val SECRET_PREF_KEY_NAMES: Set<String> = setOf(KEY_TPDB_API_TOKEN.name)

        /** 历史遗留键：不纳入设置备份。 */
        val LEGACY_PREF_KEY_NAMES: Set<String> = setOf(KEY_CACHE_BUDGET_PRESET.name)

        val BACKUP_EXCLUDED_PREF_KEY_NAMES: Set<String> =
            SECRET_PREF_KEY_NAMES + LEGACY_PREF_KEY_NAMES
    }
}
