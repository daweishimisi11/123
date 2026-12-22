package com.av123.video.data.source

import com.av123.video.data.net.HttpStringResult
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 网络重定向契约：主请求透出 finalRelativePath，辅请求失败吞错不影响主结果。 */
class RedirectContractTest {

    private fun ltxIdolFixture(): String = checkNotNull(
        this::class.java.classLoader?.getResource("fixtures/ltxjav/idol-detail.html")?.readText()
    ) { "Missing fixture: fixtures/ltxjav/idol-detail.html" }

    @Test
    fun `ltx fetchByPath uses injected httpGet and falls back to requested final path`() = runBlocking {
        val idolHtml = ltxIdolFixture()
        // 主请求与 /ja/ 辅请求并发执行，记录列表需线程安全，避免并发写入丢失
        val requested = java.util.Collections.synchronizedList(mutableListOf<String>())
        val ds = LtxJavVideoDataSource(
            configProvider = { JsoupSiteConfig(id = LTXJAV_SITE_ID, baseUrl = "https://ltxjav.com/") },
            httpGet = { url, _ ->
                requested += url
                when {
                    url.endsWith("/idol/yua-mikami") -> idolHtml
                    else -> error("auxiliary request failed: $url")
                }
            }
        )

        val page = ds.fetchByPath("/idol/yua-mikami", "Yua Mikami", page = 1)

        assertEquals("/idol/yua-mikami", page.finalRelativePath)
        assertTrue(page.videos.isNotEmpty())
        assertTrue(requested.any { it.endsWith("/ja/idol/yua-mikami") })
    }

    @Test
    fun `ltx fetchByPath reports redirected final path from httpGetWithFinalUrl`() = runBlocking {
        val idolHtml = ltxIdolFixture()
        val ds = LtxJavVideoDataSource(
            configProvider = { JsoupSiteConfig(id = LTXJAV_SITE_ID, baseUrl = "https://ltxjav.com/") },
            httpGet = { url, _ -> error("auxiliary request failed: $url") },
            httpGetWithFinalUrl = { url, _ ->
                when {
                    url.endsWith("/idol/nao-suzu-mitake") -> HttpStringResult(
                        body = idolHtml,
                        finalUrl = "https://ltxjav.com/idol/suzu-mitake?from=old"
                    )
                    else -> error("unexpected main request: $url")
                }
            }
        )

        val page = ds.fetchByPath("/idol/nao-suzu-mitake", "Nao", page = 1)

        assertEquals("/idol/suzu-mitake", page.finalRelativePath)
        assertTrue(page.videos.isNotEmpty())
    }

    @Test
    fun `jsoup fetchByPath and fetchByCategory propagate redirected final relative path`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val source = JsoupVideoDataSource(
                JsoupSiteConfig(
                    id = "123av",
                    baseUrl = base,
                    localePath = "/cn",
                    categoryPaths = mapOf("分类" to "/hot")
                )
            )

            server.enqueue(
                MockResponse().setResponseCode(301)
                    .addHeader("Location", server.url("/cn/all").toString())
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("<html><body></body></html>"))
            val pathPage = source.fetchByPath("/cn/hot", "热门", page = 1, params = emptyMap())
            assertEquals("/cn/all", pathPage.finalRelativePath)

            server.enqueue(
                MockResponse().setResponseCode(302)
                    .addHeader("Location", server.url("/cn/new").toString())
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("<html><body></body></html>"))
            val categoryPage = source.fetchByCategory("分类", page = 1)
            assertEquals("/cn/new", categoryPage.finalRelativePath)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `ltx fetchByPathMainOnly requests only main idol page without ja request`() = runBlocking {
        val idolHtml = ltxIdolFixture()
        val requested = java.util.Collections.synchronizedList(mutableListOf<String>())
        val ds = LtxJavVideoDataSource(
            configProvider = { JsoupSiteConfig(id = LTXJAV_SITE_ID, baseUrl = "https://ltxjav.com/") },
            httpGet = { url, _ ->
                requested += url
                idolHtml
            }
        )

        ds.fetchByPathMainOnly("/idol/yua-mikami", "Yua Mikami", page = 1)

        assertEquals(1, requested.size)
        assertTrue(requested.single().endsWith("/idol/yua-mikami"))
        assertTrue(requested.none { it.contains("/ja/") })
    }

    @Test
    fun `jsoup fetchByPathMainOnly requests only main actress page without ja request`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val source = JsoupVideoDataSource(
                JsoupSiteConfig(
                    id = "123av",
                    baseUrl = base,
                    localePath = "/cn"
                )
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("<html><body></body></html>"))

            source.fetchByPathMainOnly("/cn/actresses/aika", "Aika", page = 1, params = emptyMap())

            assertEquals(1, server.requestCount)
            val requestPath = server.takeRequest().path.orEmpty()
            assertEquals("/cn/actresses/aika", requestPath)
            assertTrue(!requestPath.contains("/ja/"))
        } finally {
            server.shutdown()
        }
    }
}
