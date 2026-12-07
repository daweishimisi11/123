package com.av123.video.data.tpdb

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TpdbClientTest {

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

    @Test
    fun searchPerformers_sendsBearerHeaderAndParsesCandidates() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"data":[{"id":"1","slug":"yua-mikami","name":"Yua Mikami","face":"https://cdn.example/face.jpg"}]}""")
        )

        val res = client.searchPerformers("Yua Mikami", "secret-token")
        val recorded = server.takeRequest()

        assertEquals("/performers?q=Yua+Mikami", recorded.path)
        assertEquals("Bearer secret-token", recorded.getHeader("Authorization"))
        assertEquals("application/json", recorded.getHeader("Accept"))
        assertEquals(1, res.size)
        assertEquals("Yua Mikami", res.single().name)
    }

    @Test
    fun lookupPerformersByCode_fallsBackToScenesWhenJavEmpty() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":[]}"""))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"data":[{"performers":[{"id":"p2","name":"Aika","face":"https://cdn.example/aika.jpg"}]}]}""")
        )

        val res = client.lookupPerformersByCode("SSIS-001", "tok")
        assertEquals(2, server.requestCount)
        assertEquals("/jav?q=SSIS-001", server.takeRequest().path)
        assertEquals("/scenes?parse=SSIS-001", server.takeRequest().path)
        assertEquals("Aika", res.single().name)
    }

    @Test
    fun unauthorizedAndRateLimit_throwTypedExceptions() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized"))
        val authErr = runCatching { client.searchPerformers("Aika", "bad") }.exceptionOrNull()
        assertTrue(authErr is TpdbApiException.Unauthorized)

        server.enqueue(MockResponse().setResponseCode(429).setBody("Too Many Requests"))
        server.enqueue(MockResponse().setResponseCode(429).setBody("Too Many Requests"))
        server.enqueue(MockResponse().setResponseCode(429).setBody("Too Many Requests"))
        val rateErr = runCatching { client.searchPerformers("Aika", "tok") }.exceptionOrNull()
        assertTrue(rateErr is TpdbApiException.RateLimited)
    }
}
