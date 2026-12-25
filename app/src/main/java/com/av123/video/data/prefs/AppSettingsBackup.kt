package com.av123.video.data.prefs

import com.av123.video.data.model.DEFAULT_SITE_ID
import kotlinx.serialization.Serializable

/** 非密钥应用设置备份中包含的字段总数（用于预览与结果汇总展示） */
const val APP_SETTINGS_BACKUP_FIELD_COUNT = 35

/**
 * 可随 JSON 备份导出/导入的应用设置快照（不含 TPDB Token 等敏感密钥）。
 *
 * 枚举与复合偏好均使用字符串序列化，避免未来版本新增枚举值时旧版解析失败。
 */
@Serializable
data class AppSettingsBackup(
    val dynamicColor: Boolean = false,
    val floatingNavBar: Boolean = false,
    val bottomBarConfig: String = serializeBottomBarConfig(DEFAULT_BOTTOM_BAR_CONFIG),
    val hapticsEnabled: Boolean = true,
    val darkMode: String = DarkMode.SYSTEM.name,
    val pipEnabled: Boolean = true,
    val autoPlayNext: Boolean = true,
    val flipToExitEnabled: Boolean = false,
    val videoLayout: String = VideoLayout.GRID.name,
    val appLockEnabled: Boolean = false,
    val appLockTimeout: String = AppLockTimeout.THIRTY_SECONDS.name,
    val secureScreenEnabled: Boolean = true,
    val seekGestureSensitivity: String = SeekGestureSensitivity.STANDARD.name,
    val showBufferHealth: Boolean = false,
    val showNetworkSpeed: Boolean = true,
    val showFullscreenNetworkSpeed: Boolean = false,
    val wifiBufferSize: String = VideoBufferSize.DEFAULT_WIFI.name,
    val cellularBufferSize: String = VideoBufferSize.DEFAULT_CELLULAR.name,
    val backBufferSize: String = VideoBackBufferSize.DEFAULT.name,
    val showSpeedButton: Boolean = true,
    val showEpisodeButton: Boolean = true,
    val showTrackButton: Boolean = true,
    val speedOptions: String = serializePlaybackSpeedOptions(DEFAULT_PLAYBACK_SPEEDS),
    val progressBarActressAvatarEnabled: Boolean = true,
    val progressBarActressAvatarSizeDp: Int = DEFAULT_PROGRESS_BAR_ACTRESS_AVATAR_DP,
    val progressBarActressAvatarDragZoomEnabled: Boolean = true,
    val progressBarActressAvatarBorderDp: Float = DEFAULT_PROGRESS_BAR_AVATAR_BORDER_DP,
    val mediaCacheLimitBytes: Long = DEFAULT_MEDIA_CACHE_BYTES,
    val imageCacheLimitMb: Int = DEFAULT_IMAGE_CACHE_MB,
    val pageCacheMaxEntries: Int = DEFAULT_PAGE_CACHE_ENTRIES,
    val wifiOnlyOfflineDownload: Boolean = true,
    val memoryOnlySegmentCache: Boolean = false,
    val activeSiteId: String = DEFAULT_SITE_ID,
    val tpdbEnrichmentEnabled: Boolean = false,
    val followedViewSitePreferences: String = ""
)

/**
 * 单独隔离的密钥备份结构：仅当用户主动勾选「导出密钥 / 导入密钥」时读写。
 */
@Serializable
data class BackupSecrets(
    val tpdbApiToken: String = ""
)

