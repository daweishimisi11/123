package com.av123.video.data.tpdb

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TpdbClientMultiVariantTest {

    private lateinit var server: MockWebServer
    private lateinit var client: TpdbClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = TpdbClient(baseUrl = server.url("/").toString())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun jsonResponse(body: String): MockResponse =
        MockResponse().setResponseCode(200).setBody(body)

    @Test
    fun firstRoundSingleFuzzyCandidate_continuesToNextVariant_andSortsExactFirst() = runBlocking {
        server.enqueue(
            jsonResponse("""{"data":[{"id":"fuzzy","name":"Yua Mikamiya"}]}""")
        )
        server.enqueue(
            jsonResponse("""{"data":[{"id":"exact","name":"  yua   MIKAMI "}]}""")
        )
        server.enqueue(jsonResponse("""{"data":[]}"""))
        server.enqueue(jsonResponse("""{"data":[]}"""))

        val res = client.searchPerformersMultiVariant("Yua Mikami", "三上悠亜", "tok")

        assertEquals(2, server.requestCount)
        assertEquals(2, res.size)
        assertEquals("exact", res[0].id)
        assertEquals("fuzzy", res[1].id)
    }

    @Test
    fun firstRoundExactCandidate_stopsImmediately() = runBlocking {
        server.enqueue(
            jsonResponse("""{"data":[{"id":"exact","name":"Mikami Yua"}]}""")
        )
        repeat(3) { i ->
            server.enqueue(jsonResponse("""{"data":[{"id":"other$i","name":"Other Person$i"}]}"""))
        }

        val res = client.searchPerformersMultiVariant("Yua Mikami", "三上悠亜", "tok")

        assertEquals(1, server.requestCount)
        assertEquals(1, res.size)
        assertEquals("exact", res.single().id)
    }

    @Test
    fun firstRoundReachingEnoughCandidates_stopsImmediately() = runBlocking {
        val items = (1..5).joinToString(",") { i ->
            """{"id":"p$i","name":"Fuzzy Candidate $i"}"""
        }
        server.enqueue(jsonResponse("""{"data":[$items]}"""))
        repeat(3) { i ->
            server.enqueue(jsonResponse("""{"data":[{"id":"other$i","name":"Other Person$i"}]}"""))
        }

        val res = client.searchPerformersMultiVariant("Yua Mikami", "三上悠亜", "tok")

        assertEquals(1, server.requestCount)
        assertEquals(5, res.size)
    }

    @Test
    fun variantOrderPlacesJapaneseNameBeforeFallbacks_andCapsRequestRounds() = runBlocking {
        val variants = client.buildSearchVariants("Arisu Tanaka", "田中ありす")
        val jaIndex = variants.indexOf("田中ありす")
        val fallbackIndex = variants.indexOf("Alice Tanaka")
        assertTrue("日文变体应存在", jaIndex >= 0)
        assertTrue("拼写回退词应存在", fallbackIndex >= 0)
        assertTrue("日文变体应排在拼写回退词之前", jaIndex < fallbackIndex)

        repeat(6) { i ->
            server.enqueue(
                jsonResponse("""{"data":[{"id":"fuzzy$i","name":"Fuzzy Candidate $i"}]}""")
            )
        }

        val res = client.searchPerformersMultiVariant("Arisu Tanaka", "田中ありす", "tok")

        assertEquals(4, server.requestCount)
        assertTrue(res.size <= 4)
        // 验证第 4 轮实际发出的是去重规范化后的 "Alice Tanaka" 而非小写重复变体
        repeat(3) { server.takeRequest() }
        val fourthReq = server.takeRequest()
        assertEquals("/performers?q=Alice+Tanaka", fourthReq.path)
        assertEquals(variants.size, variants.map { it.lowercase() }.distinct().size)
    }

    @Test
    fun exactMatchHandlesFullwidthHalfwidthAndAliases_andPreservesRelativeOrder() = runBlocking {
        server.enqueue(
            jsonResponse(
                """{"data":[{"id":"fuzzy1","name":"Yua Something"},{"id":"fuzzy2","name":"Another Yua"}]}"""
            )
        )
        server.enqueue(
            jsonResponse(
                """{"data":[{"id":"exact-alias","name":"Stage Name","aliases":["　Ｙｕａ　Ｍｉｋａｍｉ "]}]}"""
            )
        )

        val res = client.searchPerformersMultiVariant("Yua Mikami (三上悠亜)", "", "tok")

        assertEquals(2, server.requestCount)
        assertEquals(listOf("exact-alias", "fuzzy1", "fuzzy2"), res.map { it.id })
    }
}
