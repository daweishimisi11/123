package com.av123.video.ui.screens.detail

import com.av123.video.data.crosssite.HornyjavCoverFetcher
import com.av123.video.data.db.CoverMappingDao
import com.av123.video.data.db.CoverMappingEntity
import com.av123.video.data.db.ManualCoverDao
import com.av123.video.data.db.ManualCoverEntity
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Video
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.repository.ManualCoverRepository
import com.av123.video.data.repository.PageCacheStore
import com.av123.video.data.repository.PlaybackSource
import com.av123.video.data.repository.VideoRepository
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.VideoDataSource
import com.av123.video.data.source.VideoDetail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class DetailManualCoverTest {

    private class FakeManualCoverDao : ManualCoverDao {
        val store = linkedMapOf<String, ManualCoverEntity>()
        override suspend fun get(normalizedCode: String): ManualCoverEntity? = store[normalizedCode]
        override suspend fun getBatch(codes: List<String>): List<ManualCoverEntity> =
            codes.mapNotNull { store[it] }
        override suspend fun upsert(entity: ManualCoverEntity) {
            store[entity.normalizedCode] = entity
        }
        override suspend fun delete(normalizedCode: String) {
            store.remove(normalizedCode)
        }
        override suspend fun clear() {
            store.clear()
        }
    }

    private class FakeCoverMappingDao : CoverMappingDao {
        val store = linkedMapOf<String, CoverMappingEntity>()
        val deletedCodes = mutableListOf<String>()
        override suspend fun get(normalizedCode: String): CoverMappingEntity? = store[normalizedCode]
        override suspend fun getBatch(codes: List<String>): List<CoverMappingEntity> =
            codes.mapNotNull { store[it] }
        override suspend fun upsert(entity: CoverMappingEntity) {
            store[entity.normalizedCode] = entity
        }
        override suspend fun delete(normalizedCode: String) {
            deletedCodes += normalizedCode
            store.remove(normalizedCode)
        }
        override suspend fun deleteExpired(nowMs: Long) {
            store.entries.removeIf { it.value.expiresAt in 1 until nowMs }
        }
        override suspend fun clear() {
            store.clear()
        }
    }

    private class SequenceVideoDataSource(
        override val siteId: String,
        var detailVideo: Video,
        var feedVideo: Video = detailVideo
    ) : VideoDataSource {
        var failDetail = false
        var detailCalls = 0

        override suspend fun fetchHomeFeed(): HomeFeed =
            HomeFeed(emptyList(), emptyList(), emptyList(), listOf(feedVideo), emptyMap(), siteId = siteId)

        override suspend fun fetchByCategory(category: String, page: Int): CategoryPage =
            CategoryPage(listOf(feedVideo))

        override suspend fun fetchByPath(
            path: String,
            label: String,
            page: Int,
            params: Map<String, String>
        ): CategoryPage = CategoryPage(listOf(feedVideo))

        override suspend fun fetchVideoDetail(reference: Video): VideoDetail {
            detailCalls++
            if (failDetail) throw IOException("detail refresh failed")
            return VideoDetail(detailVideo)
        }

        override suspend fun search(keyword: String, page: Int): CategoryPage =
            CategoryPage(emptyList())

        override suspend fun parseRelatedFromRenderedHtml(
            html: String,
            baseUrlHint: String
        ): List<Video> = emptyList()
    }

    private val createdViewModels = mutableListOf<DetailViewModel>()
    private val collectScopes = mutableListOf<CoroutineScope>()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        collectScopes.forEach { it.cancel() }
        collectScopes.clear()
        createdViewModels.forEach { it.clearForTest() }
        createdViewModels.clear()
        Dispatchers.resetMain()
    }

    private fun awaitUntil(message: String, timeoutMs: Long = 5_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) {
                fail("等待超时: $message")
            }
            Thread.sleep(10)
        }
    }

    private fun fetcher(validUrls: Set<String>): HornyjavCoverFetcher {
        val validBytes = "VALID-IMAGE".toByteArray()
        return HornyjavCoverFetcher(
            fetchBytes = { url -> if (url in validUrls) validBytes else null },
            decodeBounds = { bytes -> if (bytes.contentEquals(validBytes)) 800 to 538 else null }
        )
    }

    private data class Harness(
        val viewModel: DetailViewModel,
        val manualDao: FakeManualCoverDao,
        val coverDao: FakeCoverMappingDao,
        val pageCacheDao: FakePageCacheDao,
        val source: SequenceVideoDataSource,
        val feedbacks: MutableList<CoverActionFeedback>
    )

    private fun createHarness(
        initialVideo: Video,
        validFetcherUrls: Set<String> = emptySet(),
        manualRecords: List<ManualCoverEntity> = emptyList(),
        cachedPlayback: PlaybackSource? = null,
        feedVideo: Video = initialVideo
    ): Harness {
        val manualDao = FakeManualCoverDao().apply {
            manualRecords.forEach { store[it.normalizedCode] = it }
        }
        val coverDao = FakeCoverMappingDao()
        val pageCacheDao = FakePageCacheDao()
        val pageCacheStore = PageCacheStore(pageCacheDao)
        val source = SequenceVideoDataSource(initialVideo.siteId, initialVideo, feedVideo)
        val videoRepository = VideoRepository(
            source,
            CoroutineScope(Dispatchers.Default),
            ErrorReporter(),
            pageCacheStore
        )
        cachedPlayback?.let { videoRepository.savePlayback(initialVideo.id, 0, it, initialVideo.siteId) }
        val manualRepository = ManualCoverRepository(
            manualCoverDao = manualDao,
            coverMappingDao = coverDao,
            hornyjavCoverFetcher = fetcher(validFetcherUrls),
            pageCacheStore = pageCacheStore,
            clockMs = { 1000L }
        )
        val viewModel = createDetailViewModel(
            initialVideo,
            videoRepository = videoRepository,
            manualCoverRepository = manualRepository
        ).also { createdViewModels += it }
        val feedbacks = mutableListOf<CoverActionFeedback>()
        val collectorScope = CoroutineScope(Dispatchers.Unconfined)
        collectScopes += collectorScope
        collectorScope.launch {
            viewModel.coverActionFeedback.collect { feedbacks += it }
        }
        return Harness(viewModel, manualDao, coverDao, pageCacheDao, source, feedbacks)
    }

    private fun ltxVideo(
        coverUrl: String = "https://icdn.123av.me/img2/s800/16/sdab-047/cover.jpg",
        fallbackCoverUrl: String = "https://ltx.example/sdab-047.webp",
        isManualCover: Boolean = false
    ) = Video(
        id = "sdab-047",
        title = "SDAB-047",
        category = "",
        code = "SDAB-047",
        coverUrl = coverUrl,
        fallbackCoverUrl = fallbackCoverUrl,
        siteId = LTXJAV_SITE_ID,
        isManualCover = isManualCover
    )

    @Test
    fun `replace cover updates only cover fields and keeps playback state`() {
        val video = ltxVideo()
        val cachedPlayback = PlaybackSource(
            "https://cdn.example/sdab-047.m3u8",
            mapOf("Referer" to "https://ltx.example")
        )
        val harness = createHarness(
            initialVideo = video,
            validFetcherUrls = setOf("https://image.hornyjav.com/image/sdab-047-rm.jpg"),
            cachedPlayback = cachedPlayback
        )

        awaitUntil("详情加载") { harness.viewModel.video.value?.id == video.id }
        val playbackBefore = harness.viewModel.playback.value

        harness.viewModel.toggleManualCover()
        awaitUntil("封面替换完成") { harness.viewModel.video.value?.isManualCover == true }
        awaitUntil("收到成功反馈") { CoverActionFeedback.REPLACED in harness.feedbacks }

        val updated = harness.viewModel.video.value!!
        assertEquals("https://image.hornyjav.com/image/sdab-047-rm.jpg", updated.coverUrl)
        assertEquals("https://ltx.example/sdab-047.webp", updated.fallbackCoverUrl)
        assertFalse(updated.isCoverResolvedFromPeer)
        assertTrue(updated.isManualCover)
        assertTrue(harness.viewModel.canRestoreManualCover.value)
        assertEquals("hornyjav", harness.manualDao.store["SDAB-047"]?.source)
        assertTrue("SDAB-047" in harness.coverDao.deletedCodes)
        assertEquals("替换封面不得重置播放源", playbackBefore, harness.viewModel.playback.value)
    }

    @Test
    fun `replace cover failure keeps 123 placeholder unchanged`() {
        val video = Video(
            id = "sdab-047",
            title = "SDAB-047",
            category = "",
            code = "SDAB-047",
            coverUrl = "https://icdn.123av.me/img2/s800/16/sdab-047/cover.jpg",
            siteId = DEFAULT_SITE_ID
        )
        val harness = createHarness(initialVideo = video, validFetcherUrls = emptySet())
        awaitUntil("详情加载") { harness.viewModel.video.value?.id == video.id }

        harness.viewModel.toggleManualCover()
        awaitUntil("收到失败反馈") { CoverActionFeedback.REPLACE_FAILED in harness.feedbacks }

        val updated = harness.viewModel.video.value!!
        assertFalse(updated.isManualCover)
        assertFalse(harness.viewModel.canRestoreManualCover.value)
        assertEquals(video.coverUrl, updated.coverUrl)
        assertTrue(harness.manualDao.store.isEmpty())
    }

    @Test
    fun `replace cover failure on ltx pins ltx original cover`() {
        val video = ltxVideo()
        val harness = createHarness(initialVideo = video, validFetcherUrls = emptySet())
        awaitUntil("详情加载") { harness.viewModel.video.value?.id == video.id }

        harness.viewModel.toggleManualCover()
        awaitUntil("收到 LTX 回退反馈") { CoverActionFeedback.FALLBACK_LTX in harness.feedbacks }

        val updated = harness.viewModel.video.value!!
        assertEquals("https://ltx.example/sdab-047.webp", updated.coverUrl)
        assertEquals("", updated.fallbackCoverUrl)
        assertTrue(updated.isManualCover)
        assertFalse(harness.viewModel.canRestoreManualCover.value)
        assertEquals("ltx_fallback", harness.manualDao.store["SDAB-047"]?.source)

        // 再次点击应重试替换，而非误触发恢复默认删除 ltx_fallback 记录
        harness.viewModel.toggleManualCover()
        awaitUntil("重试收到失败反馈") { CoverActionFeedback.REPLACE_FAILED in harness.feedbacks }
        assertFalse(harness.viewModel.canRestoreManualCover.value)
        assertEquals("ltx_fallback", harness.manualDao.store["SDAB-047"]?.source)
    }

    @Test
    fun `loading existing ltx_fallback record keeps replace cover action`() {
        val video = ltxVideo(isManualCover = true)
        val harness = createHarness(
            initialVideo = video,
            validFetcherUrls = emptySet(),
            manualRecords = listOf(
                ManualCoverEntity(
                    normalizedCode = "SDAB-047",
                    coverUrl = "https://ltx.example/sdab-047.webp",
                    source = "ltx_fallback",
                    updatedAt = 1L
                )
            )
        )
        awaitUntil("详情加载") { harness.viewModel.video.value?.id == video.id }
        assertTrue(harness.viewModel.video.value?.isManualCover == true)
        assertFalse(harness.viewModel.canRestoreManualCover.value)
    }

    @Test
    fun `restore default refreshes cover and clears manual flag while keeping playback`() {
        val manualVideo = ltxVideo(
            coverUrl = "https://image.hornyjav.com/image/sdab-047-rm.jpg",
            isManualCover = true
        )
        val refreshedVideo = ltxVideo(
            coverUrl = "https://icdn.123av.me/img2/s800/16/sdab-047/cover.jpg",
            fallbackCoverUrl = "",
            isManualCover = false
        )
        val harness = createHarness(
            initialVideo = manualVideo,
            manualRecords = listOf(
                ManualCoverEntity(
                    normalizedCode = "SDAB-047",
                    coverUrl = "https://image.hornyjav.com/image/sdab-047-rm.jpg",
                    source = "hornyjav",
                    updatedAt = 1L
                )
            ),
            feedVideo = refreshedVideo
        )
        awaitUntil("详情加载") { harness.viewModel.video.value?.id == manualVideo.id }
        assertTrue(harness.viewModel.video.value?.isManualCover == true)
        awaitUntil("可恢复默认封面状态同步") { harness.viewModel.canRestoreManualCover.value }

        harness.source.detailVideo = refreshedVideo
        harness.viewModel.toggleManualCover()
        awaitUntil("收到恢复成功反馈") { CoverActionFeedback.RESTORED in harness.feedbacks }

        val updated = harness.viewModel.video.value!!
        assertFalse(updated.isManualCover)
        assertFalse(harness.viewModel.canRestoreManualCover.value)
        assertEquals(refreshedVideo.coverUrl, updated.coverUrl)
        assertEquals(refreshedVideo.fallbackCoverUrl, updated.fallbackCoverUrl)
        assertFalse(updated.isCoverResolvedFromPeer)
        assertTrue(harness.manualDao.store.isEmpty())
        assertTrue("SDAB-047" in harness.coverDao.deletedCodes)
    }

    @Test
    fun `restore default failure still clears manual flag and falls back to old fallback`() {
        val manualVideo = ltxVideo(
            coverUrl = "https://image.hornyjav.com/image/sdab-047-rm.jpg",
            fallbackCoverUrl = "https://ltx.example/sdab-047.webp",
            isManualCover = true
        )
        val harness = createHarness(
            initialVideo = manualVideo,
            manualRecords = listOf(
                ManualCoverEntity(
                    normalizedCode = "SDAB-047",
                    coverUrl = "https://image.hornyjav.com/image/sdab-047-rm.jpg",
                    source = "hornyjav",
                    updatedAt = 1L
                )
            )
        )
        awaitUntil("详情加载") { harness.viewModel.video.value?.id == manualVideo.id }

        harness.source.failDetail = true
        harness.viewModel.toggleManualCover()
        awaitUntil("收到恢复失败反馈") { CoverActionFeedback.RESTORE_FAILED in harness.feedbacks }

        val updated = harness.viewModel.video.value!!
        assertFalse(updated.isManualCover)
        assertEquals("https://ltx.example/sdab-047.webp", updated.coverUrl)
        assertEquals("", updated.fallbackCoverUrl)
        assertTrue(harness.manualDao.store.isEmpty())
    }
}
