package com.av123.video

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import coil.Coil
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.imageLoader
import coil.memory.MemoryCache
import coil.request.CachePolicy
import com.av123.video.data.crosssite.ActressAvatarNegativePruner
import com.av123.video.data.crosssite.ActressPageLoader
import com.av123.video.data.crosssite.CrossSiteActressResolver
import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.crosssite.CrossSiteRateLimiter
import com.av123.video.data.crosssite.CrossSiteVersionResolver
import com.av123.video.data.crosssite.HornyjavCoverFetcher
import com.av123.video.data.crosssite.PeerDetailFetchCoordinator
import com.av123.video.data.crosssite.PeerVideoHintPruner
import com.av123.video.data.crosssite.toModel
import com.av123.video.data.db.DbTransactionRunner
import com.av123.video.data.db.LegacyDataMigrator
import com.av123.video.data.db.runLegacyMigrationSafely
import com.av123.video.data.db.transactionRunner
import com.av123.video.data.db.VideoHubDatabase
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.net.DataSourceProbe
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.net.HttpClient
import com.av123.video.data.playback.CoverCacheManager
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.data.playback.MediaCache
import com.av123.video.data.playback.OfflineCoverStore
import com.av123.video.data.importing.FavoriteImportForegroundService
import com.av123.video.data.importing.FavoriteImportManager
import com.av123.video.data.importing.FavoriteImportResolver
import com.av123.video.data.importing.FavoriteImportStore
import com.av123.video.data.playback.DownloadForegroundService
import com.av123.video.data.playback.OfflineDownloadManager
import com.av123.video.data.playback.summarizeActiveDownloads
import kotlinx.coroutines.flow.combine
import com.av123.video.data.prefs.AppSettings
import com.av123.video.data.prefs.BYTES_PER_MB
import com.av123.video.data.prefs.MIN_IMAGE_CACHE_MB
import com.av123.video.data.prefs.SettingsStore
import com.av123.video.data.repository.ActressOverrideRepository
import com.av123.video.data.repository.BackupRepository
import com.av123.video.data.repository.CacheManager
import com.av123.video.data.repository.CategoryCacheLimits
import com.av123.video.data.repository.FavoriteRepository
import com.av123.video.data.repository.FollowedActressMergeService
import com.av123.video.data.repository.FollowedActressRepository
import com.av123.video.data.repository.HistoryRepository
import com.av123.video.data.repository.ManualCoverRepository
import com.av123.video.data.repository.PageCacheStore
import com.av123.video.data.repository.SearchHistoryRepository
import com.av123.video.data.repository.VideoRepository
import com.av123.video.ui.components.player.ActivePlayerCoordinator
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.JsoupVideoDataSource
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteConfigLoader
import com.av123.video.data.source.SiteConfigStore
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.VideoSite
import com.av123.video.data.tpdb.TpdbClient
import com.av123.video.data.workspace.WorkspaceContainer
import com.av123.video.data.workspace.WorkspaceContainerManager
import com.av123.video.data.workspace.WorkspaceRegistry
import com.av123.video.data.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Application 入口，同时充当轻量服务容器（ServiceLocator）与 Coil 全局 ImageLoader 工厂。
 * 已使用 [JsoupVideoDataSource] 从网页解析真实数据。
 */
class VideoHubApp : Application(), ImageLoaderFactory {

    lateinit var container: AppContainer
        private set

    internal fun activePlayerCoordinatorOrNull(): ActivePlayerCoordinator? =
        if (::container.isInitialized) container.activePlayerCoordinator else null

    override fun onCreate() {
        super.onCreate()
        HttpClient.initUserAgent(this)
        CoverUrlPolicy.initFromContext(this)
        container = AppContainer(this)
    }

    /** 后台内存压力或低内存兜底时释放二跳离屏保活的空闲播放器，返回详情页经 evictByCoordinator 快照续播 */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (shouldReleaseIdlePlayerOnTrimMemory(level)) {
            activePlayerCoordinatorOrNull()?.releaseIfIdle()
        }
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onLowMemory() {
        super.onLowMemory()
        activePlayerCoordinatorOrNull()?.releaseIfIdle()
    }

