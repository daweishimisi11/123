package com.av123.video.ui.screens.detail

import com.av123.video.data.db.FavoriteDao
import com.av123.video.data.db.FavoriteEntity
import com.av123.video.data.db.FavoriteGroupDao
import com.av123.video.data.db.FavoriteGroupEntity
import com.av123.video.data.db.FavoriteGroupItemEntity
import com.av123.video.data.db.HistoryDao
import com.av123.video.data.db.HistoryEntity
import com.av123.video.data.db.PageCacheDao
import com.av123.video.data.db.PageCacheEntity
import com.av123.video.data.db.PageCacheStatRow
import com.av123.video.data.db.WatchDailyDao
import com.av123.video.data.db.WatchDailyEntity
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Video
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.prefs.DefaultVideoQuality
import com.av123.video.data.repository.FavoriteRepository
import com.av123.video.data.repository.HistoryRepository
import com.av123.video.data.repository.ManualCoverRepository
import com.av123.video.data.repository.PageCacheStore
import com.av123.video.data.repository.PlaybackSource
import com.av123.video.data.repository.VideoRepository
import com.av123.video.data.source.VideoDataSource
import com.av123.video.data.source.VideoDetail
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** 单元测试用内存 DAO：历史行按 (siteId, videoId) 复合主键存储 */
internal class FakeHistoryDao : HistoryDao {
    val rows = linkedMapOf<Pair<String, String>, HistoryEntity>()
    var upsertCalls = 0
        private set

    private val _all = MutableStateFlow<List<HistoryEntity>>(emptyList())
    private fun publish() {
        _all.value = rows.values.sortedByDescending { it.watchedAt }
    }

    override fun observeAll(): Flow<List<HistoryEntity>> = _all
    override fun observeCount(): Flow<Int> = _all.map { it.size }
    override suspend fun getAll(): List<HistoryEntity> = _all.value
    override suspend fun get(siteId: String, videoId: String): HistoryEntity? = rows[siteId to videoId]
    override suspend fun upsert(entity: HistoryEntity) {
        upsertCalls++
        rows[entity.siteId to entity.videoId] = entity
        publish()
    }

    override suspend fun upsertAll(entities: List<HistoryEntity>) {
        entities.forEach { rows[it.siteId to it.videoId] = it }
        publish()
    }

    override suspend fun delete(siteId: String, videoId: String) {
        rows.remove(siteId to videoId)
        publish()
    }

    override suspend fun deleteChunk(siteId: String, videoIds: Collection<String>) {
        videoIds.forEach { rows.remove(siteId to it) }
        publish()
    }

    override suspend fun clear() {
        rows.clear()
        publish()
    }

    override suspend fun count(): Int = rows.size
    override suspend fun oldest(limit: Int): List<HistoryEntity> =
        rows.values.sortedBy { it.watchedAt }.take(limit)
}

internal class FakeWatchDailyDao : WatchDailyDao {
    private val rows = linkedMapOf<String, WatchDailyEntity>()
    private val _day = MutableStateFlow(0L)

    override suspend fun insertIfAbsent(entity: WatchDailyEntity) {
        synchronized(rows) { rows.putIfAbsent(entity.day, entity) }
    }

    override suspend fun addPlayTime(day: String, deltaMs: Long, updatedAt: Long): Int {
        synchronized(rows) {
            val current = rows[day] ?: WatchDailyEntity(day, 0L, updatedAt)
            rows[day] = current.copy(playMs = current.playMs + deltaMs, updatedAt = updatedAt)
        }
        return 1
    }

    override suspend fun range(start: String, end: String): List<WatchDailyEntity> =
        synchronized(rows) { rows.values.filter { it.day in start..end } }

    override suspend fun all(): List<WatchDailyEntity> =
        synchronized(rows) { rows.values.toList() }

    override suspend fun upsertAll(entities: List<WatchDailyEntity>) {
        synchronized(rows) { entities.forEach { rows[it.day] = it } }
    }

    /** 测试只读查询：指定日期已落库的观看时长 */
    fun playMsOf(day: String): Long = synchronized(rows) { rows[day]?.playMs ?: 0L }

    override fun observeDayPlayMs(day: String): Flow<Long> = _day
    override fun observeTotalPlayMs(): Flow<Long> = _day
}

