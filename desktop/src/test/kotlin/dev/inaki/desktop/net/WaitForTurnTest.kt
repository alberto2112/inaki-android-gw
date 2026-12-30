package dev.inaki.desktop.net

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Before
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class WaitForTurnTest {
    private val web = MockWebServer()
    private val slept = CopyOnWriteArrayList<Long>()
    private var onSleep: () -> Unit = {}
    private val client = OkHttpClient.Builder().addInterceptor(WaitForTurn { slept += it; onSleep() }).build()

    @Before
    fun start() = web.start()

    @After
    fun close() = web.close()

    private fun full(retryAfter: String?) = web.enqueue(
        MockResponse.Builder().code(429).apply { retryAfter?.let { addHeader("Retry-After", it) } }.build(),
    )

    private fun call(path: String, body: String? = null, method: String = if (body == null) "GET" else "POST") =
        client.newCall(Request.Builder().url(web.url(path)).method(method, body?.toRequestBody()).build())

    private fun ask(path: String, body: String? = null, method: String = if (body == null) "GET" else "POST") =
        call(path, body, method).execute().use { it.code }

    @Test
    fun `it asks again when the server says`() {
        full("7")
        web.enqueue(MockResponse(code = 200))

        assertEquals(200, ask("/v1/sessions/s1/messages"))
        assertEquals(7_000, slept.sum())
    }

    @Test
    fun `what is changed goes again as it was`() {
        full("1")
        web.enqueue(MockResponse(code = 200))

        assertEquals(200, ask("/v1/sessions/s1/unread", "{}", "PUT"))
        assertEquals(listOf("{}", "{}"), List(2) { web.takeRequest().body!!.utf8() })
    }

    @Test
    fun `a message and a pairing do not wait here`() {
        full("7")
        full("7")

        assertEquals(429, ask("/v1/sessions/s1/messages", "hello"))
        assertEquals(429, ask("/v1/pair", "code"))
        assertEquals(emptyList(), slept)
    }

    @Test
    fun `without a time to come back, or with a long one, the answer stands`() {
        full(null)
        full("3600")

        assertEquals(429, ask("/v1/me"))
        assertEquals(429, ask("/v1/me"))
        assertEquals(emptyList(), slept)
    }

    @Test
    fun `it does not insist forever`() {
        repeat(10) { full("1") }

        assertEquals(429, ask("/v1/me"))
        assertEquals(4, web.requestCount)
    }

    @Test
    fun `what nobody waits for any more stops`() {
        full("60")
        val call = call("/v1/me")
        onSleep = call::cancel

        assertFailsWith<IOException> { call.execute() }
        assertEquals(1, slept.size)
        assertEquals(1, web.requestCount)
    }
}