    /**
     * 全 App 唯一的图片加载器：
     * - 网络层复用 [HttpClient] 的 OkHttpClient（连接池/Dispatcher 共享）；
     * - 显式内存缓存（可用内存 25%）与磁盘缓存（cacheDir/image-cache，按用户设置上限 LRU），
     *   冷启动与断网时封面可直接从本地显示，不依赖默认实现的隐式行为；
     * - 200ms 淡入，避免图片逐张突兀出现。
     */
    override fun newImageLoader(): ImageLoader {
        val startupLimitBytes = if (::container.isInitialized) {
            container.settingsStore.readStartupSettings().imageCacheLimitBytes
        } else {
            SettingsStore(this).readStartupSettings().imageCacheLimitBytes
        }
        return buildImageLoader(this, startupLimitBytes)
    }

    companion object {
        private const val IMAGE_CACHE_DIR = "image-cache"

        fun buildImageLoader(context: Context, maxDiskCacheBytes: Long): ImageLoader {
            val appContext = context.applicationContext
            val safeMaxBytes = maxDiskCacheBytes.coerceAtLeast(MIN_IMAGE_CACHE_MB * BYTES_PER_MB)
            return ImageLoader.Builder(appContext)
                .okHttpClient(HttpClient.client)
                // 忽略 CDN 的 no-cache/no-store/max-age=0 头，确保断网时仍可直接读出本地已缓存封面
                .respectCacheHeaders(false)
                .components {
                    add(
                        CoverCacheManager.SmartCoverInterceptor(
                            appContext = appContext,
                            peer123CoverLookup = { normCode ->
                                VideoHubDatabase.get(appContext).coverMappingDao()
                                    .get(normCode)
                                    ?.takeIf { !it.isNegativeHit && it.coverUrl123av.isNotBlank() }
                                    ?.coverUrl123av
                            }
                        )
                    )
                    add(CoverCacheManager.OfflineCoverFallbackInterceptor(appContext))
                }
                .memoryCache {
                    MemoryCache.Builder(appContext)
                        .maxSizePercent(0.25)
                        .build()
                }
                .diskCache {
                    DiskCache.Builder()
                        .directory(java.io.File(appContext.cacheDir, IMAGE_CACHE_DIR))
                        .maxSizeBytes(safeMaxBytes)
                        .build()
                }
                .crossfade(100)
                .networkCachePolicy(CachePolicy.ENABLED)
                .build()
        }

        /**
         * 同步运行期 Coil 磁盘缓存上限并立即触发一次 LRU 裁剪：
         * 当用户调整图片缓存上限时替换全局 ImageLoader 并在 IO 线程访问 diskCache.size 触发同步 trimToSize。
         */
        @OptIn(coil.annotation.ExperimentalCoilApi::class)
        fun syncImageCacheLimit(context: Context, maxDiskCacheBytes: Long) {
            val appContext = context.applicationContext
            val safeMaxBytes = maxDiskCacheBytes.coerceAtLeast(MIN_IMAGE_CACHE_MB * BYTES_PER_MB)
            val currentLoader = appContext.imageLoader
            val currentDiskCache = currentLoader.diskCache
            val needsRebuild = currentDiskCache == null ||
                currentDiskCache.maxSize != safeMaxBytes ||
                currentDiskCache.size > safeMaxBytes
            if (needsRebuild) {
                val newLoader = buildImageLoader(appContext, safeMaxBytes)
                Coil.setImageLoader(newLoader)
                currentLoader.shutdown()
                newLoader.diskCache?.size
            }
        }
    }
}

/**
 * Android 14+（API 34+）不再派发已废弃的 TRIM_MEMORY_COMPLETE / MODERATE，
 * 进程进入后台 LRU 裁剪时最高仅收到 TRIM_MEMORY_BACKGROUND（40）。
 * 因 releaseIfIdle() 仅释放已 detach 且未播放的保活解码器，在 BACKGROUND 及以上触发可兼容全版本。
 */
internal fun shouldReleaseIdlePlayerOnTrimMemory(level: Int): Boolean =
    level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND

/**
 * 全局设置状态：`loaded = false` 时内容区必须保持空白，
 * 避免应用锁开关尚未读出就渲染页面。
 */
@Immutable
data class AppSettingsState(
    val settings: AppSettings = AppSettings(),
    val loaded: Boolean = false
)

/**
 * 启动期长期协程统一异常收敛：
 * - 非取消异常记录日志后吞掉，避免沿 SupervisorJob 冒泡为未捕获异常导致进程崩溃；
 * - CancellationException 继续传播，不当作业务失败上报。
 */
internal fun startupExceptionHandler(
    onError: (String, Throwable) -> Unit = { message, error ->
        android.util.Log.e("VideoHubApp", message, error)
    }
): CoroutineExceptionHandler = CoroutineExceptionHandler { _, throwable ->
    if (throwable is CancellationException) return@CoroutineExceptionHandler
    onError("appScope 未捕获异常", throwable)
}