internal class FakeFavoriteDao : FavoriteDao {
    private val _all = MutableStateFlow<List<FavoriteEntity>>(emptyList())

    override fun observeAll(): Flow<List<FavoriteEntity>> = _all
    override fun observeIsFavorite(siteId: String, videoId: String): Flow<Int?> = _all.map { list ->
        if (list.any { it.siteId == siteId && it.videoId == videoId }) 1 else null
    }

    override fun observeCount(): Flow<Int> = _all.map { it.size }
    override suspend fun insertIfAbsent(entity: FavoriteEntity) {
        if (_all.value.none { it.siteId == entity.siteId && it.videoId == entity.videoId }) {
            _all.value = _all.value + entity
        }
    }

    override suspend fun delete(siteId: String, videoId: String) {
        _all.value = _all.value.filterNot { it.siteId == siteId && it.videoId == videoId }
    }

    override suspend fun deleteChunk(siteId: String, videoIds: Collection<String>) {
        _all.value = _all.value.filterNot { it.siteId == siteId && it.videoId in videoIds }
    }

    override suspend fun upsertAll(entities: List<FavoriteEntity>) {
        entities.forEach { insertIfAbsent(it) }
    }

    override suspend fun getAll(): List<FavoriteEntity> = _all.value
    override suspend fun clear() {
        _all.value = emptyList()
    }
}

internal class FakeFavoriteGroupDao : FavoriteGroupDao {
    private val groups = linkedMapOf<Long, FavoriteGroupEntity>()
    private val items = linkedMapOf<Pair<Long, Pair<String, String>>, FavoriteGroupItemEntity>()
    private val _groups = MutableStateFlow<List<FavoriteGroupEntity>>(emptyList())
    private val _items = MutableStateFlow<List<FavoriteGroupItemEntity>>(emptyList())

    private fun List<FavoriteGroupEntity>.sortedByOrder() =
        sortedWith(
            compareBy<FavoriteGroupEntity> { it.sortOrder }
                .thenByDescending { it.createdAt }
                .thenBy { it.groupId }
        )

    private fun publish() {
        _groups.value = groups.values.toList().sortedByOrder()
        _items.value = items.values.toList()
    }

    override fun observeGroups(): Flow<List<FavoriteGroupEntity>> = _groups
    override fun observeItems(): Flow<List<FavoriteGroupItemEntity>> = _items
    override suspend fun getAll(): List<FavoriteGroupEntity> = groups.values.toList().sortedByOrder()
    override suspend fun nextSortOrder(): Int =
        (groups.values.maxOfOrNull { it.sortOrder } ?: -1) + 1
    override suspend fun getAllItems(): List<FavoriteGroupItemEntity> = items.values.toList()
    override suspend fun count(): Int = groups.size
    override suspend fun findByName(name: String): FavoriteGroupEntity? =
        groups.values.firstOrNull { it.name == name }

    override suspend fun get(groupId: Long): FavoriteGroupEntity? = groups[groupId]
    override suspend fun insert(entity: FavoriteGroupEntity): Long {
        val id = (groups.keys.maxOrNull() ?: 0L) + 1L
        groups[id] = entity.copy(groupId = id)
        publish()
        return id
    }

    override suspend fun rename(groupId: Long, name: String) {
        groups[groupId]?.let { groups[groupId] = it.copy(name = name) }
        publish()
    }

    override suspend fun setSortOrder(groupId: Long, sortOrder: Int) {
        groups[groupId]?.let { groups[groupId] = it.copy(sortOrder = sortOrder) }
        publish()
    }

    override suspend fun delete(groupId: Long) {
        groups.remove(groupId)
        items.keys.removeAll { it.first == groupId }
        publish()
    }

    override suspend fun upsertItems(newItems: List<FavoriteGroupItemEntity>) {
        newItems.forEach { items[it.groupId to (it.siteId to it.videoId)] = it }
        publish()
    }

    override suspend fun removeItemsChunk(
        groupId: Long,
        siteId: String,
        videoIds: Collection<String>
    ) {
        videoIds.forEach { items.remove(groupId to (siteId to it)) }
        publish()
    }
}

