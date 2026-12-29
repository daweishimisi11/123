package com.av123.video.ui.screens.detail

import com.av123.video.data.db.AppJson
import com.av123.video.data.db.HistoryEntity
import com.av123.video.data.model.Episode
import com.av123.video.data.model.Video
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.playback.MediaCache
import com.av123.video.data.prefs.DefaultVideoQuality
import com.av123.video.data.prefs.parseQualityHeight
import com.av123.video.data.prefs.selectPreferredQualityIndex
import com.av123.video.data.repository.PageCacheStore
import com.av123.video.data.repository.PlaybackSource
import com.av123.video.data.repository.VideoRepository
import com.av123.video.data.source.GURU_SITE_ID
import com.av123.video.data.source.SiteConfigLoader
import com.av123.video.data.source.SiteRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** 覆盖 MP4 默认清晰度策略以及「已下载离线 MP4 不被历史未下载清晰度覆盖」边界回归 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailMp4OfflineAndQualityTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val created = mutableListOf<DetailViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        created.forEach { it.clearForTest() }
        created.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun `parseQualityHeight and selectPreferredQualityIndex honor all preferences`() {
        assertEquals(2160, parseQualityHeight("2160p"))
        assertEquals(2160, parseQualityHeight("4K"))
        assertEquals(1080, parseQualityHeight("1080p"))
        assertEquals(720, parseQualityHeight("720p"))
        assertEquals(480, parseQualityHeight("480p"))
        assertEquals(0, parseQualityHeight("default"))

        val episodes = listOf(
            Episode(name = "1080p", url = "https://cdn.example/1080.mp4"),
            Episode(name = "720p", url = "https://cdn.example/720.mp4"),
            Episode(name = "480p", url = "https://cdn.example/480.mp4")
        )
        assertEquals(0, selectPreferredQualityIndex(episodes, DefaultVideoQuality.HIGHEST))
        assertEquals(1, selectPreferredQualityIndex(episodes, DefaultVideoQuality.P720))
        assertEquals(2, selectPreferredQualityIndex(episodes, DefaultVideoQuality.P480))
        assertEquals(
            1,
            selectPreferredQualityIndex(
                episodes,
                DefaultVideoQuality.SITE_DEFAULT,
                preferredUrlHint = "https://cdn.example/720.mp4"
            )
        )
        // 无 720p 时 P720 回退至不超过 720p 的最高档（480p）
        val no720 = listOf(
            Episode(name = "1080p", url = "https://cdn.example/1080.mp4"),
            Episode(name = "480p", url = "https://cdn.example/480.mp4")
        )
        assertEquals(1, selectPreferredQualityIndex(no720, DefaultVideoQuality.P720))
        // 全部高于 480p 时 P480 回退最低档
        val highOnly = listOf(
            Episode(name = "1080p", url = "https://cdn.example/1080.mp4"),
            Episode(name = "720p", url = "https://cdn.example/720.mp4")
        )
        assertEquals(1, selectPreferredQualityIndex(highOnly, DefaultVideoQuality.P480))
    }

    @Test
    fun `detail keeps cached offline mp4 at index 0 when history points to uncached index 1`() {
        val video = sampleGuruVideo()
        val historyDao = FakeHistoryDao().apply {
            rows[GURU_SITE_ID to video.id] = HistoryEntity(
                siteId = GURU_SITE_ID,
                videoId = video.id,
                videoJson = AppJson.encodeToString(Video.serializer(), video),
                positionMs = 45_000L,
                durationMs = 300_000L,
                watchedAt = 1_000L,
                episodeIndex = 1 // 历史记录为 720p（未离线）
            )
        }
        val local1080 = PlaybackSource("file:///data/user/0/pkg/files/offline-mp4/ep0.mp4")
        val storageKey = MediaCache.storageKey(GURU_SITE_ID, video.id)

        val vm = createGuruViewModel(
            video = video,
            historyDao = historyDao,
            offlineMp4SourceProvider = { key, epIdx ->
                if (key == storageKey && epIdx == 0) local1080 else null
            },
            offlineMp4SnapshotProvider = { key ->
                if (key == storageKey) 0 to video else null
            }
        ).also { created += it }

        assertEquals(0, vm.selectedEpisodeIndex.value)
        assertEquals(local1080.url, vm.playback.value?.url)
    }

    @Test
    fun `detail switches to history episode when that episode also has an offline mp4`() {
        val video = sampleGuruVideo()
        val historyDao = FakeHistoryDao().apply {
            rows[GURU_SITE_ID to video.id] = HistoryEntity(
                siteId = GURU_SITE_ID,
                videoId = video.id,
                videoJson = AppJson.encodeToString(Video.serializer(), video),
                positionMs = 60_000L,
                durationMs = 300_000L,
                watchedAt = 2_000L,
                episodeIndex = 1 // 历史记录 720p 已离线
            )
        }
        val local1080 = PlaybackSource("file:///data/user/0/pkg/files/offline-mp4/ep0.mp4")
        val local720 = PlaybackSource("file:///data/user/0/pkg/files/offline-mp4/ep1.mp4")
        val storageKey = MediaCache.storageKey(GURU_SITE_ID, video.id)

        val vm = createGuruViewModel(
            video = video,
            historyDao = historyDao,
            offlineMp4SourceProvider = { key, epIdx ->
                if (key != storageKey) null
                else when (epIdx) {
                    0 -> local1080
                    1 -> local720
                    else -> null
                }
            },
            offlineMp4SnapshotProvider = { key ->
                if (key == storageKey) 0 to video else null
            }
        ).also { created += it }

        assertEquals(1, vm.selectedEpisodeIndex.value)
        assertEquals(local720.url, vm.playback.value?.url)
    }

    @Test
    fun `detail applies preferred default quality for fresh online guru video`() {
        val video = sampleGuruVideo()

        val vm = createGuruViewModel(
            video = video,
            defaultVideoQualityProvider = { DefaultVideoQuality.P720 }
        ).also { created += it }

        assertEquals(1, vm.selectedEpisodeIndex.value)
    }

    @Test
    fun `detail applies site default quality using embedUrl hint for fresh online guru video`() {
        val video = sampleGuruVideo(embedUrl = "https://cdn.example/480.mp4")

        val vm = createGuruViewModel(
            video = video,
            defaultVideoQualityProvider = { DefaultVideoQuality.SITE_DEFAULT }
        ).also { created += it }

        assertEquals(2, vm.selectedEpisodeIndex.value)
    }

    private fun sampleGuruVideo(
        embedUrl: String = "https://cdn.example/720.mp4"
    ): Video = Video(
        id = "guru-sample-1",
        title = "Sample Guru Video",
        category = "",
        siteId = GURU_SITE_ID,
        embedUrl = embedUrl,
        episodes = listOf(
            Episode(name = "1080p", url = "https://cdn.example/1080.mp4"),
            Episode(name = "720p", url = "https://cdn.example/720.mp4"),
            Episode(name = "480p", url = "https://cdn.example/480.mp4")
        ),
        episodeCount = 3
    )

    private fun createGuruViewModel(
        video: Video,
        historyDao: FakeHistoryDao = FakeHistoryDao(),
        offlineMp4SourceProvider: ((String, Int) -> PlaybackSource?)? = null,
        offlineMp4SnapshotProvider: ((String) -> Pair<Int, Video>?)? = null,
        defaultVideoQualityProvider: () -> DefaultVideoQuality = { DefaultVideoQuality.HIGHEST }
    ): DetailViewModel {
        val scope = CoroutineScope(Dispatchers.Default)
        val repo = VideoRepository(
            siteRegistry = SiteRegistry(
                bundleProvider = { SiteConfigLoader.fallbackBundle },
                customSiteFactory = { FakeVideoDataSource(GURU_SITE_ID, video) }
            ),
            scope = scope,
            errorReporter = ErrorReporter(),
            pageCacheStore = PageCacheStore(FakePageCacheDao()),
            initialSiteId = GURU_SITE_ID
        )
        return createDetailViewModel(
            video = video,
            historyDao = historyDao,
            siteId = GURU_SITE_ID,
            videoRepository = repo,
            offlineMp4SourceProvider = offlineMp4SourceProvider,
            offlineMp4SnapshotProvider = offlineMp4SnapshotProvider,
            defaultVideoQualityProvider = defaultVideoQualityProvider
        )
    }
}
