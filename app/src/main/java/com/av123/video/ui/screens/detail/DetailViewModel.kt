package com.av123.video.ui.screens.detail

import android.content.Context
import androidx.annotation.OptIn
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import com.av123.video.data.crosssite.HornyjavCoverFetcher
import com.av123.video.data.db.ManualCoverEntity
import com.av123.video.data.diagnostics.DiagnosticLogEntry
import com.av123.video.data.diagnostics.DiagnosticLogStore
import com.av123.video.data.diagnostics.DiagnosticStage
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.model.isUsableAvatarUrl
import com.av123.video.data.net.AppError
import com.av123.video.data.net.PlaybackValidator
import com.av123.video.data.playback.CoverCacheManager
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.data.playback.MediaCache
import com.av123.video.data.playback.MediaCacheVideoMeta
import com.av123.video.data.playback.Mp4RangeCache
import com.av123.video.data.playback.WatchThresholdTracker
import com.av123.video.data.playback.isLocalFilePlaybackUrl
import com.av123.video.data.prefs.DefaultVideoQuality
import com.av123.video.data.prefs.selectPreferredQualityIndex
import com.av123.video.data.repository.DetailRepository
import com.av123.video.data.repository.DetailResult
import com.av123.video.data.repository.FavoriteGroup
import com.av123.video.data.repository.FavoriteRepository
import com.av123.video.data.repository.GroupEditResult
import com.av123.video.data.repository.HistoryRepository
import com.av123.video.data.repository.ManualCoverRepository
import com.av123.video.data.repository.ManualCoverResult
import com.av123.video.data.repository.PlaybackSource
import com.av123.video.data.repository.VideoRepository
import com.av123.video.data.repository.mergePeerReleaseDateRow
import com.av123.video.data.repository.watchDayKey
import com.av123.video.data.source.GuruParsers
import com.av123.video.data.source.GuruWrongIpException
import com.av123.video.data.source.RelatedPaginationMeta
import com.av123.video.data.source.SiteCapabilities
import com.av123.video.data.source.StreamProtocol
import com.av123.video.data.source.TpdbProfile
import com.av123.video.data.source.VideoCodeNormalizer
import com.av123.video.data.source.isLtxActressAvatarUrl
import com.av123.video.data.source.isPreferred123ActressAvatarUrl
import com.av123.video.data.tpdb.JavTpdbAutoEnricher
import com.av123.video.data.tpdb.TpdbGender
import com.av123.video.data.tpdb.WesternTpdbAutoEnricher
import com.av123.video.ui.util.AppLog
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

/** 用缓存地址起播后，等这么久还没进 READY 就判定失效并重新抓流（123 缩短至 2.5s，其他站点 3s） */
private const val CACHED_PLAYBACK_TIMEOUT_123_MS = 2_500L
private const val CACHED_PLAYBACK_TIMEOUT_DEFAULT_MS = 3_000L
private const val SILENT_VALIDATION_TIMEOUT_MS = 4_000L

internal fun cachedPlaybackTimeoutMs(siteId: String): Long =
    if (siteId.trim().ifBlank { DEFAULT_SITE_ID } == DEFAULT_SITE_ID) {
        CACHED_PLAYBACK_TIMEOUT_123_MS
    } else {
        CACHED_PLAYBACK_TIMEOUT_DEFAULT_MS
    }

/** 手动封面操作反馈事件（由页面映射为对应 Snackbar 文案） */
enum class CoverActionFeedback {
    REPLACING,
    REPLACED,
    FALLBACK_LTX,
    REPLACE_FAILED,
    RESTORED,
    RESTORE_FAILED
}

/**
 * 进度落盘出口：生产实现走 MediaCache + HistoryRepository，单元测试可注入假实现计数，
 * 无需 Robolectric 或 Android 文件系统即可覆盖门槛与阻塞语义。
 */
internal interface PlaybackProgressSink {
    fun saveEpisodeProgress(videoKey: String, episodeIndex: Int, positionMs: Long, durationMs: Long)
    suspend fun hasHistoryEntry(videoId: String, siteId: String): Boolean
    suspend fun updateHistory(
        video: Video,
        positionMs: Long,
        durationMs: Long,
        episodeIndex: Int
    )
}

@OptIn(UnstableApi::class)
private class DefaultPlaybackProgressSink(
    private val context: Context?,
    private val historyRepository: HistoryRepository
) : PlaybackProgressSink {
    override fun saveEpisodeProgress(
        videoKey: String,
        episodeIndex: Int,
        positionMs: Long,
        durationMs: Long
    ) {
        if (context != null) {
            MediaCache.saveEpisodeProgress(context, videoKey, episodeIndex, positionMs, durationMs)
        }
    }

    override suspend fun hasHistoryEntry(videoId: String, siteId: String): Boolean =
        historyRepository.hasRecord(videoId, siteId)

    override suspend fun updateHistory(
        video: Video,
        positionMs: Long,
        durationMs: Long,
        episodeIndex: Int
    ) {
        historyRepository.updateProgress(video, positionMs, durationMs, episodeIndex)
    }
}

/** 播放进度写回时的位置归一化：播完回到 0，其余钳到非负 */
internal fun resolvePersistedPosition(positionMs: Long, durationMs: Long): Long =
    if (durationMs > 0L && positionMs >= durationMs) 0L else positionMs.coerceAtLeast(0L)

/**
 * 选集切换进度状态机（纯逻辑，便于单测）：
 * - 切集前必须先同步上报旧集当前帧，此时选集下标与代次尚未推进，进度仍绑定旧集；
 * - 切换提交时递增代次（epoch），旧播放器 onDispose 晚到的进度回调因代次过期被拒绝；
 * - 未携带代次的旧调用（epoch == null）保持兼容，一律接受。
 */
internal class EpisodeSwitchStateMachine(
    initialEpisodeIndex: Int = 0,
    initialEpoch: Int = 0
) {
    var currentEpisodeIndex: Int = initialEpisodeIndex
        private set
    var currentEpoch: Int = initialEpoch
        private set

    /**
     * 执行一次切集。同集/越界返回 false，不上报也不变更状态。
     * [reportCurrentProgress] 在推进下标/代次之前同步调用；[onEpisodeChanged] 在其后执行。
     */
    fun switchEpisode(
        targetEpisodeIndex: Int,
        episodeCount: Int,
        reportCurrentProgress: () -> Unit,
        onEpisodeChanged: () -> Unit
    ): Boolean {
        if (targetEpisodeIndex !in 0 until episodeCount) return false
        if (targetEpisodeIndex == currentEpisodeIndex) return false
        reportCurrentProgress()
        currentEpisodeIndex = targetEpisodeIndex
        currentEpoch += 1
        onEpisodeChanged()
        return true
    }

    /** 携带代次的进度回调必须等于当前代次；未携带代次（旧调用）保持兼容 */
    fun acceptsProgress(epoch: Int?): Boolean = epoch == null || epoch == currentEpoch
}

/**
 * 抓流回调代次门控（纯逻辑，便于单测）：携带 epoch 的回调必须等于当前抓流代次，
 * 未携带 epoch 的旧调用保持兼容。
 */
internal fun isCaptureEpochCurrent(currentEpoch: Int, callbackEpoch: Int?): Boolean =
    callbackEpoch == null || callbackEpoch == currentEpoch