internal class FakePageCacheDao : PageCacheDao {
    val entries = linkedMapOf<String, PageCacheEntity>()
    override suspend fun getAll(): List<PageCacheEntity> = entries.values.toList()
    override suspend fun getAllForHydration(): List<PageCacheEntity> = entries.values.toList()
    override suspend fun detailKeysBeyond(keep: Int): List<String> = emptyList()
    override suspend fun allKeysBeyond(keep: Int): List<String> = emptyList()
    override suspend fun deleteByKeysChunk(cacheKeys: List<String>) = cacheKeys.forEach(entries::remove)
    override suspend fun totalBytes(): Long = entries.values.sumOf { it.payloadJson.length.toLong() }
    override suspend fun stats(): List<PageCacheStatRow> =
        entries.values.map { PageCacheStatRow(it.cacheKey, it.payloadJson.length.toLong()) }
    override suspend fun get(cacheKey: String): PageCacheEntity? = entries[cacheKey]
    override suspend fun upsert(entity: PageCacheEntity) {
        entries[entity.cacheKey] = entity
    }

    override suspend fun delete(cacheKey: String) {
        entries.remove(cacheKey)
    }

    override suspend fun clear() = entries.clear()
}

internal class FakeVideoDataSource(
    override val siteId: String,
    private val video: Video
) : VideoDataSource {
    override suspend fun fetchHomeFeed(): HomeFeed =
        HomeFeed(emptyList(), emptyList(), emptyList(), listOf(video), emptyMap(), siteId = siteId)

    override suspend fun fetchByCategory(category: String, page: Int): CategoryPage =
        CategoryPage(listOf(video))

    override suspend fun fetchByPath(
        path: String,
        label: String,
        page: Int,
        params: Map<String, String>
    ): CategoryPage = CategoryPage(listOf(video))

    override suspend fun fetchVideoDetail(reference: Video): VideoDetail = VideoDetail(video)
    override suspend fun search(keyword: String, page: Int): CategoryPage = CategoryPage(emptyList())
    override suspend fun parseRelatedFromRenderedHtml(
        html: String,
        baseUrlHint: String
    ): List<Video> = emptyList()
}

/** 建好一整套假依赖的 DetailViewModel，测试可通过 sink 观测落盘调用 */
internal fun createDetailViewModel(
    video: Video,
    historyDao: FakeHistoryDao = FakeHistoryDao(),
    watchDailyDao: FakeWatchDailyDao = FakeWatchDailyDao(),
    sink: PlaybackProgressSink? = null,
    siteId: String = video.siteId,
    videoRepository: VideoRepository? = null,
    playbackValidator: suspend (url: String, headers: Map<String, String>) -> Boolean = { _, _ -> true },
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    manualCoverRepository: ManualCoverRepository? = null,
    offlineMp4SourceProvider: ((storageKey: String, episodeIndex: Int) -> PlaybackSource?)? = null,
    offlineMp4SnapshotProvider: ((storageKey: String) -> Pair<Int, Video>?)? = null,
    defaultVideoQualityProvider: () -> DefaultVideoQuality = { DefaultVideoQuality.HIGHEST }
): DetailViewModel {
    val scope = CoroutineScope(Dispatchers.Default)
    val pageCacheDao = FakePageCacheDao()
    val resolvedRepository = videoRepository ?: VideoRepository(
        FakeVideoDataSource(siteId, video),
        scope,
        ErrorReporter(),
        PageCacheStore(pageCacheDao)
    )
    return DetailViewModel(
        videoRepository = resolvedRepository,
        historyRepository = HistoryRepository(historyDao, watchDailyDao, scope),
        favoriteRepository = FavoriteRepository(FakeFavoriteDao(), FakeFavoriteGroupDao()),
        videoId = video.id,
        onDiskCacheCommitted = {},
        siteId = siteId,
        progressSink = sink,
        playbackValidator = playbackValidator,
        ioDispatcher = ioDispatcher,
        manualCoverRepository = manualCoverRepository,
        offlineMp4SourceProvider = offlineMp4SourceProvider,
        offlineMp4SnapshotProvider = offlineMp4SnapshotProvider,
        defaultVideoQualityProvider = defaultVideoQualityProvider
    )
}
