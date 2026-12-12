package com.av123.video.ui.screens.detail

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.data.db.VideoHubDatabase
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.repository.HistoryRepository
import com.av123.video.data.source.LTXJAV_SITE_ID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 切版本快速恢复：两版各自独立 key，落盘后新版本能立即读到自己的位置 */
@RunWith(AndroidJUnit4::class)
class VersionSwitchResumeTest {

    private lateinit var context: Context
    private var database: VideoHubDatabase? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(TEST_DB)
    }

    @After
    fun tearDown() {
        database?.close()
        context.deleteDatabase(TEST_DB)
    }

    @Test
    fun savedProgressIsReadBackPerSite() = runBlocking {
        val db = VideoHubDatabase.create(context, TEST_DB).also { database = it }
        val repository = HistoryRepository(db.historyDao(), db.watchDailyDao(), CoroutineScope(Dispatchers.IO))
        val ltx = Video(id = "shared-code", title = "LTX", category = "", siteId = LTXJAV_SITE_ID)
        val main = Video(id = "shared-code", title = "123", category = "", siteId = DEFAULT_SITE_ID)

        repository.updateProgress(ltx, 40_000L, 100_000L)
        repository.updateProgress(main, 12_000L, 100_000L)

        assertEquals(40_000L, repository.getSavedProgress("shared-code", LTXJAV_SITE_ID).positionMs)
        assertEquals(12_000L, repository.getSavedProgress("shared-code", DEFAULT_SITE_ID).positionMs)
        assertEquals(2, repository.getAllRecords().size)
    }

    private companion object {
        const val TEST_DB = "version-switch-resume-test.db"
    }
}