@OptIn(UnstableApi::class)
internal class DetailViewModel(
    private val videoRepository: VideoRepository,
    private val historyRepository: HistoryRepository,
    private val favoriteRepository: FavoriteRepository,
    private val videoId: String,
    appContext: Context? = null,
    private val onDiskCacheCommitted: () -> Unit = {},
    private val siteId: String = DEFAULT_SITE_ID,
    private val progressSink: PlaybackProgressSink? = null,
    private val playbackValidator: suspend (url: String, headers: Map<String, String>) -> Boolean = { url, headers ->
        val caps = videoRepository.capabilitiesFor(siteId)
        PlaybackValidator.isPlayable(
            url = url,
            headers = headers,
            timeoutMs = caps.validationTimeoutMs,
            streamProtocol = caps.streamProtocol
        )
    },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val manualCoverRepository: ManualCoverRepository? = null,
    private val westernTpdbEnricher: WesternTpdbAutoEnricher? = null,
    private val javTpdbEnricher: JavTpdbAutoEnricher? = null,
    private val tpdbTokenProvider: () -> String = { "" },
    private val guruTpdbAutoEnrichEnabledProvider: () -> Boolean = { true },
    private val offlineMp4SourceProvider: ((storageKey: String, episodeIndex: Int) -> PlaybackSource?)? = null,
    private val offlineMp4SnapshotProvider: ((storageKey: String) -> Pair<Int, Video>?)? = null,
    private val defaultVideoQualityProvider: () -> DefaultVideoQuality = { DefaultVideoQuality.HIGHEST }
) : ViewModel() {

    private data class PendingProgress(
        val episodeIndex: Int,
        val positionMs: Long,
        val durationMs: Long,
        val version: Long
    )

    private val context = appContext?.applicationContext
    private val sink: PlaybackProgressSink =
        progressSink ?: DefaultPlaybackProgressSink(context, historyRepository)
    private val normalizedSiteId = siteId.trim().ifBlank { DEFAULT_SITE_ID }
    val siteCapabilities: SiteCapabilities = videoRepository.capabilitiesFor(normalizedSiteId)
    private val storageVideoKey = MediaCache.storageKey(normalizedSiteId, videoId)

    /** 独立空间 WESTERN 创作者性别判定表（key = chip.path）；未判定者不入进度条头像避免闪男性头像 */
    private val _creatorGenders = MutableStateFlow<Map<String, TpdbGender>>(emptyMap())
    val creatorGenders: StateFlow<Map<String, TpdbGender>> = _creatorGenders.asStateFlow()

    /** 全站创作者 TPDB 出生日期表（key = chip.path, value = yyyy-MM-dd），结合影片日期实时计算演出时年龄 */
    private val _creatorBirthdays = MutableStateFlow<Map<String, String>>(emptyMap())
    val creatorBirthdays: StateFlow<Map<String, String>> = _creatorBirthdays.asStateFlow()

    @Volatile
    private var creatorRowInteracting = false
    @Volatile
    private var pendingCreatorReorder = false
    @Volatile
    private var autoRefreshed403ThisAttempt = false
    private var westernTpdbJob: Job? = null
    private var javTpdbJob: Job? = null

    private val _video = MutableStateFlow<Video?>(null)
    val video: StateFlow<Video?> = _video.asStateFlow()

    /** 手动替换/恢复封面操作进行中，用于忽略重复点击 */
    private val _coverActionInFlight = MutableStateFlow(false)
    val coverActionInFlight: StateFlow<Boolean> = _coverActionInFlight.asStateFlow()

    /** 菜单是否显示「恢复默认封面」：仅存在非 ltx_fallback 的真实外部替换记录时为 true */
    private val _canRestoreManualCover = MutableStateFlow(false)
    val canRestoreManualCover: StateFlow<Boolean> = _canRestoreManualCover.asStateFlow()

    /** 手动封面操作反馈事件，由页面统一转成 Snackbar 提示 */
    private val _coverActionFeedback = MutableSharedFlow<CoverActionFeedback>(extraBufferCapacity = 4)
    val coverActionFeedback: SharedFlow<CoverActionFeedback> = _coverActionFeedback.asSharedFlow()

    /** 当前视频是否已收藏，收藏列表变化（其他页面取消收藏）时自动同步 */
    val isFavorite: StateFlow<Boolean> = favoriteRepository.favoriteKeys
        .map { it.contains(normalizedSiteId to videoId) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = false
        )

    private val _isLoading = MutableStateFlow(true)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    /**
     * 详情首屏加载错误（无列表缓存可展示时）：UI 显示整屏错误 + 重试；
     * 有缓存时不会置位（页面照常渲染缓存，错误经全局 Snackbar 提示）。
     */
    private val _loadError = MutableStateFlow<AppError?>(null)
    val loadError: StateFlow<AppError?> = _loadError.asStateFlow()

    /** WebView 拦截到的真实播放地址（m3u8 + 请求头）；null 表示尚未解析到 */
    private val _playback = MutableStateFlow<PlaybackSource?>(null)
    val playback: StateFlow<PlaybackSource?> = _playback.asStateFlow()

    /** 上次播放位置（ms）：实时写回，供新页面/切集读取最新进度 */
    private val _resumePositionMs = MutableStateFlow(0L)
    val resumePositionMs: StateFlow<Long> = _resumePositionMs.asStateFlow()

    /**
     * 起播位置快照（ms）：仅在 init 读历史与手动切集时更新。
     * UI 用它作 seek/prefetch 起点，避免实时 resumePositionMs 每次上报都触发重复 seek 与重抓。
     */
    private val _startPositionMs = MutableStateFlow(0L)
    val startPositionMs: StateFlow<Long> = _startPositionMs.asStateFlow()

    /**
     * 播放器是否已挂起过（封面点击起播 / autoPlay 排队命中）：状态放在 VM，
     * 让 push 演员页/标签页再返回后仍能接回播放器，而不是只剩封面。
     * 注意与起播看门狗 [markPlaybackStarted] 是两件事，不要合并。
     */
    private val _playbackStarted = MutableStateFlow(false)
    val playbackStarted: StateFlow<Boolean> = _playbackStarted.asStateFlow()

    fun markPlaybackStartedState(started: Boolean) {
        _playbackStarted.value = started
    }

    /** 历史记录里上次停留的选集下标（0 起）；详情到达后据此自动切回该集 */
    private var resumeEpisodeIndex = 0
    /** 是否命中过已有观看历史（用于区分「新打开视频按默认清晰度」与「续播历史档位」） */
    private var hasSavedHistoryRecord = false

    /** 本会话内每集最后停留的位置：换回看过的集时从那里续播，而不是从头开始 */
    private val episodePositions = mutableMapOf<Int, Long>()

    /** 当前选中的选集下标（0 起）；切换后驱动抓流目标页与播放器换源 */
    private val _selectedEpisodeIndex = MutableStateFlow(0)
    val selectedEpisodeIndex: StateFlow<Int> = _selectedEpisodeIndex.asStateFlow()

    /** 选集代次（epoch）：每次切集递增，播放器进度回调携带它，用于丢弃旧实例迟到回调 */
    private val _playbackEpoch = MutableStateFlow(0)
    val playbackEpoch: StateFlow<Int> = _playbackEpoch.asStateFlow()

    /** 选集切换与进度代次状态机：保证“先上报旧集 → 再切换并递增代次”的顺序 */
    private val episodeSwitchState = EpisodeSwitchStateMachine()

    /** 解析是否已失败（嵌入页/详情页均超时或主帧加载失败）；失败后展示重试入口 */
    private val _resolveFailed = MutableStateFlow(false)
    val resolveFailed: StateFlow<Boolean> = _resolveFailed.asStateFlow()

    /** 最近一次解析/抓流失败的诊断日志，供封面失败态展示具体原因与一键复制 */
    private val _resolveError = MutableStateFlow<DiagnosticLogEntry?>(null)
    val resolveError: StateFlow<DiagnosticLogEntry?> = _resolveError.asStateFlow()

    /**
     * 拦截 WebView 的代次：每次重试 +1，作为 DisposableEffect 的 key，
     * 变化时旧 WebView 销毁、新 WebView 重新加载播放页抓流
     */
    private val _captureEpoch = MutableStateFlow(0)
    val captureEpoch: StateFlow<Int> = _captureEpoch.asStateFlow()

    /** 站点直解播放源进行中标记：为 true 时暂不挂载无头 WebView */
    private val _directResolvePending = MutableStateFlow(false)
    val directResolvePending: StateFlow<Boolean> = _directResolvePending.asStateFlow()

    /** 本地缓存起播后链接已失效时，在后台静默挂载 WebView 抓新源而不中断当前播放 */
    private val _silentBackgroundCapture = MutableStateFlow(false)
    val silentBackgroundCapture: StateFlow<Boolean> = _silentBackgroundCapture.asStateFlow()
    private var awaitingSilentReplacement = false
    private var silentValidationJob: Job? = null

    private var directResolveJob: Job? = null
    private var crossSiteEnrichJob: Job? = null
    private var actressAvatarEnrichJob: Job? = null
    private var relatedEnrichJob: Job? = null

    /**
     * 缓存播放地址的起播兜底：用缓存地址起播后若迟迟进不了 READY，
     * 说明这条 m3u8 已失效（站点签名/防盗链），作废缓存并重新抓流。
     */
    private var cachedPlaybackWatchdog: Job? = null

    /**
     * 详情页“相关推荐”当前**可见**的卡片（完整池的第一页，点“加载更多”就地追加）。
     * 独立 state、不写入 Video/历史 JSON；解析失败保持空列表，UI 整区隐藏。
     */
    private val _related = MutableStateFlow<List<Video>>(emptyList())
    val related: StateFlow<List<Video>> = _related.asStateFlow()

    /** 完整推荐池（全部落盘），可见列表只是它的前 N 条，展开纯本地切片、不再请求网络 */
    private var allRelated: List<Video> = emptyList()
    private var visibleRelatedCount = 0

    /** 是否还有未展示的推荐（控制“加载更多”按钮显隐，兼顾本地切片与远端分页） */
    private val _canLoadMoreRelated = MutableStateFlow(false)
    val canLoadMoreRelated: StateFlow<Boolean> = _canLoadMoreRelated.asStateFlow()

    /** 远端相关推荐加载中状态 */
    private val _relatedLoadingMore = MutableStateFlow(false)
    val relatedLoadingMore: StateFlow<Boolean> = _relatedLoadingMore.asStateFlow()

    private var relatedPaginationMeta: RelatedPaginationMeta? = null
    private var relatedRemoteOffset: Int = 0
    private var relatedHasMoreRemote: Boolean = false
    private var relatedLoadMoreJob: Job? = null

    /** 推荐提取是否仍在进行（无头 WebView 加载/轮询窗口内显示骨架，结束置 false） */
    private val _relatedLoading = MutableStateFlow(true)
    val relatedLoading: StateFlow<Boolean> = _relatedLoading.asStateFlow()

    /** 相关推荐加载是否已收尾（静态推荐/空白地址/WebView 回调），用于回调幂等守卫 */
    @Volatile
    private var relatedLoadFinished = false

    /** 最近一次已受理的相关推荐 HTML，避免重复相同 html 触发重复解析 */
    private var lastRelatedHtml: String? = null

    /** 按需拉取视频英/日文标题的加载与失败态（用于长按复制弹窗） */
    private val _localeTitleLoading = MutableStateFlow<String?>(null)
    val localeTitleLoading: StateFlow<String?> = _localeTitleLoading.asStateFlow()

    private val _localeTitleFailed = MutableStateFlow<Set<String>>(emptySet())
    val localeTitleFailed: StateFlow<Set<String>> = _localeTitleFailed.asStateFlow()

    /**
     * 当前播放地址是否来自仓库缓存。命中缓存时不再创建抓流 WebView；
     * 若缓存地址播放失败（签名过期等），需剔除缓存并回退为重新抓流。
     */
    private var playbackFromCache = false
    private var hasStartedPlayback = false

    // —— 观看时长统计（墙钟口径，仅播放器 isPlaying 期间由 UI 回调增量）——
    // 累加 / 跨午夜结算 / 批量落库的规则都在 WatchTimeAccumulator 里（纯逻辑，有单测覆盖）
    private val watchTime = WatchTimeAccumulator(
        currentDay = ::watchDayKey,
        flush = { day, ms -> historyRepository.addPlayTimeAsync(day, ms) }
    )

    /** 观看历史（10s）与闪存缓存（60s）写入门槛状态机 */
    private val thresholdTracker = WatchThresholdTracker(
        initialHistoryCommitted = false,
        initialDiskCacheCommitted = context?.let {
            if (siteCapabilities.streamProtocol == StreamProtocol.PROGRESSIVE_MP4) {
                Mp4RangeCache.peekDiskCacheUnlocked(storageVideoKey)
            } else {
                MediaCache.isVideoDiskCacheUnlocked(it, storageVideoKey)
            }
        } == true
    )
    private val progressVersion = AtomicLong(0L)
    private var latestPlaybackProgress: PendingProgress? = null
    private var pendingHistoryCommit = false
    private var pendingDiskMetaUpdate = false

    /**
     * 进度写回专用作用域：单线程 IO 保证按提交顺序落库（旧位置不会覆盖新位置），
     * 且不挂在 viewModelScope 上，onCleared 之后的导航离开路径仍能写完。
     */
    private val persistScope = CoroutineScope(SupervisorJob() + ioDispatcher.limitedParallelism(1))

    /** 本会话已确认写入过历史行；避免每次落盘都全表扫描查 hasEntry */
    private var historyEntryKnown = false

    init {
        val listCached = videoRepository.getCachedVideo(videoId, normalizedSiteId)
        val initialMp4Fallback = offlineMp4SnapshotProvider?.invoke(storageVideoKey)
        val offlineSnapshot = context?.let { MediaCache.getOfflineVideoSnapshot(it, storageVideoKey) }
            ?: initialMp4Fallback?.second
        val initialVideo = if (listCached == null) {
            offlineSnapshot
        } else {
            CoverUrlPolicy.mergePreferBetterCover(listCached, offlineSnapshot)
        }
        val resolvedInitial = initialVideo
        _video.value = resolvedInitial
        refreshCanRestoreManualCover(resolvedInitial)
        initialVideo?.let { initial ->
            if (CoverCacheManager.isStandard123Cover(initial)) {
                preloadHighResCover(initial)
            }
        }
        context?.let { ctx ->
            MediaCache.getSavedEpisodeProgress(ctx, storageVideoKey).forEach { (epIdx, prog) ->
                if (prog.durationMs > 0L) {
                    val ended = prog.positionMs >= prog.durationMs
                    episodePositions[epIdx] = if (ended) 0L else prog.positionMs.coerceAtLeast(0L)
                }
            }
        }
        val initialPlayback = resolveInitialPlaybackSource(episodeIndex = 0)
            ?: initialMp4Fallback?.let { (mp4EpIdx, _) ->
                offlineMp4SourceProvider?.invoke(storageVideoKey, mp4EpIdx)?.also {
                    episodeSwitchState.switchEpisode(
                        targetEpisodeIndex = mp4EpIdx,
                        episodeCount = maxOf(initialVideo?.episodes?.size ?: 0, mp4EpIdx + 1),
                        reportCurrentProgress = {}
                    ) {
                        _selectedEpisodeIndex.value = mp4EpIdx
                        _playbackEpoch.value = episodeSwitchState.currentEpoch
                    }
                }
            }
        initialPlayback?.let { cached ->
            _playback.value = cached
            playbackFromCache = true
            scheduleSilentCacheValidation(episodeIndex = _selectedEpisodeIndex.value, source = cached)
        }
        viewModelScope.launch {
            if (siteCapabilities.streamProtocol == StreamProtocol.PROGRESSIVE_MP4 &&
                !thresholdTracker.diskCacheCommitted
            ) {
                val ctx = context
                if (ctx != null) {
                    val unlocked = withContext(ioDispatcher) {
                        Mp4RangeCache.isDiskCacheUnlocked(ctx, storageVideoKey)
                    }
                    if (unlocked) thresholdTracker.markDiskCacheCommitted()
                }
            }
            val saved = historyRepository.getSavedProgress(videoId, normalizedSiteId)
            _resumePositionMs.value = saved.positionMs
            _startPositionMs.value = saved.positionMs
            resumeEpisodeIndex = saved.episodeIndex
            hasSavedHistoryRecord = saved.positionMs > 0L || saved.episodeIndex > 0
            loadDetailOnce()
        }
    }

    /**
     * 播放器周期性/退出时回传真实播放进度：
     * - 会话内选集位置始终保留以便切集续播；
     * - 仅当真实播放累计达到历史记录门槛（10s）后才写入数据库，避免试看几秒退出产生历史条目；
     * - [epoch] 非空时必须等于当前选集代次且 [episodeIndex] 为当前选集，否则视为旧实例迟到回调丢弃。
     * @return true 表示本次进度被接受，false 表示因代次/选集过期被拒绝
     */
    fun savePlaybackProgress(
        episodeIndex: Int,
        positionMs: Long,
        durationMs: Long,
        epoch: Int? = null
    ): Boolean {
        if (!episodeSwitchState.acceptsProgress(epoch)) return false
        if (epoch != null && episodeIndex != episodeSwitchState.currentEpisodeIndex) return false
        if (episodeIndex >= 0) {
            val savedPosition = resolvePersistedPosition(positionMs, durationMs)
            episodePositions[episodeIndex] = savedPosition
            latestPlaybackProgress = PendingProgress(
                episodeIndex,
                positionMs,
                durationMs,
                progressVersion.incrementAndGet()
            )
            // 实时位置写回：新页面/切集读到的是最后一次上报，而不是 init 时的快照
            _resumePositionMs.value = savedPosition
            // 分片进度是"该版本看到哪"的元数据，不受 60s 转存门槛约束（#12 关键修复）
            sink.saveEpisodeProgress(storageVideoKey, episodeIndex, positionMs, durationMs)
        }
        // 历史行仍保留 5s 反垃圾门槛；门槛只拦"新建历史行"，不拦"更新已有进度"
        if (!thresholdTracker.historyCommitted) return true
        val video = _video.value ?: run {
            pendingHistoryCommit = true
            return true
        }
        historyEntryKnown = true
        enqueuePersist {
            sink.updateHistory(video, positionMs, durationMs, episodeIndex)
        }
        return true
    }

    /**
     * 播放器墙钟增量回调（仅 isPlaying 且无错误期间）：暂停/缓冲/seek 不计时。
     * 内存累计到约 30s 批量落库；同时驱动 10s 历史记录与 60s 闪存缓存转存门槛。
     */
    fun onPlayingElapsed(deltaMs: Long) {
        if (deltaMs <= 0L) return
        watchTime.add(deltaMs)

        val advance = thresholdTracker.onElapsed(
            deltaMs = deltaMs,
            allowDiskCommit = !MediaCache.isMemoryOnlySegmentCacheEnabled()
        )
        if (advance.shouldCommitHistory) {
            commitHistoryNow()
        }
        if (advance.shouldCommitDiskCache) {
            commitDiskCacheNow()
        }
    }

    private fun commitHistoryNow() {
        val video = _video.value
        if (video == null) {
            pendingHistoryCommit = true
            return
        }
        pendingHistoryCommit = false
        historyEntryKnown = true
        val latest = latestPlaybackProgress
        enqueuePersist {
            if (latest != null) {
                // updateProgress 本身就是 upsert：行不存在会新建，行存在则原地更新。
                // 旧写法先 addRecord 再 updateProgress，等于对同一行做两轮
                // get + upsert + trim()，而 trim() 里的 COUNT(*) 是全表统计，
                // 每次跨门槛都白做一半工作，还会写入两个不同的 watchedAt。
                historyRepository.updateProgress(
                    video,
                    latest.positionMs,
                    latest.durationMs,
                    latest.episodeIndex
                )
            } else {
                // 还没有任何进度回调（刚打开、尚未起播）：只建历史行占位，不伪造 0/0 进度。
                historyRepository.addRecord(video)
            }
        }
    }

    private fun commitDiskCacheNow() {
        val ctx = context ?: return
        if (MediaCache.isMemoryOnlySegmentCacheEnabled()) return
        if (siteCapabilities.streamProtocol == StreamProtocol.PROGRESSIVE_MP4) {
            viewModelScope.launch(ioDispatcher) {
                Mp4RangeCache.unlockDiskCache(ctx, storageVideoKey)
            }
            return
        }
        val video = _video.value
        if (video == null) pendingDiskMetaUpdate = true
        val ep = _selectedEpisodeIndex.value
        val source = _playback.value
        val meta = MediaCacheVideoMeta(
            videoId = storageVideoKey,
            episodeIndex = ep,
            title = video?.title.orEmpty(),
            code = video?.code.orEmpty(),
            coverUrl = video?.coverUrl.orEmpty()
        )
        viewModelScope.launch {
            MediaCache.unlockAndCommitStaging(
                context = ctx,
                videoId = storageVideoKey,
                videoMeta = meta,
                fallbackSource = source
            )
            latestPlaybackProgress?.let { prog ->
                MediaCache.saveEpisodeProgress(
                    ctx,
                    storageVideoKey,
                    prog.episodeIndex,
                    prog.positionMs,
                    prog.durationMs
                )
            }
            onDiskCacheCommitted()
        }
    }

    /** 手动锁定缓存或离线下载触发时同步标记已解锁，避免重复触发 60s 转存 */
    fun markDiskCacheCommitted() {
        thresholdTracker.markDiskCacheCommitted()
    }

    /**
     * 立即持久化当前进度（离开 / 暂停 / 切版本 / 低内存共用同一条无差异通道）。
     *
     * - 分片进度：去掉 60s 转存门槛，只受 MediaCache 自身的解锁态约束（它是元数据，不是历史行）；
     * - 历史行：门槛只拦"新建"，已有历史行或已跨过 5s 门槛一律无条件更新；
     * - [blocking] 为 true 时向同一条串行队列提交任务并同步等待完成，避免 pop 时
     *   [viewModelScope] 取消导致丢写，也不绕过队列与旧写入并发乱序。
     *
     * 注意：唯一允许在主线程传 `blocking = true` 的调用点是 [onCleared]（须在
     * `MediaCache.clearMemoryStagingIfLocked` 之前完成）；禁止新增主线程阻塞调用点，
     * 也不要加超时提前返回（否则会与暂存清理产生竞态）。
     */
    fun persistProgressNow(blocking: Boolean = false) {
        // 切后台 / 低内存 / 离开前先把内存中未满 30s 阈值的观看时长一并刷盘
        watchTime.flushNow()
        // 从未收到过播放器进度回调（复播后未 READY / 秒退）：没有任何新进度可写。
        // 旧实现会用 position=_resumePositionMs、duration=0 伪造一条写入，一旦 init
        // 的读历史协程还没跑完，position 就是 0，这条历史会同时被「继续观看」的
        // positionMs>0 与 durationMs>0 两道门槛过滤掉，表现为记录凭空丢失。
        val progress = latestPlaybackProgress ?: return
        if (blocking) {
            // onCleared / 切版本在主线程序列里，DB 或文件异常不能冒泡到主线程；
            // 提交到 persistScope 后等待排空，保证此前入队的旧写入不会在本写入之后覆盖。
            runCatching {
                runBlocking {
                    enqueuePersist { persistProgressSuspend(progress) }.join()
                }
            }
        } else {
            // 单线程 IO + 常驻 scope：既不随 viewModelScope 取消（覆盖 onCleared 与导航离开），
            // 又保证多次写回按提交顺序串行执行，避免旧位置覆盖新位置。
            enqueuePersist { persistProgressSuspend(progress) }
        }
    }

    /**
     * 挂起版立即持久化：与 [persistScope] 共用同一条单线程 IO 串行队列，
     * 供切版本等需要等待落盘完成再导航的协程路径调用，不阻塞主线程。
     */
    suspend fun persistProgressNowSuspend() {
        // 同上：即使没有播放进度可写，也要把待落盘的观看时长刷出
        watchTime.flushNow()
        val progress = latestPlaybackProgress ?: return
        enqueuePersist { persistProgressSuspend(progress) }.join()
    }

    /** 所有进度/历史落盘统一入队到单线程 [persistScope]，保证提交顺序串行执行 */
    private fun enqueuePersist(task: suspend () -> Unit): Job =
        persistScope.launch {
            runCatchingCancellable { task() }
        }

    private suspend fun persistProgressSuspend(progress: PendingProgress) {
        // 队列中滞后的旧快照已被更新进度取代时直接丢弃，避免覆盖更新位置
        if (progress.version < progressVersion.get()) return
        if (progress.durationMs > 0L) {
            sink.saveEpisodeProgress(
                storageVideoKey,
                progress.episodeIndex,
                progress.positionMs,
                progress.durationMs
            )
        }
        val video = _video.value ?: return
        // 门槛只拦"新建历史行"：已有历史行一律更新
        if (!thresholdTracker.historyCommitted && !historyEntryKnown &&
            !sink.hasHistoryEntry(videoId, normalizedSiteId)
        ) {
            return
        }
        historyEntryKnown = true
        sink.updateHistory(
            video,
            progress.positionMs,
            progress.durationMs,
            progress.episodeIndex
        )
    }

    override fun onCleared() {
        // 必须在 clearMemoryStagingIfLocked 之前同步完成，否则分片进度写不进已清理的暂存（内部会顺带刷盘 watchTime）
        persistProgressNow(blocking = true)
        context?.let { MediaCache.clearMemoryStagingIfLocked(it, storageVideoKey) }
    }

    /** 单元测试收尾专用：取消并等待 viewModelScope 内协程退出，避免与 Dispatchers.resetMain() 并发竞争 */
    internal fun clearForTest() {
        onCleared()
        runBlocking {
            viewModelScope.coroutineContext[Job]?.cancelAndJoin()
        }
        persistScope.cancel()
    }

    /** 单元测试辅助：等待相关推荐封面补全协程完整收尾（含缓存回写），避免与后续 loadMore 并发竞争 */
    internal suspend fun awaitRelatedCoverEnrichmentForTest() {
        relatedEnrichJob?.join()
    }

    /** 标记已点击播放：若当前命中缓存地址且未走本地分片缓存，启动起播兜底看门狗 */
    fun markPlaybackStarted() {
        hasStartedPlayback = true
        val current = _playback.value
        val epIdx = _selectedEpisodeIndex.value
        if (playbackFromCache && current != null && !hasLocalCachedSegmentsAtCurrentPosition(epIdx)) {
            startCachedPlaybackWatchdog(epIdx, current.url)
        }
    }

    /** 拉取（或重试拉取）详情数据；成功后补全页面 */
    fun loadDetail() {
        relatedLoadFinished = false
        lastRelatedHtml = null
        _relatedLoading.value = true
        viewModelScope.launch { loadDetailOnce() }
    }

    /** 按需拉取指定语种（`"en"` / `"ja"`）视频标题（已缓存则零请求直接返回） */
    fun ensureLocaleTitle(locale: String) {
        if (!siteCapabilities.supportsMultilingualTitle) return
        val normLocale = locale.trim().lowercase()
        if (normLocale != "en" && normLocale != "ja") return
        val current = _video.value ?: return
        val alreadyHas = when (normLocale) {
            "en" -> current.englishTitle.isNotBlank()
            "ja" -> current.japaneseTitle.isNotBlank()
            else -> false
        }
        if (alreadyHas || _localeTitleLoading.value == normLocale) return
        viewModelScope.launch {
            _localeTitleLoading.value = normLocale
            _localeTitleFailed.value = _localeTitleFailed.value - normLocale
            val updated = videoRepository.fetchLocaleTitle(current, normLocale)
            if (updated != null) {
                applyEnrichedVideoUpdate { cur ->
                    if (cur.id != updated.id || cur.siteId != updated.siteId) cur
                    else cur.copy(
                        englishTitle = updated.englishTitle.ifBlank { cur.englishTitle },
                        japaneseTitle = updated.japaneseTitle.ifBlank { cur.japaneseTitle }
                    )
                }
                val stillMissing = when (normLocale) {
                    "en" -> updated.englishTitle.isBlank()
                    "ja" -> updated.japaneseTitle.isBlank()
                    else -> true
                }
                if (stillMissing) {
                    _localeTitleFailed.value = _localeTitleFailed.value + normLocale
                }
            } else {
                _localeTitleFailed.value = _localeTitleFailed.value + normLocale
            }
            if (_localeTitleLoading.value == normLocale) {
                _localeTitleLoading.value = null
            }
        }
    }

    private suspend fun loadDetailOnce() {
        _isLoading.value = true
        _loadError.value = null
        when (val result = videoRepository.getVideo(videoId, normalizedSiteId)) {
            is DetailResult.Success -> {
                applyDetail(result)
                val currentEpIdx = _selectedEpisodeIndex.value
                val currentIsLocalMp4 = isLocalFilePlaybackUrl(_playback.value?.url.orEmpty())
                val savedIndex = resumeEpisodeIndex
                val savedHasLocalMp4 = savedIndex in result.video.episodes.indices &&
                    offlineMp4SourceProvider?.invoke(storageVideoKey, savedIndex) != null
                val targetIndex = when {
                    // 若当前已挂载本地离线 MP4，仅当历史记录对应档位也已离线时才切回，
                    // 避免联网拉取详情后自动切到未下载档位变成在线播放。
                    currentIsLocalMp4 -> {
                        if (savedIndex != currentEpIdx && savedHasLocalMp4) savedIndex else currentEpIdx
                    }
                    savedIndex > 0 && savedIndex < result.video.episodes.size && currentEpIdx == 0 -> savedIndex
                    siteCapabilities.streamProtocol == StreamProtocol.PROGRESSIVE_MP4 &&
                        !hasSavedHistoryRecord &&
                        currentEpIdx == 0 &&
                        result.video.episodes.size > 1 -> {
                        selectPreferredQualityIndex(
                            episodes = result.video.episodes,
                            preference = defaultVideoQualityProvider(),
                            preferredUrlHint = result.video.embedUrl
                        )
                    }
                    else -> currentEpIdx
                }
                if (targetIndex != currentEpIdx) {
                    switchEpisode(targetIndex, keepResumePosition = true)
                } else if (_playback.value == null) {
                    tryResolveDirectPlayback(result.video, currentEpIdx)
                }
                if (result.staleFromDisk) silentRefreshDetail()
            }
            is DetailResult.Failure -> {
                val mp4Fallback = offlineMp4SnapshotProvider?.invoke(storageVideoKey)
                val fallback = result.cached
                    ?: context?.let { MediaCache.getOfflineVideoSnapshot(it, storageVideoKey) }
                    ?: mp4Fallback?.second
                fallback?.let {
                    val mergedFallback = mergePreserveEnrichedFields(it, _video.value)
                    _video.value = mergedFallback
                    scheduleWesternTpdbEnrichment(mergedFallback, allowNetwork = false)
                    refreshCanRestoreManualCover(mergedFallback)
                    if (CoverCacheManager.isStandard123Cover(mergedFallback)) {
                        preloadHighResCover(mergedFallback)
                    }
                    _loadError.value = null
                    finishRelatedLoading()
                    if (pendingHistoryCommit) commitHistoryNow()
                    var epIdx = _selectedEpisodeIndex.value
                    var offlineSource = offlineMp4SourceProvider?.invoke(storageVideoKey, epIdx)
                        ?: context?.let { ctx ->
                            MediaCache.getOfflinePlaybackSource(ctx, storageVideoKey, epIdx)
                        }
                    if (offlineSource == null && mp4Fallback != null) {
                        val mp4Source = offlineMp4SourceProvider?.invoke(storageVideoKey, mp4Fallback.first)
                        if (mp4Source != null) {
                            epIdx = mp4Fallback.first
                            _selectedEpisodeIndex.value = epIdx
                            offlineSource = mp4Source
                        }
                    }
                    if (offlineSource != null && (_playback.value == null || playbackFromCache)) {
                        _playback.value = offlineSource
                        playbackFromCache = true
                    } else if (_playback.value == null) {
                        tryResolveDirectPlayback(it, epIdx)
                    }
                }
                if (fallback == null) {
                    _loadError.value = result.error
                    finishRelatedLoading()
                }
            }
        }
        _isLoading.value = false
    }

    /**
     * 把详情结果写入页面状态：影片主体 + 相关推荐池。
     * 推荐非空时收起骨架并重置为第一页；为空则保留骨架，由无头 WebView 兜底。
     * 静默刷新（池已初始化）时保留用户当前展开的条数，避免列表突然收缩。
     */
    private fun applyDetail(result: DetailResult.Success) {
        val initialWithWesternCache = mergePreserveEnrichedFields(result.video, _video.value)
        _video.value = initialWithWesternCache
        refreshCanRestoreManualCover(initialWithWesternCache)
        if (pendingHistoryCommit) commitHistoryNow()
        if (pendingDiskMetaUpdate) {
            pendingDiskMetaUpdate = false
            commitDiskCacheNow()
        }
        preloadHighResCover(initialWithWesternCache)
        if (result.relatedPagination != null) {
            val isSameRemoteVideo = relatedPaginationMeta?.remoteVideoId == result.relatedPagination.remoteVideoId
            relatedPaginationMeta = result.relatedPagination
            if (!isSameRemoteVideo) {
                relatedRemoteOffset = result.relatedPagination.offset
                relatedHasMoreRemote = result.relatedPagination.remoteVideoId.isNotBlank()
            }
        }
        if (result.relatedStatic.isNotEmpty()) {
            replaceRelated(result.relatedStatic, preserveExpanded = allRelated.isNotEmpty())
            finishRelatedLoading()
            AppLog.d(TAG_RELATED, "相关推荐就位 ${result.relatedStatic.size} 条")
        } else if (initialWithWesternCache.sourcePageUrl.isBlank() ||
            siteCapabilities.streamProtocol == StreamProtocol.PROGRESSIVE_MP4
        ) {
            publishRelated()
            // 无静态推荐且缺少详情页地址或 MP4 站点无 WebView 兜底：立即收尾避免骨架常驻
            finishRelatedLoading()
            AppLog.d(TAG_RELATED, "本次详情无静态推荐且无需 WebView 兜底，结束相关推荐加载")
        } else if (!relatedLoadFinished) {
            AppLog.d(TAG_RELATED, "本次详情无静态推荐，等待无头 WebView 兜底")
        }
        scheduleCrossSiteEnrichment(initialWithWesternCache, allRelated)
        scheduleWesternTpdbEnrichment(initialWithWesternCache)
        scheduleJavTpdbEnrichment(initialWithWesternCache)
    }

    /** 创作者芯片栏交互态同步：用户滑动/点击期间只补头像不重排，结束后立即执行挂起重排 */
    fun setCreatorRowInteracting(interacting: Boolean) {
        creatorRowInteracting = interacting
        if (!interacting && pendingCreatorReorder) {
            pendingCreatorReorder = false
            val current = _video.value ?: return
            val genders = _creatorGenders.value
            if (genders.isEmpty()) return
            val reordered = WesternTpdbAutoEnricher.applyCreatorAvatarsAndOrder(
                video = current,
                avatarsByPath = emptyMap(),
                gendersByPath = genders,
                applyReorder = true
            )
            if (reordered != current) {
                _video.value = reordered
            }
        }
    }

    private fun scheduleWesternTpdbEnrichment(video: Video, allowNetwork: Boolean = true) {
        if (siteCapabilities.tpdbProfile != TpdbProfile.WESTERN) return
        val enricher = westernTpdbEnricher ?: return
        westernTpdbJob?.cancel()
        westernTpdbJob = viewModelScope.launch {
            val localRoom = enricher.applyLocalCacheFromRoom(video)
            if (localRoom.gendersByPath.isNotEmpty()) {
                _creatorGenders.value = _creatorGenders.value + localRoom.gendersByPath
            }
            if (localRoom.birthdaysByPath.isNotEmpty()) {
                _creatorBirthdays.value = _creatorBirthdays.value + localRoom.birthdaysByPath
            }
            val current = _video.value
            if (current != null && current.id == video.id) {
                val updatedLocal = WesternTpdbAutoEnricher.applyCreatorAvatarsAndOrder(
                    video = current,
                    avatarsByPath = localRoom.avatarsByPath,
                    gendersByPath = _creatorGenders.value,
                    applyReorder = !creatorRowInteracting,
                    allowClearEmpty = true
                )
                if (updatedLocal != current) _video.value = updatedLocal
            }
            if (!allowNetwork || !guruTpdbAutoEnrichEnabledProvider()) return@launch
            val token = tpdbTokenProvider().trim()
            if (token.isBlank()) return@launch
            enricher.enrichMissingCreators(
                video = video,
                token = token
            ) { batch ->
                if (batch.birthdaysByPath.isNotEmpty()) {
                    _creatorBirthdays.value = _creatorBirthdays.value + batch.birthdaysByPath
                }
                val nextGenders = if (batch.gendersByPath.isNotEmpty()) {
                    (_creatorGenders.value + batch.gendersByPath).also { _creatorGenders.value = it }
                } else {
                    _creatorGenders.value
                }
                val current = _video.value ?: return@enrichMissingCreators
                val canReorderNow = !creatorRowInteracting
                if (!canReorderNow && nextGenders.isNotEmpty()) {
                    pendingCreatorReorder = true
                }
                val updated = WesternTpdbAutoEnricher.applyCreatorAvatarsAndOrder(
                    video = current,
                    avatarsByPath = batch.avatarsByPath,
                    gendersByPath = nextGenders,
                    applyReorder = canReorderNow
                )
                if (updated != current) {
                    _video.value = updated
                }
            }
        }
    }

    /** 返回详情页时零网络刷新创作者本地生日映射（例如从演员页手动拉取 TPDB 后返回） */
    fun refreshLocalCreatorBirthdays() {
        val current = _video.value ?: return
        viewModelScope.launch {
            when (siteCapabilities.tpdbProfile) {
                TpdbProfile.JAV -> {
                    val enricher = javTpdbEnricher ?: return@launch
                    val localBirthdays = enricher.loadLocalBirthdays(current)
                    if (localBirthdays != _creatorBirthdays.value) {
                        _creatorBirthdays.value = localBirthdays
                    }
                }
                TpdbProfile.WESTERN -> {
                    val enricher = westernTpdbEnricher ?: return@launch
                    val localRoom = enricher.applyLocalCacheFromRoom(current)
                    if (localRoom.birthdaysByPath != _creatorBirthdays.value) {
                        _creatorBirthdays.value = localRoom.birthdaysByPath
                    }
                    val nextGenders = if (localRoom.gendersByPath.isNotEmpty()) {
                        (_creatorGenders.value + localRoom.gendersByPath).also { _creatorGenders.value = it }
                    } else {
                        _creatorGenders.value
                    }
                    val latest = _video.value
                    if (latest != null && latest.id == current.id) {
                        val updated = WesternTpdbAutoEnricher.applyCreatorAvatarsAndOrder(
                            video = latest,
                            avatarsByPath = localRoom.avatarsByPath,
                            gendersByPath = nextGenders,
                            applyReorder = !creatorRowInteracting,
                            allowClearEmpty = true
                        )
                        if (updated != latest) {
                            _video.value = updated
                        }
                    }
                }
            }
        }
    }

    private fun scheduleJavTpdbEnrichment(video: Video) {
        if (siteCapabilities.tpdbProfile != TpdbProfile.JAV) return
        val enricher = javTpdbEnricher ?: return
        javTpdbJob?.cancel()
        javTpdbJob = viewModelScope.launch {
            val localBirthdays = enricher.loadLocalBirthdays(video)
            if (localBirthdays.isNotEmpty()) {
                _creatorBirthdays.value = _creatorBirthdays.value + localBirthdays
            }
            if (!guruTpdbAutoEnrichEnabledProvider()) return@launch
            val token = tpdbTokenProvider().trim()
            if (token.isBlank()) return@launch
            enricher.enrichMissingCreators(
                video = video,
                token = token
            ) { fetched ->
                if (fetched.isNotEmpty()) {
                    _creatorBirthdays.value = _creatorBirthdays.value + fetched
                }
            }
        }
    }

    /** 结束相关推荐加载态并标记完成，后续迟到回调一律幂等忽略 */
    private fun finishRelatedLoading() {
        relatedLoadFinished = true
        if (_relatedLoading.value) _relatedLoading.value = false
    }

    private fun preloadHighResCover(video: Video) {
        val appCtx = context ?: return
        val coverUrl = video.coverUrl
        if (coverUrl.isBlank()) return
        // 详情页封面始终以 s800 预热进 Coil 缓存，完成后自动清理卡片图/LTX 旧缓存并升级离线封面
        runCatching {
            val request = CoverCacheManager.buildHighResImageRequest(
                context = appCtx,
                rawCoverUrl = coverUrl,
                fallbackCoverUrl = video.fallbackCoverUrl,
                codeOrId = video.code.ifBlank { video.id },
                isStandard123 = CoverCacheManager.isStandard123Cover(video),
                placeholderCardUrl = CoverUrlPolicy.toCardResolutionUrl(coverUrl),
                crossfadeMs = 0,
                isManualCover = video.isManualCover
            )
            coil.Coil.imageLoader(appCtx).enqueue(request)
        }
    }

    private fun scheduleCrossSiteEnrichment(video: Video, related: List<Video>) {
        crossSiteEnrichJob?.cancel()
        crossSiteEnrichJob = viewModelScope.launch {
            val enriched = videoRepository.enrichCrossSite(video, allRelated.ifEmpty { related })
            applyEnrichedVideoUpdate { current ->
                mergeCrossSiteFields(current = current, enriched = enriched)
            }
        }
        scheduleActressAvatarEnrichment(video, related)
        scheduleRelatedCoverEnrichment(
            related = related,
            maxCount = visibleRelatedCount.coerceAtLeast(DetailRepository.RELATED_PAGE_SIZE)
        )
    }

    private fun scheduleActressAvatarEnrichment(video: Video, related: List<Video>) {
        actressAvatarEnrichJob?.cancel()
        actressAvatarEnrichJob = viewModelScope.launch {
            videoRepository.enrichActressAvatars(
                video = video,
                related = allRelated.ifEmpty { related }
            ) { updated ->
                applyEnrichedVideoUpdate { current ->
                    mergeAvatarFields(current = current, enriched = updated)
                }
            }
        }
    }

    private suspend fun applyEnrichedVideoUpdate(transform: (Video) -> Video) {
        val current = _video.value ?: return
        val updated = transform(current)
        if (updated == current) return
        _video.value = updated
        if (updated.coverUrl != current.coverUrl) {
            preloadHighResCover(updated)
        }
        context?.let { ctx ->
            withContext(Dispatchers.IO) {
                val pinned = MediaCache.isVideoPinned(ctx, storageVideoKey)
                val unlocked = pinned || MediaCache.isVideoDiskCacheUnlocked(ctx, storageVideoKey)
                if (unlocked) {
                    MediaCache.saveOfflineVideo(ctx, updated, pinned = pinned)
                }
                if (pinned && updated.coverUrl.isNotBlank() && updated.coverUrl != current.coverUrl) {
                    MediaCache.ensureOfflineCoversCached(
                        context = ctx,
                        primaryCoverUrl = updated.coverUrl,
                        fallbackCoverUrl = updated.fallbackCoverUrl,
                        normalizedCode = updated.code.ifBlank { updated.id },
                        siteId = updated.siteId,
                        isCoverResolvedFromPeer = updated.isCoverResolvedFromPeer,
                        isManualCover = updated.isManualCover
                    )
                }
            }
        }
    }

    /**
     * 详情页三点菜单「替换封面 / 恢复默认封面」入口：
     * - 仅更新封面相关字段，不重置播放源、进度与选集状态；
     * - 已固定时恢复默认：删除固定记录、清理旧缓存并重新解析默认封面；
     * - 未固定时抓取外部封面：失败时 LTX 条目回退并固定原封面，123 占位条目保持原状。
     */
    fun toggleManualCover() {
        if (_coverActionInFlight.value) return
        val current = _video.value ?: return
        val repository = manualCoverRepository
        if (repository == null) {
            emitCoverFeedback(
                if (_canRestoreManualCover.value) CoverActionFeedback.RESTORE_FAILED
                else CoverActionFeedback.REPLACE_FAILED
            )
            return
        }
        _coverActionInFlight.value = true
        viewModelScope.launch {
            try {
                val normalizedCode = VideoCodeNormalizer.normalizeCode(current.code.ifBlank { current.id })
                val manualRecord = if (normalizedCode.isNotBlank()) repository.lookup(normalizedCode) else null
                if (isRestorableManualRecord(manualRecord)) {
                    restoreDefaultCover(current, repository)
                } else {
                    replaceManualCover(current, repository)
                }
            } finally {
                _coverActionInFlight.value = false
            }
        }
    }

    private fun isRestorableManualRecord(record: ManualCoverEntity?): Boolean =
        record != null && record.source != HornyjavCoverFetcher.SOURCE_LTX_FALLBACK

    private fun refreshCanRestoreManualCover(video: Video?) {
        if (_coverActionInFlight.value) return
        val repository = manualCoverRepository
        if (repository == null || video == null || !video.isManualCover) {
            _canRestoreManualCover.value = false
            return
        }
        val normalizedCode = VideoCodeNormalizer.normalizeCode(video.code.ifBlank { video.id })
        if (normalizedCode.isBlank()) {
            _canRestoreManualCover.value = false
            return
        }
        viewModelScope.launch {
            val record = runCatchingCancellable { repository.lookup(normalizedCode) }.getOrNull()
            if (!_coverActionInFlight.value) {
                _canRestoreManualCover.value = isRestorableManualRecord(record)
            }
        }
    }

    private suspend fun replaceManualCover(current: Video, repository: ManualCoverRepository) {
        val oldCover = current.coverUrl
        val oldFallback = current.fallbackCoverUrl
        emitCoverFeedback(CoverActionFeedback.REPLACING)
        when (val result = repository.replaceCover(current)) {
            is ManualCoverResult.Failed -> {
                _canRestoreManualCover.value = false
                emitCoverFeedback(CoverActionFeedback.REPLACE_FAILED)
            }
            is ManualCoverResult.Replaced -> {
                val newFallback = result.fallbackUrl.trim().ifBlank {
                    oldFallback.trim().takeIf { it.isNotBlank() && it != result.coverUrl }.orEmpty()
                }
                val updated = current.copy(
                    coverUrl = result.coverUrl,
                    fallbackCoverUrl = newFallback,
                    isCoverResolvedFromPeer = false,
                    isManualCover = true
                )
                applyCoverOnlyUpdate(updated, oldCover, oldFallback)
                _canRestoreManualCover.value = true
                emitCoverFeedback(CoverActionFeedback.REPLACED)
            }
            is ManualCoverResult.FallbackLtx -> {
                val newFallback = oldFallback.trim()
                    .takeIf { it.isNotBlank() && it != result.coverUrl }
                    .orEmpty()
                val updated = current.copy(
                    coverUrl = result.coverUrl,
                    fallbackCoverUrl = newFallback,
                    isCoverResolvedFromPeer = false,
                    isManualCover = true
                )
                applyCoverOnlyUpdate(updated, oldCover, oldFallback)
                // 回退固定 LTX 原封面仅用于防止被占位覆盖，不代表外部替换成功，按钮保持「替换封面」便于重试
                _canRestoreManualCover.value = false
                emitCoverFeedback(CoverActionFeedback.FALLBACK_LTX)
            }
        }
    }

    private suspend fun restoreDefaultCover(current: Video, repository: ManualCoverRepository) {
        val oldManualUrl = current.coverUrl
        val oldFallbackUrl = current.fallbackCoverUrl
        repository.restoreDefault(current)
        _canRestoreManualCover.value = false
        val result = runCatchingCancellable {
            videoRepository.refreshDetail(
                videoId = videoId,
                reportFailureSnackbar = false,
                siteId = normalizedSiteId
            )
        }.getOrNull()
        when (result) {
            is DetailResult.Success -> {
                val latest = _video.value ?: current
                val refreshed = result.video
                val updated = latest.copy(
                    coverUrl = refreshed.coverUrl,
                    fallbackCoverUrl = refreshed.fallbackCoverUrl,
                    isCoverResolvedFromPeer = refreshed.isCoverResolvedFromPeer,
                    isManualCover = false
                )
                applyCoverOnlyUpdate(updated, oldManualUrl, oldFallbackUrl)
                emitCoverFeedback(CoverActionFeedback.RESTORED)
            }
            else -> {
                // 刷新失败时固定记录已删除，仍需复位菜单状态并尽量切回旧 fallback 封面
                val latest = _video.value ?: current
                val fallbackRestore = oldFallbackUrl.trim()
                    .takeIf { it.isNotBlank() && it != oldManualUrl.trim() }
                val updated = latest.copy(
                    coverUrl = fallbackRestore ?: latest.coverUrl,
                    fallbackCoverUrl = if (fallbackRestore != null) "" else latest.fallbackCoverUrl,
                    isCoverResolvedFromPeer = if (fallbackRestore != null) false else latest.isCoverResolvedFromPeer,
                    isManualCover = false
                )
                applyCoverOnlyUpdate(updated, oldManualUrl, oldFallbackUrl)
                emitCoverFeedback(CoverActionFeedback.RESTORE_FAILED)
            }
        }
    }

    private suspend fun applyCoverOnlyUpdate(updated: Video, oldCover: String, oldFallback: String) {
        val latest = _video.value
        if (latest == null || latest.id != updated.id || latest.siteId != updated.siteId) return
        val merged = latest.copy(
            coverUrl = updated.coverUrl,
            fallbackCoverUrl = updated.fallbackCoverUrl,
            isCoverResolvedFromPeer = updated.isCoverResolvedFromPeer,
            isManualCover = updated.isManualCover
        )
        _video.value = merged
        preloadHighResCover(merged)
        context?.let { ctx ->
            val evictTargets = listOf(oldCover, oldFallback)
                .map { it.trim() }
                .filter { it.isNotBlank() && it != merged.coverUrl && it != merged.fallbackCoverUrl }
                .distinct()
            if (evictTargets.isNotEmpty()) {
                CoverCacheManager.evictCoilEntries(ctx, *evictTargets.toTypedArray())
            }
            withContext(ioDispatcher) {
                val pinned = MediaCache.isVideoPinned(ctx, storageVideoKey)
                val unlocked = pinned || MediaCache.isVideoDiskCacheUnlocked(ctx, storageVideoKey)
                if (unlocked) {
                    MediaCache.saveOfflineVideo(ctx, merged, pinned = pinned)
                }
                if (pinned && merged.coverUrl.isNotBlank()) {
                    MediaCache.ensureOfflineCoversCached(
                        context = ctx,
                        primaryCoverUrl = merged.coverUrl,
                        fallbackCoverUrl = merged.fallbackCoverUrl,
                        normalizedCode = merged.code.ifBlank { merged.id },
                        siteId = merged.siteId,
                        isCoverResolvedFromPeer = merged.isCoverResolvedFromPeer,
                        isManualCover = merged.isManualCover
                    )
                }
            }
        }
    }

    private fun emitCoverFeedback(feedback: CoverActionFeedback) {
        _coverActionFeedback.tryEmit(feedback)
    }

    private fun mergePreserveEnrichedFields(incoming: Video, previous: Video?): Video {
        if (previous == null || previous.id != incoming.id || previous.siteId != incoming.siteId) {
            return incoming
        }
        val withCover = CoverUrlPolicy.mergePreferBetterCover(incoming, previous)
        val withAvatars = mergeAvatarFields(withCover, previous)
        val mergedSynopsis = withAvatars.synopsis.ifBlank { previous.synopsis }
        val mergedVersions = withAvatars.alternateVersions.ifEmpty { previous.alternateVersions }
        val mergedEnTitle = withAvatars.englishTitle.ifBlank { previous.englishTitle }
        val mergedJaTitle = withAvatars.japaneseTitle.ifBlank { previous.japaneseTitle }
        // 静默刷新拉回的是站点原始详情：对端补全的发布日期不能因刷新而消失
        val mergedInfoRows = mergePeerReleaseDateRow(withAvatars.infoRows, previous.infoRows)
        return if (mergedSynopsis == withAvatars.synopsis &&
            mergedVersions == withAvatars.alternateVersions &&
            mergedEnTitle == withAvatars.englishTitle &&
            mergedJaTitle == withAvatars.japaneseTitle &&
            mergedInfoRows === withAvatars.infoRows
        ) {
            withAvatars
        } else {
            withAvatars.copy(
                synopsis = mergedSynopsis,
                alternateVersions = mergedVersions,
                englishTitle = mergedEnTitle,
                japaneseTitle = mergedJaTitle,
                infoRows = mergedInfoRows
            )
        }
    }

    private fun mergeCrossSiteFields(current: Video, enriched: Video): Video {
        if (current.id != enriched.id || current.siteId != enriched.siteId) return current
        val withCover = CoverUrlPolicy.mergePreferBetterCover(current, enriched)
        return withCover.copy(
            alternateVersions = enriched.alternateVersions.ifEmpty { withCover.alternateVersions },
            synopsis = withCover.synopsis.ifBlank { enriched.synopsis },
            // 对端 123av 补全的发布日期：只填空缺，本站已有值一律保留
            infoRows = mergePeerReleaseDateRow(withCover.infoRows, enriched.infoRows)
        )
    }

    private fun mergeAvatarFields(current: Video, enriched: Video): Video {
        if (current.id != enriched.id || current.siteId != enriched.siteId) return current
        val ltxBaseUrl = videoRepository.ltxBaseUrl()
        val avatarsByPath = enriched.infoRows
            .asSequence()
            .flatMap { it.chips.asSequence() }
            .filter { isUsableAvatarUrl(it.avatarUrl) }
            .associate { it.path to it.avatarUrl }
        if (avatarsByPath.isEmpty() || current.infoRows.isEmpty()) return current
        var changed = false
        val updatedRows = current.infoRows.map { row ->
            if (row.chips.isEmpty()) row
            else {
                var rowChanged = false
                val updatedChips = row.chips.map { chip ->
                    val resolved = avatarsByPath[chip.path] ?: return@map chip
                    val shouldReplace = resolved != chip.avatarUrl && (
                        !isUsableAvatarUrl(chip.avatarUrl) ||
                            (isLtxActressAvatarUrl(chip.avatarUrl, ltxBaseUrl) &&
                                isPreferred123ActressAvatarUrl(resolved, ltxBaseUrl))
                        )
                    if (shouldReplace) {
                        rowChanged = true
                        chip.copy(avatarUrl = resolved)
                    } else {
                        chip
                    }
                }
                if (rowChanged) {
                    changed = true
                    row.copy(chips = updatedChips)
                } else {
                    row
                }
            }
        }
        return if (changed) current.copy(infoRows = updatedRows) else current
    }

    private fun scheduleRelatedCoverEnrichment(related: List<Video>, maxCount: Int) {
        if (related.isEmpty()) return
        val target = related.take(maxCount.coerceAtMost(related.size))
        if (target.isEmpty()) return
        relatedEnrichJob?.cancel()
        relatedEnrichJob = viewModelScope.launch {
            val resolved = videoRepository.enrichRelatedCovers(
                related = target,
                maxCount = maxCount
            ) { partial ->
                mergeResolvedRelatedCovers(partial)
            }
            if (resolved != target) {
                mergeResolvedRelatedCovers(resolved)
                val latestVideo = _video.value
                if (latestVideo != null) {
                    videoRepository.saveDetailRelatedCache(latestVideo, allRelated)
                }
            }
        }
    }

    private fun mergeResolvedRelatedCovers(updated: List<Video>) {
        if (updated.isEmpty() || allRelated.isEmpty()) return
        val byKey = updated.associateBy { "${it.siteId}:${it.id}" }
        var changed = false
        val merged = allRelated.map { item ->
            val replacement = byKey["${item.siteId}:${item.id}"]
            if (replacement != null && replacement != item) {
                changed = true
                replacement
            } else {
                item
            }
        }
        if (changed) {
            allRelated = merged
            publishRelated()
        }
    }

    private fun tryResolveDirectPlayback(
        video: Video,
        episodeIndex: Int,
        epoch: Int = _captureEpoch.value
    ) {
        directResolveJob?.cancel()
        _directResolvePending.value = true
        directResolveJob = viewModelScope.launch {
            try {
                val direct = videoRepository.resolveDirectPlaybackOrThrow(video, episodeIndex)
                if (direct != null &&
                    isCaptureEpochCurrent(_captureEpoch.value, epoch) &&
                    _selectedEpisodeIndex.value == episodeIndex &&
                    _playback.value == null
                ) {
                    onPlaybackCaptured(direct.url, direct.headers, epoch)
                } else if (direct == null &&
                    siteCapabilities.streamProtocol == StreamProtocol.PROGRESSIVE_MP4 &&
                    isCaptureEpochCurrent(_captureEpoch.value, epoch) &&
                    _selectedEpisodeIndex.value == episodeIndex &&
                    _playback.value == null
                ) {
                    val entry = DiagnosticLogStore.record(
                        stage = DiagnosticStage.PLAYBACK_WEBVIEW_CAPTURE,
                        summary = "未获取到可用 MP4 播放地址，请重试或切换清晰度",
                        siteId = normalizedSiteId,
                        videoId = videoId,
                        pageUrl = video.sourcePageUrl
                    )
                    onResolveFailed(entry, epoch)
                }
            } catch (wrongIp: GuruWrongIpException) {
                if (isCaptureEpochCurrent(_captureEpoch.value, epoch) &&
                    _selectedEpisodeIndex.value == episodeIndex
                ) {
                    reportWrongIpCircuitBreak(wrongIp.url, video.sourcePageUrl, epoch)
                }
            } finally {
                _directResolvePending.value = false
            }
        }
    }

    private fun reportWrongIpCircuitBreak(
        requestUrl: String,
        pageUrl: String,
        epoch: Int
    ) {
        cachedPlaybackWatchdog?.cancel()
        silentValidationJob?.cancel()
        awaitingSilentReplacement = false
        _silentBackgroundCapture.value = false
        playbackFromCache = false
        _playback.value = null
        val entry = DiagnosticLogStore.record(
            stage = DiagnosticStage.PLAYBACK_WEBVIEW_CAPTURE,
            summary = "当前 IP 与视频链接授权不匹配，请尝试切换清晰度或网络环境",
            siteId = normalizedSiteId,
            videoId = videoId,
            requestUrl = requestUrl,
            pageUrl = pageUrl,
            httpCode = 403
        )
        onResolveFailed(entry, epoch)
    }

    /**
     * “加载更多”：优先展示完整池中未展开的本地条目；本地展开完毕后若站点提供远端分页参数，
     * 继续拉取下一批并按 `siteId:id` 去重合并（剔除当前视频自身）。
     */
    fun loadMoreRelated() {
        if (!_canLoadMoreRelated.value) return
        if (visibleRelatedCount < allRelated.size) {
            val previousVisible = visibleRelatedCount
            visibleRelatedCount = relatedNextVisible(
                currentVisible = visibleRelatedCount,
                total = allRelated.size,
                pageSize = DetailRepository.RELATED_PAGE_SIZE
            )
            publishRelated()
            if (visibleRelatedCount > previousVisible) {
                scheduleRelatedCoverEnrichment(
                    related = allRelated.take(visibleRelatedCount),
                    maxCount = visibleRelatedCount.coerceAtLeast(DetailRepository.RELATED_PAGE_SIZE)
                )
            }
            return
        }
        val meta = relatedPaginationMeta ?: return
        if (!relatedHasMoreRemote || _relatedLoadingMore.value) return
        relatedLoadMoreJob?.cancel()
        relatedLoadMoreJob = viewModelScope.launch {
            _relatedLoadingMore.value = true
            try {
                val requestOffset = relatedRemoteOffset
                val batch = videoRepository.fetchRelatedVideosBatch(
                    siteId = normalizedSiteId,
                    remoteVideoId = meta.remoteVideoId,
                    offset = requestOffset,
                    count = meta.count,
                    selfVideoId = videoId
                )
                val existingKeys = HashSet<String>(allRelated.size + 1).apply {
                    add("$normalizedSiteId:$videoId")
                    allRelated.forEach { add("${it.siteId}:${it.id}") }
                }
                val newItems = batch.filter { item ->
                    existingKeys.add("${item.siteId}:${item.id}")
                }
                relatedRemoteOffset = requestOffset + batch.size
                if (newItems.isEmpty() || batch.size < meta.count) {
                    relatedHasMoreRemote = false
                }
                if (newItems.isNotEmpty()) {
                    allRelated = allRelated + newItems
                    visibleRelatedCount = allRelated.size
                }
                publishRelated()
            } finally {
                _relatedLoadingMore.value = false
            }
        }
    }

    /** 用新的完整池替换数据：首次只展示第一页；刷新时保留已展开条数（夹在一页与总量之间） */
    private fun replaceRelated(items: List<Video>, preserveExpanded: Boolean) {
        val merged = if (preserveExpanded && allRelated.size > items.size && relatedPaginationMeta != null) {
            val seen = HashSet<String>()
            buildList {
                items.forEach { if (seen.add("${it.siteId}:${it.id}")) add(it) }
                allRelated.forEach { if (seen.add("${it.siteId}:${it.id}")) add(it) }
            }
        } else {
            items
        }
        allRelated = merged
        val firstPage = minOf(DetailRepository.RELATED_PAGE_SIZE, merged.size)
        visibleRelatedCount = if (preserveExpanded) {
            visibleRelatedCount.coerceIn(firstPage, merged.size)
        } else {
            firstPage
        }
        publishRelated()
    }

    /** 依据完整池与可见条数刷新对外状态 */
    private fun publishRelated() {
        _related.value = allRelated.take(visibleRelatedCount)
        _canLoadMoreRelated.value = visibleRelatedCount < allRelated.size || relatedHasMoreRemote
    }

    /**
     * 磁盘详情缓存过期后的后台静默刷新：
     * 成功就地替换影片/推荐（不改选集、不写历史排序）；网络失败与离开页面均不提示。
     */
    private fun silentRefreshDetail() {
        viewModelScope.launch {
            AppLog.d(TAG_RELATED, "详情磁盘缓存已过期，后台静默刷新")
            when (val fresh = videoRepository.refreshDetail(
                videoId,
                reportFailureSnackbar = false,
                siteId = normalizedSiteId
            )) {
                is DetailResult.Success -> applyDetail(fresh)
                is DetailResult.Failure -> Unit
            }
        }
    }

    /** 用户点击选集芯片：切换到对应集，手动切换一律从头播放 */
    fun selectEpisode(index: Int) = switchEpisode(index, keepResumePosition = false)

    /**
     * 带切集前同步上报钩子的选集入口（详情页 UI 使用）：
     * 状态机保证先执行 [reportCurrentProgress]（仍绑定旧集下标/旧代次），再推进代次并切换。
     */
    fun selectEpisode(index: Int, reportCurrentProgress: () -> Unit) =
        switchEpisode(index, keepResumePosition = false, reportCurrentProgress = reportCurrentProgress)

    /**
     * 切换清晰度档位（用于 PROGRESSIVE_MP4 多清晰度直链站点，如 Guru）：
     * 与选集不同，切换清晰度必须保留当前播放时间点以便无缝续播。
     */
    fun selectQuality(index: Int, reportCurrentProgress: () -> Unit = {}) {
        val currentPosMs = (latestPlaybackProgress?.positionMs ?: _resumePositionMs.value).coerceAtLeast(0L)
        reportCurrentProgress()
        val preservedPosMs = (latestPlaybackProgress?.positionMs ?: currentPosMs).coerceAtLeast(0L)
        episodePositions[index] = preservedPosMs
        _resumePositionMs.value = preservedPosMs
        _startPositionMs.value = preservedPosMs
        switchEpisode(index, keepResumePosition = true)
    }

    /**
     * 切换选集：
     * - 切集前先同步上报旧集当前帧（旧集下标 + 旧代次），避免旧实例 onDispose 晚到丢失/写错集；
     * - 该集本会话已抓到过播放源：直接换源起播；
     * - 否则清空当前播放源并递增抓流代次，无头 WebView 携带该集播放页地址重建；
     * - [keepResumePosition] 为 true（进入详情自动恢复上次选集）时保留历史续播位置；
     *   手动切集置 0，避免把别的集进度 seek 到新集上。
     */
    private fun switchEpisode(
        index: Int,
        keepResumePosition: Boolean,
        reportCurrentProgress: () -> Unit = {}
    ) {
        val episodes = _video.value?.episodes ?: return
        episodeSwitchState.switchEpisode(
            targetEpisodeIndex = index,
            episodeCount = episodes.size,
            reportCurrentProgress = reportCurrentProgress
        ) {
            _selectedEpisodeIndex.value = index
            _playbackEpoch.value = episodeSwitchState.currentEpoch
            // 手动换集：换回看过的集就从该集上次离开的位置接着播；没看过的集仍从头
            if (!keepResumePosition) {
                val episodeStart = episodePositions[index] ?: 0L
                _resumePositionMs.value = episodeStart
                _startPositionMs.value = episodeStart
            }
            _resolveFailed.value = false
            _resolveError.value = null
            autoRefreshed403ThisAttempt = false
            cachedPlaybackWatchdog?.cancel()
            silentValidationJob?.cancel()
            awaitingSilentReplacement = false
            _silentBackgroundCapture.value = false
            val cached = resolveInitialPlaybackSource(index)
            if (cached != null) {
                _playback.value = cached
                playbackFromCache = true
                scheduleSilentCacheValidation(episodeIndex = index, source = cached)
                if (hasStartedPlayback && !hasLocalCachedSegmentsAtCurrentPosition(index)) {
                    startCachedPlaybackWatchdog(episodeIndex = index, url = cached.url)
                }
            } else {
                playbackFromCache = false
                _playback.value = null
                _captureEpoch.value += 1
                val currentVideo = _video.value
                if (currentVideo != null) {
                    tryResolveDirectPlayback(currentVideo, index, _captureEpoch.value)
                }
            }
        }
    }

    private fun resolveInitialPlaybackSource(episodeIndex: Int): PlaybackSource? {
        offlineMp4SourceProvider?.invoke(storageVideoKey, episodeIndex)?.let { return it }
        if (siteCapabilities.cachePlaybackSource) {
            val onlineCached = videoRepository.getCachedPlayback(videoId, episodeIndex, normalizedSiteId)
            if (onlineCached != null) return onlineCached
        }
        val ctx = context ?: return null
        return MediaCache.getOfflinePlaybackSource(ctx, storageVideoKey, episodeIndex)
    }

    private fun hasLocalCachedSegmentsAtCurrentPosition(episodeIndex: Int): Boolean {
        val ctx = context ?: return false
        val posMs = episodePositions[episodeIndex] ?: _resumePositionMs.value
        return MediaCache.hasLocalCachedSegmentAt(ctx, storageVideoKey, episodeIndex, posMs)
    }

    /**
     * 命中缓存播放源时在后台静默检查链接有效性：
     * - 有效则仅确保同步回持久化缓存，完全不打断播放；
     * - 已失效且当前位置存在本地缓存分片时，保留本地缓存继续起播并在后台静默重抓替换；
     * - 已失效且无本地分片可播时（联网状态下），立即清掉失效地址并重新解析。
     */
    private fun scheduleSilentCacheValidation(episodeIndex: Int, source: PlaybackSource) {
        silentValidationJob?.cancel()
        if (isLocalFilePlaybackUrl(source.url)) {
            cachedPlaybackWatchdog?.cancel()
            return
        }
        if (hasLocalCachedSegmentsAtCurrentPosition(episodeIndex)) {
            cachedPlaybackWatchdog?.cancel()
        }
        silentValidationJob = viewModelScope.launch {
            val playable = withTimeoutOrNull(SILENT_VALIDATION_TIMEOUT_MS) {
                playbackValidator(source.url, source.headers)
            } == true
            if (_selectedEpisodeIndex.value != episodeIndex || _playback.value?.url != source.url) {
                return@launch
            }
            if (playable) {
                videoRepository.savePlayback(videoId, episodeIndex, source, normalizedSiteId)
                return@launch
            }

            // 等待详情元数据落定，以便重抓时有完整的 video/embedUrl
            if (_isLoading.value) {
                _isLoading.first { !it }
            }
            if (_selectedEpisodeIndex.value != episodeIndex || _playback.value?.url != source.url) {
                return@launch
            }
            val currentVideo = _video.value ?: return@launch
            videoRepository.invalidatePlayback(videoId, episodeIndex, normalizedSiteId)

            val ctx = context
            val offlineSource = ctx?.let {
                MediaCache.getOfflinePlaybackSource(it, storageVideoKey, episodeIndex)
            }
            val hasLocalCache = hasLocalCachedSegmentsAtCurrentPosition(episodeIndex)
            val detailOfflineOnly = _loadError.value != null
            val canKeepPlayingLocally = offlineSource != null &&
                (hasLocalCache || hasStartedPlayback || detailOfflineOnly)

            if (offlineSource != null && canKeepPlayingLocally) {
                cachedPlaybackWatchdog?.cancel()
                if (_playback.value?.url != offlineSource.url) {
                    _playback.value = offlineSource
                }
                if (detailOfflineOnly) return@launch
                awaitingSilentReplacement = true
                val direct = videoRepository.resolveDirectPlayback(currentVideo, episodeIndex)
                if (direct != null &&
                    withTimeoutOrNull(SILENT_VALIDATION_TIMEOUT_MS) {
                        playbackValidator(direct.url, direct.headers)
                    } == true &&
                    _selectedEpisodeIndex.value == episodeIndex &&
                    awaitingSilentReplacement
                ) {
                    awaitingSilentReplacement = false
                    _silentBackgroundCapture.value = false
                    playbackFromCache = false
                    _playback.value = direct
                    videoRepository.savePlayback(videoId, episodeIndex, direct, normalizedSiteId)
                } else if (_selectedEpisodeIndex.value == episodeIndex && awaitingSilentReplacement) {
                    _silentBackgroundCapture.value = true
                    _captureEpoch.value += 1
                }
            } else {
                cachedPlaybackWatchdog?.cancel()
                awaitingSilentReplacement = false
                _silentBackgroundCapture.value = false
                playbackFromCache = false
                _playback.value = null
                _resolveFailed.value = false
                _resolveError.value = null
                _captureEpoch.value += 1
                tryResolveDirectPlayback(currentVideo, episodeIndex, _captureEpoch.value)
            }
        }
    }

    fun onSilentBackgroundCaptureFailed(epoch: Int? = null) {
        if (!isCaptureEpochCurrent(_captureEpoch.value, epoch)) return
        awaitingSilentReplacement = false
        _silentBackgroundCapture.value = false
    }

    private fun fallbackToOfflinePlaybackIfPossible(episodeIndex: Int, failedUrl: String?): Boolean {
        val ctx = context ?: return false
        val offlineSource = MediaCache.getOfflinePlaybackSource(ctx, storageVideoKey, episodeIndex)
            ?: return false
        if (offlineSource.url == failedUrl) return false
        playbackFromCache = true
        _resolveFailed.value = false
        _resolveError.value = null
        _playback.value = offlineSource
        return true
    }

    private fun startCachedPlaybackWatchdog(episodeIndex: Int, url: String) {
        cachedPlaybackWatchdog?.cancel()
        cachedPlaybackWatchdog = viewModelScope.launch {
            delay(cachedPlaybackTimeoutMs(normalizedSiteId))
            if (playbackFromCache &&
                _selectedEpisodeIndex.value == episodeIndex &&
                _playback.value?.url == url &&
                !awaitingSilentReplacement &&
                !hasLocalCachedSegmentsAtCurrentPosition(episodeIndex)
            ) {
                videoRepository.invalidatePlayback(videoId, episodeIndex, normalizedSiteId)
                if (!fallbackToOfflinePlaybackIfPossible(episodeIndex, url)) {
                    playbackFromCache = false
                    awaitingSilentReplacement = false
                    _silentBackgroundCapture.value = false
                    _playback.value = null
                    _resolveFailed.value = false
                    _resolveError.value = null
                    _video.value?.let { tryResolveDirectPlayback(it, episodeIndex) }
                    _captureEpoch.value += 1
                }
            }
        }
    }

    /**
     * 无头 WebView 拦截到 m3u8 时回调。首个地址为主播放列表（master playlist），
     * 后续的码率/分片清单忽略；若已有地址缺少请求头而新回调带完整头，则补全；
     * 若正处于本地缓存播着、后台静默重抓替换阶段，则校验可用后无缝替换。
     */
    fun onPlaybackCaptured(url: String, headers: Map<String, String>, epoch: Int? = null) {
        if (url.isBlank()) return
        // 旧抓流页面/旧 resolver 的迟到回调直接丢弃，不触碰任何状态与缓存
        if (!isCaptureEpochCurrent(_captureEpoch.value, epoch)) return
        val capturedEpoch = _captureEpoch.value
        // 抓到新地址说明走的不是缓存那条路，兜底计时作废
        cachedPlaybackWatchdog?.cancel()
        val capturedIndex = _selectedEpisodeIndex.value
        if (awaitingSilentReplacement) {
            viewModelScope.launch {
                if (!playbackValidator(url, headers)) return@launch
                if (!isCaptureEpochCurrent(_captureEpoch.value, capturedEpoch) ||
                    _selectedEpisodeIndex.value != capturedIndex ||
                    !awaitingSilentReplacement
                ) {
                    return@launch
                }
                awaitingSilentReplacement = false
                _silentBackgroundCapture.value = false
                playbackFromCache = false
                _resolveFailed.value = false
                _resolveError.value = null
                val fresh = PlaybackSource(url, headers)
                _playback.value = fresh
                videoRepository.savePlayback(videoId, capturedIndex, fresh, normalizedSiteId)
            }
            return
        }
        val existing = _playback.value
        when {
            existing == null -> _playback.value = PlaybackSource(url, headers)
            existing.headers.isEmpty() && headers.isNotEmpty() ->
                _playback.value = existing.copy(headers = headers)
        }
        // 地址来自本轮实时抓流而非缓存
        playbackFromCache = false
        _silentBackgroundCapture.value = false
        // 迟到的成功回调（如失败页正在展示时后台突然抓到）也要清除失败态
        _resolveFailed.value = false
        _resolveError.value = null

        // 只校验「被采纳的那条地址」，迟到或次要的清单不参与缓存
        if (_playback.value?.url != url) return
        if (!siteCapabilities.cachePlaybackSource) return
        viewModelScope.launch {
            if (!playbackValidator(url, headers)) return@launch
            // 校验期间可能已切集、重试或换了地址，只在代次与当前地址仍匹配时落库
            if (!isCaptureEpochCurrent(_captureEpoch.value, capturedEpoch) ||
                _playback.value?.url != url ||
                _selectedEpisodeIndex.value != capturedIndex
            ) {
                return@launch
            }
            videoRepository.savePlayback(
                videoId,
                capturedIndex,
                PlaybackSource(url, headers),
                normalizedSiteId
            )
        }
    }

    /**
     * ExoPlayer 进入 STATE_READY：播放地址经实际请求验证可用
     * （m3u8 与分片均未被防盗链拦截），写入仓库缓存，
     * 再次进入该影片即可直接起播、无需重新抓流。
     */
    fun onPlaybackReady() {
        // 地址已被播放器验证可用，缓存兜底计时作废；同时摘掉“来自缓存”标记，
        // 避免后续 markPlaybackStarted 再次按缓存地址启动看门狗把已验证缓存清掉。
        cachedPlaybackWatchdog?.cancel()
        autoRefreshed403ThisAttempt = false
        val current = _playback.value ?: return
        playbackFromCache = false
        if (siteCapabilities.cachePlaybackSource) {
            videoRepository.savePlayback(
                videoId,
                _selectedEpisodeIndex.value,
                PlaybackSource(current.url, current.headers),
                normalizedSiteId
            )
        }
    }

    /**
     * ExoPlayer 播放出错：
     * - HTTP 403 且响应体包含 `'Wrong IP'`：立即熔断并提示切换清晰度或网络；
     * - MP4 站点普通 HTTP 403：自动重拉一次详情刷新 `kt_acctoken` / `v-acctoken`；
     * - 若当前用的是缓存地址（可能签名已过期），剔除缓存并重新解析。
     */
    fun onPlaybackError() = onPlaybackError(null)

    fun onPlaybackError(error: PlaybackException?) {
        cachedPlaybackWatchdog?.cancel()
        silentValidationJob?.cancel()
        val wasCached = playbackFromCache || awaitingSilentReplacement
        val failedUrl = _playback.value?.url
        if (isLocalFilePlaybackUrl(failedUrl.orEmpty())) return
        val epIdx = _selectedEpisodeIndex.value
        val httpError = findInvalidResponseCodeException(error)
        if (httpError != null && httpError.responseCode == 403) {
            val bodyPreview = runCatching {
                httpError.responseBody.toString(Charsets.UTF_8)
            }.getOrDefault("")
            if (GuruParsers.isWrongIpResponse(403, bodyPreview)) {
                reportWrongIpCircuitBreak(
                    requestUrl = failedUrl.orEmpty(),
                    pageUrl = _video.value?.sourcePageUrl.orEmpty(),
                    epoch = _captureEpoch.value
                )
                return
            }
            if (siteCapabilities.streamProtocol == StreamProtocol.PROGRESSIVE_MP4 &&
                !autoRefreshed403ThisAttempt
            ) {
                autoRefreshed403ThisAttempt = true
                videoRepository.invalidatePlayback(videoId, epIdx, normalizedSiteId)
                refreshDetailAndResolveOnce(epIdx)
                return
            }
        }
        videoRepository.invalidatePlayback(videoId, epIdx, normalizedSiteId)
        if (wasCached && !fallbackToOfflinePlaybackIfPossible(epIdx, failedUrl)) {
            playbackFromCache = false
            awaitingSilentReplacement = false
            _silentBackgroundCapture.value = false
            _playback.value = null
            _resolveFailed.value = false
            _resolveError.value = null
            _video.value?.let { tryResolveDirectPlayback(it, epIdx) }
            _captureEpoch.value += 1
        }
    }

    private fun refreshDetailAndResolveOnce(epIdx: Int) {
        val nextEpoch = _captureEpoch.value + 1
        _captureEpoch.value = nextEpoch
        playbackFromCache = false
        awaitingSilentReplacement = false
        _silentBackgroundCapture.value = false
        _playback.value = null
        _resolveFailed.value = false
        _resolveError.value = null
        viewModelScope.launch {
            when (val fresh = videoRepository.refreshDetail(
                videoId,
                reportFailureSnackbar = false,
                siteId = normalizedSiteId
            )) {
                is DetailResult.Success -> applyDetail(fresh)
                is DetailResult.Failure -> Unit
            }
            val current = _video.value
            if (current != null &&
                isCaptureEpochCurrent(_captureEpoch.value, nextEpoch) &&
                _selectedEpisodeIndex.value == epIdx &&
                _playback.value == null
            ) {
                tryResolveDirectPlayback(current, epIdx, nextEpoch)
            }
        }
    }

    private fun findInvalidResponseCodeException(
        error: Throwable?
    ): HttpDataSource.InvalidResponseCodeException? {
        var cur = error
        var depth = 0
        while (cur != null && depth < 12) {
            if (cur is HttpDataSource.InvalidResponseCodeException) return cur
            cur = cur.cause
            depth += 1
        }
        return null
    }

    /**
     * 拦截超时（嵌入页回退详情页后仍未抓到）或播放页主帧加载失败时回调。
     * 已抓到地址则忽略，避免网络慢时的误报。
     */
    fun onResolveFailed(entry: DiagnosticLogEntry? = null, epoch: Int? = null) {
        if (!isCaptureEpochCurrent(_captureEpoch.value, epoch)) return
        if (_playback.value == null) {
            _resolveFailed.value = true
            _resolveError.value = entry ?: DiagnosticLogStore.latestFor(videoId = videoId)
        }
    }

    /**
     * 无头 WebView 渲染详情页后回传推荐卡片 HTML：解析并与已有池合并去重，
     * 重置分页（兜底场景下此前静态池为空，等同首次加载展示第一页）。
     * 空白/解析失败一律静默，不影响详情主流程。
     */
    fun onRelatedHtml(html: String?) {
        if (html.isNullOrBlank()) return
        if (relatedLoadFinished) return
        val baseUrl = _video.value?.sourcePageUrl.orEmpty()
        if (baseUrl.isBlank()) return
        if (html == lastRelatedHtml) return
        lastRelatedHtml = html
        viewModelScope.launch {
            val list = videoRepository.parseRelated(html, baseUrl, videoId, normalizedSiteId)
            if (list.isNotEmpty()) {
                val merged = (allRelated + list).distinctBy { "${it.siteId}:${it.id}" }
                replaceRelated(
                    merged,
                    preserveExpanded = allRelated.isNotEmpty()
                )
                scheduleRelatedCoverEnrichment(
                    related = merged,
                    maxCount = visibleRelatedCount.coerceAtLeast(DetailRepository.RELATED_PAGE_SIZE)
                )
            }
        }
    }

    /** 推荐提取结束（成功或超时）：收起骨架；空结果时整区不渲染 */
    fun onRelatedFinished() {
        if (relatedLoadFinished) return
        finishRelatedLoading()
    }

    /**
     * 用户点击重试：播放页地址可能一次性或带时效，先重新拉详情刷新 embedUrl，
     * 再清空播放源并递增代次，触发拦截 WebView 用新地址重建抓流。
     */
    fun retryResolve() {
        if (retryInFlight) return
        retryInFlight = true
        // 先递增抓流代次：旧 WebView key 立即变化触发重建/dispose，
        // 且旧 resolver 的迟到回调因 epoch 过期被门控丢弃
        _captureEpoch.value += 1
        cachedPlaybackWatchdog?.cancel()
        silentValidationJob?.cancel()
        directResolveJob?.cancel()
        awaitingSilentReplacement = false
        _silentBackgroundCapture.value = false
        _resolveFailed.value = false
        _resolveError.value = null
        autoRefreshed403ThisAttempt = false
        playbackFromCache = false
        _playback.value = null
        videoRepository.invalidatePlayback(videoId, _selectedEpisodeIndex.value, normalizedSiteId)
        viewModelScope.launch {
            try {
                when (val fresh = videoRepository.refreshDetail(
                    videoId,
                    reportFailureSnackbar = false,
                    siteId = normalizedSiteId
                )) {
                    is DetailResult.Success -> applyDetail(fresh)
                    is DetailResult.Failure -> Unit
                }
                val current = _video.value
                if (current != null && _playback.value == null) {
                    tryResolveDirectPlayback(
                        current,
                        _selectedEpisodeIndex.value,
                        _captureEpoch.value
                    )
                }
            } finally {
                retryInFlight = false
            }
        }
    }

    /** 防止连点重试并发刷新详情、重复重建抓流 WebView */
    private var retryInFlight = false

    /** 收藏夹列表：详情页收藏分组弹层用 */
    val favoriteGroups: StateFlow<List<FavoriteGroup>> = favoriteRepository.groups
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList()
        )

    /** 当前视频所属的收藏夹 id 集合：已收藏时点开弹层可回显并切换分组 */
    val favoriteGroupIds: StateFlow<Set<Long>> = favoriteRepository.groupItems
        .map { items ->
            items.asSequence()
                .filter { it.videoId == videoId && it.siteId == normalizedSiteId }
                .map { it.groupId }
                .toSet()
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptySet()
        )

    private val favoriteMutationMutex = Mutex()

    /**
     * 收藏并更新所属收藏夹（点击选项立即落库，串行防快速连点竞态）；空集合表示未分组。
     * 先落收藏再更新成员关系：favorite_group_items.videoId 外键指向 favorites。
     */
    fun favoriteWithGroups(groupIds: Set<Long>) {
        val video = _video.value ?: return
        viewModelScope.launch {
            favoriteMutationMutex.withLock {
                favoriteRepository.add(video)
                favoriteRepository.replaceVideoGroups(video.id, groupIds, video.siteId)
            }
        }
    }

    /** 详情页「添加分组」：新建收藏夹，重名结果交给命名弹窗就地提示 */
    suspend fun createFavoriteGroup(name: String): GroupEditResult =
        favoriteRepository.createGroup(name)

    /** 取消收藏（收藏夹关系由外键级联清理） */
    fun removeFavorite() {
        val video = _video.value ?: return
        viewModelScope.launch {
            favoriteMutationMutex.withLock {
                favoriteRepository.remove(video.id, video.siteId)
            }
        }
    }

    private companion object {
        const val TAG_RELATED = "Related"
    }
}

/**
 * 相关推荐“加载更多”后的可见条数：当前可见数追加一页，但不超过完整池总量。
 * 抽成纯函数便于单测；总量不足一页的余数由 coerceAtMost 自然兜住。
 */
internal fun relatedNextVisible(currentVisible: Int, total: Int, pageSize: Int): Int =
    (currentVisible + pageSize).coerceAtMost(total)