/**
 * 安全启动长期任务：捕获非取消异常并回调记录，取消继续传播。
 */
internal fun CoroutineScope.launchStartupTask(
    tag: String,
    onError: (String, Throwable) -> Unit = { message, error ->
        android.util.Log.e("VideoHubApp", message, error)
    },
    block: suspend CoroutineScope.() -> Unit
): Job = launch {
    runCatchingCancellable { block() }.onFailure { error ->
        onError(tag, error)
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class AppContainer(context: Context) {

    private val appContext = context.applicationContext.also {
        com.av123.video.data.diagnostics.DiagnosticLogStore.init(it)
    }
    val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + startupExceptionHandler()
    )

    val settingsStore: SettingsStore = SettingsStore(appContext)
    private val startupSettings = settingsStore.readStartupSettings().also {
        MediaCache.setMemoryOnlySegmentCache(it.memoryOnlySegmentCache)
        com.av123.video.data.playback.Mp4RangeCache.setMemoryOnlySegmentCache(it.memoryOnlySegmentCache)
    }

    /** Room 数据库 + 首页/列表磁盘缓存 */
    val database = VideoHubDatabase.get(appContext)
    private val dbTransactionRunner: DbTransactionRunner = database.transactionRunner()
    val pageCacheStore = PageCacheStore(database.pageCacheDao()).apply {
        setMaxEntries(startupSettings.pageCacheMaxEntries)
    }

    /** 内置 → 本地缓存 → 代码兜底的多站点配置包；启动 2s 后按 TTL 静默刷新远程配置 */
    val siteConfigStore: SiteConfigStore = SiteConfigStore(
        bundledBundle = SiteConfigLoader.loadBundledBundle(appContext),
        cacheFile = java.io.File(appContext.filesDir, "site-config-cache.json")
    )

    /** 多站点注册中心 */
    val siteRegistry: SiteRegistry = SiteRegistry(siteConfigStore).also { registry ->
        HttpClient.siteHeaderRouter = { url -> registry.routeHeadersForUrl(url) }
        MediaCache.siteEphemeralParamsRouter = { siteId, url ->
            registry.ephemeralQueryParamsFor(siteId, url)
        }
        com.av123.video.data.playback.Mp4RangeCache.siteEphemeralParamsRouter = { siteId, url ->
            registry.ephemeralQueryParamsFor(siteId, url)
        }
    }

    /** 兼容旧调用的默认站点配置与地址 */
    val siteConfig: JsoupSiteConfig
        get() = siteRegistry.siteConfig(DEFAULT_SITE_ID)

    val siteBaseUrl: String
        get() = siteRegistry.siteConfig(videoRepository.activeSiteId.value).baseUrl

    val dataSource: JsoupVideoDataSource by lazy { JsoupVideoDataSource(siteConfig) }
    val videoSite: VideoSite
        get() = siteRegistry.siteFor(videoRepository.activeSiteId.value)

    /** 全局瞬时错误事件总线（页面有内容时的网络失败经此发全局 Snackbar） */
    val errorReporter: ErrorReporter = ErrorReporter()

    /** 全局单槽播放器协调器：确保多详情页栈内至多只保留一个活 ExoPlayer */
    val activePlayerCoordinator: ActivePlayerCoordinator = ActivePlayerCoordinator()

    private val crossSiteRateLimiter = CrossSiteRateLimiter(scope = appScope)
    val actressPageLoader: ActressPageLoader = ActressPageLoader(
        siteProvider = { siteRegistry.siteFor(it) },
        pageCacheStore = pageCacheStore,
        rateLimiter = crossSiteRateLimiter
    )
    private val hornyjavCoverFetcher: HornyjavCoverFetcher = HornyjavCoverFetcher()
    private val peerDetailFetchCoordinator: PeerDetailFetchCoordinator = PeerDetailFetchCoordinator(
        siteProvider = { siteRegistry.siteFor(it) },
        siteRegistry = siteRegistry,
        rateLimiter = crossSiteRateLimiter,
        peerVideoHintDao = database.peerVideoHintDao()
    )
    val crossSiteCoverResolver: CrossSiteCoverResolver = CrossSiteCoverResolver(
        siteRegistry = siteRegistry,
        coverMappingDao = database.coverMappingDao(),
        rateLimiter = crossSiteRateLimiter,
        local123CoverLookup = { normCode ->
            OfflineCoverStore.existingStandard123CoverUrl(appContext, normCode)
        },
        manualCoverDao = database.manualCoverDao(),
        hornyjavCoverFetcher = hornyjavCoverFetcher,
        peerVideoHintDao = database.peerVideoHintDao(),
        actressMappingDao = database.actressMappingDao()
    )
    val manualCoverRepository: ManualCoverRepository = ManualCoverRepository(
        manualCoverDao = database.manualCoverDao(),
        coverMappingDao = database.coverMappingDao(),
        hornyjavCoverFetcher = hornyjavCoverFetcher,
        coverResolver = crossSiteCoverResolver,
        pageCacheStore = pageCacheStore
    )
    val crossSiteVersionResolver: CrossSiteVersionResolver = CrossSiteVersionResolver(
        siteRegistry = siteRegistry,
        rateLimiter = crossSiteRateLimiter,
        lookupHintByCode = { code, peerSiteId ->
            database.peerVideoHintDao().get(code, peerSiteId)?.toModel()
        },
        lookupHintByPeerVideoId = { peerSiteId, peerVideoId ->
            database.peerVideoHintDao().getByPeerVideoId(peerSiteId, peerVideoId)?.toModel()
        },
        cachedPeerDetailLookup = { siteId, videoId ->
            pageCacheStore.getDetail(videoId, siteId)?.first?.video
        },
        peerDetailCoordinator = peerDetailFetchCoordinator
    )
    val crossSiteActressResolver: CrossSiteActressResolver = CrossSiteActressResolver(
        siteRegistry = siteRegistry,
        actressMappingDao = database.actressMappingDao(),
        rateLimiter = crossSiteRateLimiter,
        onEvictLtxAvatar = { url -> CoverCacheManager.evictReplacedLtxAvatar(appContext, url) },
        actressPageLoader = actressPageLoader,
        avatarNegativeDao = database.actressAvatarNegativeDao(),
        pageCacheStore = pageCacheStore,
        peerVideoHintDao = database.peerVideoHintDao(),
        peerDetailCoordinator = peerDetailFetchCoordinator
    )
    val tpdbClient: TpdbClient by lazy { TpdbClient() }
    val actressOverrideRepository: ActressOverrideRepository = ActressOverrideRepository(
        overrideDao = database.actressOverrideDao(),
        followedActressDao = database.followedActressDao(),
        crossSiteActressResolver = crossSiteActressResolver,
        ltxBaseUrlProvider = {
            if (siteRegistry.hasSite(LTXJAV_SITE_ID)) siteRegistry.siteConfig(LTXJAV_SITE_ID).baseUrl else ""
        },
        onEvictReplacedAvatar = { url ->
            val ltxBase = if (siteRegistry.hasSite(LTXJAV_SITE_ID)) siteRegistry.siteConfig(LTXJAV_SITE_ID).baseUrl else ""
            CoverCacheManager.evictReplacedAvatar(appContext, url, ltxBase)
        },
        onDeleteLocalAvatar = { url ->
            com.av123.video.data.repository.ActressAvatarStore.deleteLocalAvatarIfOwned(appContext, url)
        },
        transactionRunner = dbTransactionRunner
    )

    val videoRepository: VideoRepository = VideoRepository(
        siteRegistry = siteRegistry,
        scope = appScope,
        errorReporter = errorReporter,
        pageCacheStore = pageCacheStore,
        initialSiteId = startupSettings.activeSiteId,
        coverResolver = crossSiteCoverResolver,
        versionResolver = crossSiteVersionResolver,
        followedActressDao = database.followedActressDao(),
        actressMappingDao = database.actressMappingDao(),
        actressResolver = crossSiteActressResolver,
        actressOverrideRepository = actressOverrideRepository,
        actressOverrideRepositoryProvider = { siteId -> workspaceForSite(siteId).actressOverrideRepository },
        crossSiteRateLimiter = crossSiteRateLimiter,
        onEvictLtxAvatar = { url -> CoverCacheManager.evictReplacedLtxAvatar(appContext, url) },
        playbackCacheFile = java.io.File(appContext.filesDir, "playback-source-cache.json"),
        peerVideoHintDao = database.peerVideoHintDao(),
        peerDetailCoordinator = peerDetailFetchCoordinator,
        actressPageLoader = actressPageLoader
    )
    val backupRepository: BackupRepository by lazy {
        BackupRepository(database, appContext, settingsStore)
    }
    /** 双空间合并备份协调器（自动兼容旧版单库 JSON 导入到 default 空间） */
    val backupBundleRepository: com.av123.video.data.repository.BackupBundleRepository by lazy {
        com.av123.video.data.repository.BackupBundleRepository(
            workspaceIdsProvider = {
                (listOf(com.av123.video.data.source.DEFAULT_WORKSPACE_ID) +
                    workspaceRegistry.allSpecs().map { it.workspaceId })
                    .distinct()
            },
            repositoryProvider = { workspaceId -> backupRepositoryForWorkspace(workspaceId) },
            settingsStore = settingsStore
        )
    }
    val cacheManager: CacheManager = CacheManager(
        appContext,
        pageCacheStore,
        peerVideoHintDao = database.peerVideoHintDao(),
        actressAvatarNegativeDao = database.actressAvatarNegativeDao(),
        mp4DownloadManagerProvider = { mp4DownloadManager }
    )
    val historyRepository: HistoryRepository =
        HistoryRepository(database.historyDao(), database.watchDailyDao(), appScope, dbTransactionRunner)
    val favoriteRepository: FavoriteRepository =
        FavoriteRepository(database.favoriteDao(), database.favoriteGroupDao(), dbTransactionRunner)
    val followedActressRepository: FollowedActressRepository = FollowedActressRepository(
        dao = database.followedActressDao(),
        groupDao = database.followedActressGroupDao(),
        feedDao = database.followedActressFeedDao(),
        ltxBaseUrlProvider = {
            if (siteRegistry.hasSite(LTXJAV_SITE_ID)) siteRegistry.siteConfig(LTXJAV_SITE_ID).baseUrl else ""
        },
        onEvictLtxAvatar = { url -> CoverCacheManager.evictReplacedLtxAvatar(appContext, url) },
        transactionRunner = dbTransactionRunner,
        actressMappingDao = database.actressMappingDao(),
        actressOverrideDao = database.actressOverrideDao()
    )
    val followedActressMergeService: FollowedActressMergeService = FollowedActressMergeService(
        followedDao = database.followedActressDao(),
        groupDao = database.followedActressGroupDao(),
        feedDao = database.followedActressFeedDao(),
        mappingDao = database.actressMappingDao(),
        overrideDao = database.actressOverrideDao(),
        overrideRepository = actressOverrideRepository,
        transactionRunner = dbTransactionRunner,
        ltxBaseUrlProvider = {
            if (siteRegistry.hasSite(LTXJAV_SITE_ID)) siteRegistry.siteConfig(LTXJAV_SITE_ID).baseUrl else ""
        },
        onEvictLtxAvatar = { url -> CoverCacheManager.evictReplacedLtxAvatar(appContext, url) },
        followedRepository = followedActressRepository
    )
    val searchHistoryRepository: SearchHistoryRepository =
        SearchHistoryRepository(database.searchKeywordDao(), dbTransactionRunner)

    /** 多空间注册表与懒加载隔离容器（default 复用既有 videohub.db，guru 独立 space_guru.db） */
    val workspaceRegistry: WorkspaceRegistry = WorkspaceRegistry(siteRegistry)
    private val _activeWorkspaceId = kotlinx.coroutines.flow.MutableStateFlow(
        workspaceRegistry.workspaceIdForSite(startupSettings.activeSiteId)
    )
    val activeWorkspaceId: StateFlow<String> = _activeWorkspaceId

    private val backupRepositories = java.util.concurrent.ConcurrentHashMap<String, BackupRepository>()
    private val westernTpdbCacheStores = java.util.concurrent.ConcurrentHashMap<String, com.av123.video.data.tpdb.WesternTpdbCacheStore>()
    private val westernTpdbEnrichers = java.util.concurrent.ConcurrentHashMap<String, com.av123.video.data.tpdb.WesternTpdbAutoEnricher>()
    private val javTpdbEnrichers = java.util.concurrent.ConcurrentHashMap<String, com.av123.video.data.tpdb.JavTpdbAutoEnricher>()

    val workspaceManager: WorkspaceContainerManager by lazy {
        val defaultContainer = WorkspaceContainer(
            spec = WorkspaceRegistry.DEFAULT_SPEC,
            database = database,
            avatarDir = java.io.File(appContext.filesDir, WorkspaceRegistry.DEFAULT_SPEC.avatarDirName),
            pageCacheStore = pageCacheStore,
            historyRepository = historyRepository,
            favoriteRepository = favoriteRepository,
            followedActressRepository = followedActressRepository,
            searchHistoryRepository = searchHistoryRepository,
            actressOverrideRepository = actressOverrideRepository
        )
        WorkspaceContainerManager(
            context = appContext,
            scope = appScope,
            registry = workspaceRegistry,
            defaultContainer = defaultContainer
        )
    }

    fun workspaceForSite(siteId: String?): WorkspaceContainer =
        workspaceManager.containerForSite(siteId)

    fun activeWorkspace(): WorkspaceContainer =
        workspaceManager.containerForWorkspace(_activeWorkspaceId.value)

    /**
     * 统计总览可聚合的空间数据源：默认空间 + 已配置/已加载且磁盘存在数据库的空间。
     * 不主动创建尚未使用的空间库文件。
     */
    fun statsWorkspaceSources(): List<Pair<String, HistoryRepository>> {
        val ids = LinkedHashSet<String>().apply {
            add(com.av123.video.data.source.DEFAULT_WORKSPACE_ID)
            workspaceRegistry.allSpecs().forEach { add(it.workspaceId) }
            workspaceManager.loadedWorkspaceIds().forEach { add(it) }
            add(_activeWorkspaceId.value)
        }
        return ids.mapNotNull { id ->
            workspaceManager.containerForWorkspaceIfExists(id)?.let { id to it.historyRepository }
        }
    }

    fun backupRepositoryForWorkspace(workspaceId: String?): BackupRepository {
        val spec = workspaceRegistry.specForWorkspace(workspaceId)
        if (spec.workspaceId == com.av123.video.data.source.DEFAULT_WORKSPACE_ID) {
            return backupRepository
        }
        return backupRepositories.getOrPut(spec.workspaceId) {
            val ws = workspaceManager.containerForWorkspace(spec.workspaceId)
            BackupRepository(ws.database, appContext, settingsStore, ws.avatarDir)
        }
    }

    fun westernTpdbEnricherForSite(siteId: String?): com.av123.video.data.tpdb.WesternTpdbAutoEnricher? {
        val caps = siteRegistry.capabilitiesFor(siteId)
        if (caps.tpdbProfile != com.av123.video.data.source.TpdbProfile.WESTERN) return null
        val wsSpec = workspaceRegistry.specForSite(siteId)
        return westernTpdbEnrichers.getOrPut(wsSpec.workspaceId) {
            val cacheStore = westernTpdbCacheStores.getOrPut(wsSpec.workspaceId) {
                com.av123.video.data.tpdb.WesternTpdbCacheStore(
                    persistFile = java.io.File(
                        appContext.filesDir,
                        "tpdb_western_cache_${wsSpec.workspaceId}.json"
                    )
                )
            }
            com.av123.video.data.tpdb.WesternTpdbAutoEnricher(
                cacheStore = cacheStore,
                overrideDaoProvider = {
                    workspaceManager.containerForWorkspace(wsSpec.workspaceId).database.actressOverrideDao()
                },
                negativeDaoProvider = {
                    workspaceManager.containerForWorkspace(wsSpec.workspaceId).database.tpdbNegativeCacheDao()
                },
                searcher = { query, token ->
                    tpdbClient.searchPerformersWestern(query, token)
                }
            )
        }
    }

    fun javTpdbEnricherForSite(siteId: String?): com.av123.video.data.tpdb.JavTpdbAutoEnricher? {
        val caps = siteRegistry.capabilitiesFor(siteId)
        if (caps.tpdbProfile != com.av123.video.data.source.TpdbProfile.JAV) return null
        val wsSpec = workspaceRegistry.specForSite(siteId)
        return javTpdbEnrichers.getOrPut(wsSpec.workspaceId) {
            com.av123.video.data.tpdb.JavTpdbAutoEnricher(
                overrideDaoProvider = {
                    workspaceManager.containerForWorkspace(wsSpec.workspaceId).database.actressOverrideDao()
                },
                negativeDaoProvider = {
                    workspaceManager.containerForWorkspace(wsSpec.workspaceId).database.tpdbNegativeCacheDao()
                },
                multiVariantSearcher = { name, japaneseName, token ->
                    tpdbClient.searchPerformersMultiVariant(name, japaneseName, token)
                },
                codeLookup = { code, token ->
                    tpdbClient.lookupPerformersByCode(code, token)
                },
                performerDetailFetcher = { id, token ->
                    tpdbClient.fetchPerformerDetail(id, token)
                }
            )
        }
    }

    val dataSourceProbe: DataSourceProbe by lazy {
        DataSourceProbe(siteUrl = siteRegistry.siteConfig(DEFAULT_SITE_ID).baseUrl)
    }

    fun dataSourceProbeFor(siteId: String): DataSourceProbe =
        DataSourceProbe(siteUrl = siteRegistry.siteConfig(siteId).baseUrl)

    private val lastSiteByWorkspace = java.util.concurrent.ConcurrentHashMap<String, String>().apply {
        val initialSite = siteRegistry.normalizeSiteId(startupSettings.activeSiteId)
        put(workspaceRegistry.workspaceIdForSite(initialSite), initialSite)
    }

    fun switchActiveSite(siteId: String) {
        val target = siteRegistry.normalizeSiteId(siteId)
        val targetWorkspaceId = workspaceRegistry.workspaceIdForSite(target)
        lastSiteByWorkspace[targetWorkspaceId] = target
        _activeWorkspaceId.value = targetWorkspaceId
        videoRepository.switchActiveSite(target)
        appScope.launchStartupTask("switchActiveSite") {
            settingsStore.setActiveSiteId(target)
        }
    }

    /** 切换当前激活空间，并优先恢复该空间上次访问的站点 */
    fun switchActiveWorkspace(workspaceId: String) {
        val spec = workspaceRegistry.specForWorkspace(workspaceId)
        val sitesInSpace = workspaceRegistry.siteIdsInWorkspace(spec.workspaceId)
            .filter { siteRegistry.hasSite(it) }
        if (sitesInSpace.isEmpty()) return
        val remembered = lastSiteByWorkspace[spec.workspaceId]?.takeIf { it in sitesInSpace }
        val targetSite = remembered ?: sitesInSpace.first()
        switchActiveSite(targetSite)
    }
    private val foregroundImportObserverStarted = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun startObservingForegroundImport() {
        if (!foregroundImportObserverStarted.compareAndSet(false, true)) return
        appScope.launch(Dispatchers.Default) {
            favoriteImportManager.task
                .map { it?.isRunning == true }
                .distinctUntilChanged()
                .collect { running ->
                    if (running) {
                        FavoriteImportForegroundService.startOrSync(appContext)
                    }
                }
        }
    }

    /** 收藏列表批量导入管理器（绑定默认空间 123 / LTX，不随工作区切换串写） */
    val favoriteImportManager: FavoriteImportManager by lazy {
        val resolver = FavoriteImportResolver(
            siteProvider = { siteId -> siteRegistry.siteFor(siteId) },
            siteRegistry = siteRegistry,
            rateLimiter = crossSiteRateLimiter,
            lookupHintByCode = { code, peerSiteId ->
                database.peerVideoHintDao().get(code, peerSiteId)?.toModel()
            },
            cachedDetailLookup = { siteId, videoId ->
                pageCacheStore.getDetail(videoId, siteId)?.first?.video
            },
            onDetailFetched = { detail ->
                detail.video?.let { video ->
                    pageCacheStore.putDetail(
                        videoId = video.id,
                        video = video,
                        related = detail.relatedStatic,
                        siteId = video.siteId
                    )
                }
            }
        )
        FavoriteImportManager(
            favoriteRepository = favoriteRepository,
            resolver = resolver,
            store = FavoriteImportStore(java.io.File(appContext.filesDir, "favorite_import_task.json")),
            scope = appScope
        ).also {
            startObservingForegroundImport()
        }
    }

    private val foregroundDownloadObserverStarted = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun startObservingForegroundDownloads() {
        if (!foregroundDownloadObserverStarted.compareAndSet(false, true)) return
        appScope.launch(Dispatchers.Default) {
            combine(
                offlineDownloadManager.tasks,
                mp4DownloadManager.tasks
            ) { hls, mp4 ->
                summarizeActiveDownloads(hls, mp4) != null
            }
                .distinctUntilChanged()
                .collect { hasActive ->
                    if (hasActive) {
                        DownloadForegroundService.startOrSync(appContext)
                    }
                }
        }
    }

    fun pauseAllActiveDownloads() {
        offlineDownloadManager.pauseAllActive()
        mp4DownloadManager.pauseAllActive()
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    val offlineDownloadManager: OfflineDownloadManager by lazy {
        OfflineDownloadManager(appContext, appScope).also {
            startObservingForegroundDownloads()
        }
    }
    val mp4DownloadManager: com.av123.video.data.playback.Mp4DownloadManager by lazy {
        com.av123.video.data.playback.Mp4DownloadManager.create(
            context = appContext,
            scope = appScope,
            sourceResolver = { video, episodeIndex ->
                siteRegistry.siteFor(video.siteId).resolveDirectPlayback(video, episodeIndex)
            },
            onRevisionChanged = { offlineDownloadManager.notifyCacheChanged() }
        ).also {
            startObservingForegroundDownloads()
        }
    }

    /**
     * 全局设置热流：DataStore 只订阅一次并在 App 进程内保持活跃，
     * 各页面共享同一份内存状态，避免每页各自冷订阅、重复读盘。
     * `loaded` 与设置值在同一状态里原子发布，内容区据此决定何时可以渲染。
     */
    val appSettingsState: StateFlow<AppSettingsState> = settingsStore.settings
        .onEach {
            MediaCache.setMemoryOnlySegmentCache(it.memoryOnlySegmentCache)
            com.av123.video.data.playback.Mp4RangeCache.setMemoryOnlySegmentCache(it.memoryOnlySegmentCache)
        }
        .map { AppSettingsState(settings = it, loaded = true) }
        // 读取失败时退回默认设置并放行，避免启动屏一直遮挡
        .catch { emit(AppSettingsState(loaded = true)) }
        .stateIn(appScope, SharingStarted.Eagerly, AppSettingsState())

    val followedViewSitePreferencesState: StateFlow<Map<String, com.av123.video.data.prefs.FollowedSitePreference>> =
        appSettingsState
            .map { it.settings.followedViewSitePreferences }
            .distinctUntilChanged()
            .stateIn(appScope, SharingStarted.Eagerly, emptyMap())

    fun setFollowedViewSitePreference(
        viewKey: String,
        preference: com.av123.video.data.prefs.FollowedSitePreference
    ) {
        appScope.launchStartupTask("setFollowedViewSitePreference") {
            settingsStore.setFollowedViewSitePreference(viewKey, preference)
        }
    }

    fun setFollowedCardLayout(layout: com.av123.video.data.prefs.FollowedCardLayout) {
        appScope.launchStartupTask("setFollowedCardLayout") {
            settingsStore.setFollowedCardLayout(layout)
        }
    }

    fun setMp4MultiThreadEnabled(enabled: Boolean) {
        appScope.launchStartupTask("setMp4MultiThreadEnabled") {
            settingsStore.setMp4MultiThreadEnabled(enabled)
        }
    }

    fun setMp4MultiThreadCount(count: Int) {
        appScope.launchStartupTask("setMp4MultiThreadCount") {
            settingsStore.setMp4MultiThreadCount(count)
        }
    }

    init {
        appScope.launchStartupTask("legacyDataMigration") {
            // 旧 DataStore 历史/收藏/搜索词一次性迁入 Room（幂等，失败不写标记下次重试）
            runLegacyMigrationSafely(
                migrate = { LegacyDataMigrator(appContext, database).migrateIfNeeded() }
            )
        }
        appScope.launchStartupTask("categoryCacheLimits") {
            // 错开首页首帧与图片加载，避免启动期扫盘争抢 I/O
            delay(1_500)
            // 按用户设置的分类缓存上限下发（并在设置变化时同步更新）
            settingsStore.settings
                .map {
                    CategoryCacheLimits(
                        mediaLimitBytes = it.mediaCacheLimitBytes,
                        mp4RangeLimitBytes = it.mp4RangeCacheLimitBytes,
                        imageLimitBytes = it.imageCacheLimitBytes,
                        pageMaxEntries = it.pageCacheMaxEntries
                    )
                }
                .distinctUntilChanged()
                .collect { limits ->
                    cacheManager.applyCategoryLimits(limits)
                }
        }
        appScope.launchStartupTask("siteConfigRefresh") {
            // 错开首页首帧与抓取；远程配置只落缓存，下次冷启动生效
            delay(2_000)
            siteConfigStore.refreshFromNetwork(BuildConfig.SITE_CONFIG_URL)
        }
        appScope.launchStartupTask("peerVideoHintPrune") {
            // 冷启动清理过期对端详情提示（按时间节流，不在每次 upsert 路径做全表 DELETE）
            delay(1_500)
            PeerVideoHintPruner(database.peerVideoHintDao()).pruneIfNeeded()
        }
        appScope.launchStartupTask("actressAvatarNegativePrune") {
            // 冷启动清理过期创作者头像负缓存（按时间节流，不在负缓存写入路径做全表 DELETE）
            delay(1_500)
            ActressAvatarNegativePruner(database.actressAvatarNegativeDao()).pruneIfNeeded()
        }
    }
}

/** 让 Compose 层级可以直接拿到容器中的仓库 */
val LocalAppContainer = staticCompositionLocalOf<AppContainer> {
    error("AppContainer 尚未提供")
}