fun AppSettings.toBackup(): AppSettingsBackup = AppSettingsBackup(
    dynamicColor = dynamicColor,
    floatingNavBar = floatingNavBar,
    bottomBarConfig = serializeBottomBarConfig(bottomBarConfig),
    hapticsEnabled = hapticsEnabled,
    darkMode = darkMode.name,
    pipEnabled = pipEnabled,
    autoPlayNext = autoPlayNext,
    flipToExitEnabled = flipToExitEnabled,
    videoLayout = videoLayout.name,
    appLockEnabled = appLockEnabled,
    appLockTimeout = appLockTimeout.name,
    secureScreenEnabled = secureScreenEnabled,
    seekGestureSensitivity = seekGestureSensitivity.name,
    showBufferHealth = showBufferHealth,
    showNetworkSpeed = showNetworkSpeed,
    showFullscreenNetworkSpeed = showFullscreenNetworkSpeed,
    wifiBufferSize = wifiBufferSize.name,
    cellularBufferSize = cellularBufferSize.name,
    backBufferSize = backBufferSize.name,
    showSpeedButton = showSpeedButton,
    showEpisodeButton = showEpisodeButton,
    showTrackButton = showTrackButton,
    speedOptions = serializePlaybackSpeedOptions(speedOptions),
    progressBarActressAvatarEnabled = progressBarActressAvatarEnabled,
    progressBarActressAvatarSizeDp = clampProgressBarActressAvatarSizeDp(progressBarActressAvatarSizeDp),
    progressBarActressAvatarDragZoomEnabled = progressBarActressAvatarDragZoomEnabled,
    progressBarActressAvatarBorderDp = normalizeProgressBarAvatarBorderDp(progressBarActressAvatarBorderDp),
    mediaCacheLimitBytes = clampMediaCacheLimitBytes(mediaCacheLimitBytes),
    imageCacheLimitMb = clampImageCacheLimitMb(imageCacheLimitMb),
    pageCacheMaxEntries = clampPageCacheMaxEntries(pageCacheMaxEntries),
    wifiOnlyOfflineDownload = wifiOnlyOfflineDownload,
    memoryOnlySegmentCache = memoryOnlySegmentCache,
    activeSiteId = activeSiteId.trim().ifBlank { DEFAULT_SITE_ID },
    tpdbEnrichmentEnabled = tpdbEnrichmentEnabled,
    followedViewSitePreferences = serializeFollowedViewSitePreferences(followedViewSitePreferences)
)

fun AppSettingsBackup.toAppSettings(existingToken: String = ""): AppSettings = AppSettings(
    dynamicColor = dynamicColor,
    floatingNavBar = floatingNavBar,
    bottomBarConfig = parseBottomBarConfig(bottomBarConfig),
    hapticsEnabled = hapticsEnabled,
    darkMode = parseEnumOrDefault(darkMode, DarkMode.SYSTEM),
    pipEnabled = pipEnabled,
    autoPlayNext = autoPlayNext,
    flipToExitEnabled = flipToExitEnabled,
    videoLayout = parseEnumOrDefault(videoLayout, VideoLayout.GRID),
    appLockEnabled = appLockEnabled,
    appLockTimeout = parseEnumOrDefault(appLockTimeout, AppLockTimeout.THIRTY_SECONDS),
    secureScreenEnabled = secureScreenEnabled,
    seekGestureSensitivity = parseEnumOrDefault(seekGestureSensitivity, SeekGestureSensitivity.STANDARD),
    showBufferHealth = showBufferHealth,
    showNetworkSpeed = showNetworkSpeed,
    showFullscreenNetworkSpeed = showFullscreenNetworkSpeed,
    wifiBufferSize = parseEnumOrDefault(wifiBufferSize, VideoBufferSize.DEFAULT_WIFI),
    cellularBufferSize = parseEnumOrDefault(cellularBufferSize, VideoBufferSize.DEFAULT_CELLULAR),
    backBufferSize = parseEnumOrDefault(backBufferSize, VideoBackBufferSize.DEFAULT),
    showSpeedButton = showSpeedButton,
    showEpisodeButton = showEpisodeButton,
    showTrackButton = showTrackButton,
    speedOptions = parsePlaybackSpeedOptions(speedOptions),
    progressBarActressAvatarEnabled = progressBarActressAvatarEnabled,
    progressBarActressAvatarSizeDp = clampProgressBarActressAvatarSizeDp(progressBarActressAvatarSizeDp),
    progressBarActressAvatarDragZoomEnabled = progressBarActressAvatarDragZoomEnabled,
    progressBarActressAvatarBorderDp = normalizeProgressBarAvatarBorderDp(progressBarActressAvatarBorderDp),
    mediaCacheLimitBytes = clampMediaCacheLimitBytes(mediaCacheLimitBytes),
    imageCacheLimitMb = clampImageCacheLimitMb(imageCacheLimitMb),
    pageCacheMaxEntries = clampPageCacheMaxEntries(pageCacheMaxEntries),
    wifiOnlyOfflineDownload = wifiOnlyOfflineDownload,
    memoryOnlySegmentCache = memoryOnlySegmentCache,
    activeSiteId = activeSiteId.trim().ifBlank { DEFAULT_SITE_ID },
    tpdbEnrichmentEnabled = tpdbEnrichmentEnabled,
    tpdbApiToken = existingToken.trim(),
    followedViewSitePreferences = parseFollowedViewSitePreferences(followedViewSitePreferences)
)

private inline fun <reified T : Enum<T>> parseEnumOrDefault(raw: String, fallback: T): T =
    runCatching { enumValueOf<T>(raw.trim()) }.getOrDefault(fallback)
