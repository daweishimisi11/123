package com.av123.video.data.workspace

import android.content.Context
import com.av123.video.data.db.VideoHubDatabase
import com.av123.video.data.db.transactionRunner
import com.av123.video.data.repository.ActressAvatarStore
import com.av123.video.data.repository.ActressOverrideRepository
import com.av123.video.data.repository.FavoriteRepository
import com.av123.video.data.repository.FollowedActressRepository
import com.av123.video.data.repository.HistoryRepository
import com.av123.video.data.repository.PageCacheStore
import com.av123.video.data.repository.SearchHistoryRepository
import com.av123.video.data.source.DEFAULT_WORKSPACE_ID
import kotlinx.coroutines.CoroutineScope
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 单个隔离空间的最小容器：
 * - 持有该空间独立的 Room 数据库实例、本地头像目录与基础用户数据仓储；
 * - 仅当 `spec.supportsCrossSite == true`（`default` 空间）时允许与跨站解析器协同，
 *   `guru` 等独立空间不挂载任何 `CrossSite*` 组件。
 */
class WorkspaceContainer(
    val spec: WorkspaceSpec,
    val database: VideoHubDatabase,
    val avatarDir: File,
    val pageCacheStore: PageCacheStore,
    val historyRepository: HistoryRepository,
    val favoriteRepository: FavoriteRepository,
    val followedActressRepository: FollowedActressRepository,
    val searchHistoryRepository: SearchHistoryRepository,
    val actressOverrideRepository: ActressOverrideRepository
) {
    val workspaceId: String get() = spec.workspaceId
    val supportsCrossSite: Boolean get() = spec.supportsCrossSite
}

/**
 * 多空间容器管理器：
 * - `default` 空间直接复用既有 [AppContainer] 单例数据库与仓储，保证零启动开销与零行为回归；
 * - 其他空间（如 `guru` → `space_guru.db`）按需懒加载创建独立 Room 数据库与独立头像目录。
 */
class WorkspaceContainerManager(
    context: Context,
    private val scope: CoroutineScope,
    val registry: WorkspaceRegistry,
    defaultContainer: WorkspaceContainer
) {
    private val appContext = context.applicationContext
    private val containers = ConcurrentHashMap<String, WorkspaceContainer>().apply {
        put(defaultContainer.workspaceId, defaultContainer)
    }

    fun defaultContainer(): WorkspaceContainer =
        containers.getValue(DEFAULT_WORKSPACE_ID)

    fun containerForWorkspace(workspaceId: String?): WorkspaceContainer {
        val spec = registry.specForWorkspace(workspaceId)
        containers[spec.workspaceId]?.let { return it }
        return synchronized(this) {
            containers[spec.workspaceId] ?: createIsolatedContainer(spec).also { created ->
                containers[spec.workspaceId] = created
            }
        }
    }

    fun containerForSite(siteId: String?): WorkspaceContainer =
        containerForWorkspace(registry.workspaceIdForSite(siteId))

    /**
     * 仅返回已加载或磁盘上已存在的空间容器（不主动创建空库文件），
     * 供跨空间统计总览等只读聚合场景使用。
     */
    fun containerForWorkspaceIfExists(workspaceId: String?): WorkspaceContainer? {
        val spec = registry.specForWorkspace(workspaceId)
        containers[spec.workspaceId]?.let { return it }
        if (spec.workspaceId == DEFAULT_WORKSPACE_ID) return defaultContainer()
        if (!appContext.getDatabasePath(spec.databaseName).exists()) return null
        return containerForWorkspace(spec.workspaceId)
    }

    fun loadedWorkspaceIds(): Set<String> = containers.keys.toSet()

    private fun createIsolatedContainer(spec: WorkspaceSpec): WorkspaceContainer {
        val db = VideoHubDatabase.create(appContext, spec.databaseName)
        val txRunner = db.transactionRunner()
        val avatarDir = File(appContext.filesDir, spec.avatarDirName)
        return WorkspaceContainer(
            spec = spec,
            database = db,
            avatarDir = avatarDir,
            pageCacheStore = PageCacheStore(db.pageCacheDao()),
            historyRepository = HistoryRepository(
                historyDao = db.historyDao(),
                dailyDao = db.watchDailyDao(),
                externalScope = scope,
                transactionRunner = txRunner
            ),
            favoriteRepository = FavoriteRepository(
                favoriteDao = db.favoriteDao(),
                groupDao = db.favoriteGroupDao(),
                transactionRunner = txRunner
            ),
            followedActressRepository = FollowedActressRepository(
                dao = db.followedActressDao(),
                groupDao = db.followedActressGroupDao(),
                feedDao = db.followedActressFeedDao(),
                transactionRunner = txRunner,
                actressMappingDao = if (spec.supportsCrossSite) db.actressMappingDao() else null,
                actressOverrideDao = db.actressOverrideDao()
            ),
            searchHistoryRepository = SearchHistoryRepository(
                searchKeywordDao = db.searchKeywordDao(),
                transactionRunner = txRunner
            ),
            actressOverrideRepository = ActressOverrideRepository(
                overrideDao = db.actressOverrideDao(),
                followedActressDao = db.followedActressDao(),
                crossSiteActressResolver = null,
                onDeleteLocalAvatar = { url ->
                    ActressAvatarStore.deleteLocalAvatarIfOwned(appContext, url, avatarDir)
                },
                transactionRunner = txRunner
            )
        )
    }
}
