package com.av123.video.ui.screens.detail

import com.av123.video.data.model.Video
import com.av123.video.data.source.LTXJAV_SITE_ID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** 跨版本进度隔离：同一编号在 123 / LTX 各自写入互不影响，读回各自位置 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailVersionIndependentProgressTest {

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `same video id on two sites keeps independent history rows`() {
        val dao123 = FakeHistoryDao()
        val daoLtx = FakeHistoryDao()
        val video = Video(id = "shared-code", title = "t", category = "")

        val vm123 = createDetailViewModel(
            video.copy(siteId = com.av123.video.data.model.DEFAULT_SITE_ID),
            historyDao = dao123,
            siteId = com.av123.video.data.model.DEFAULT_SITE_ID
        )
        val vmLtx = createDetailViewModel(
            video.copy(siteId = LTXJAV_SITE_ID),
            historyDao = daoLtx,
            siteId = LTXJAV_SITE_ID
        )
        try {
            vm123.savePlaybackProgress(0, 12_000L, 100_000L)
            vm123.onPlayingElapsed(6_000L)
            vm123.persistProgressNow(blocking = true)

            vmLtx.savePlaybackProgress(0, 40_000L, 100_000L)
            vmLtx.onPlayingElapsed(6_000L)
            vmLtx.persistProgressNow(blocking = true)

            val row123 = dao123.rows[com.av123.video.data.model.DEFAULT_SITE_ID to "shared-code"]
            val rowLtx = daoLtx.rows[LTXJAV_SITE_ID to "shared-code"]
            assertNotNull(row123)
            assertNotNull(rowLtx)
            assertEquals(12_000L, row123!!.positionMs)
            assertEquals(40_000L, rowLtx!!.positionMs)
            assertNull(dao123.rows[LTXJAV_SITE_ID to "shared-code"])
            assertNull(daoLtx.rows[com.av123.video.data.model.DEFAULT_SITE_ID to "shared-code"])
        } finally {
            vm123.clearForTest()
            vmLtx.clearForTest()
        }
    }
}
