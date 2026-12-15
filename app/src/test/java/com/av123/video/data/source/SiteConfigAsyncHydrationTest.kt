package com.av123.video.data.source

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class SiteConfigAsyncHydrationTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val bundled = JsoupSiteConfig(
        id = "123av",
        version = 1,
        baseUrl = "https://bundled.example/"
    )

    private val cacheFile: File
        get() = File(temporaryFolder.root, "site-config-cache.json")

    @Test
    fun `async hydration returns bundled immediately then updates state from cache`() = runTest {
        val seed = SiteConfigStore(bundled = bundled, cacheFile = cacheFile)
        assertTrue(
            seed.accept(
                """{"schemaVersion":1,"id":"123av","version":2,"baseUrl":"https://cached.example/"}"""
            ).isSuccess
        )
        assertTrue(cacheFile.isFile)

        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = SiteConfigStore(
            bundled = bundled,
            cacheFile = cacheFile,
            hydrateAsync = true,
            hydrateDispatcher = dispatcher
        )

        assertEquals("构造应立即返回内置配置", SiteConfigSource.BUNDLED, store.state.value.source)
        assertEquals(1, store.current.version)
        assertEquals("https://bundled.example/", store.current.baseUrl)

        advanceUntilIdle()
        store.awaitHydration()

        assertEquals(SiteConfigSource.CACHE, store.state.value.source)
        assertEquals(2, store.current.version)
        assertEquals("https://cached.example/", store.current.baseUrl)
    }
}
