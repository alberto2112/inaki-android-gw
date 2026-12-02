package dev.inaki.core.events

import dev.inaki.core.api.ApiResult
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class EventStreamTest {
    private val server = MockWebServer()
    private val sleeps = mutableListOf<Long>()
    private var token: String? = "device-token"
    private lateinit var stream: EventStream

    @Before
    fun setUp() {
        server.start()
        stream = EventStream(
            baseUrl = server.url("/"),
            client = OkHttpClient(),
            token = { token },
            backoff = Backoff(initialMillis = 1_000, maxMillis = 60_000, factor = 2.0, jitter = 0.0),
            sleep = { sleeps += it },
        )
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun sse(body: String) = server.enqueue(
        MockResponse.Builder().code(200).addHeader("Content-Type", "text/event-stream").body(body).build(),
    )

    private fun json(code: Int, body: String, vararg headers: Pair<String, String>) {
        val builder = MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body)
        headers.forEach { (k, v) -> builder.setHeader(k, v) }
        server.enqueue(builder.build())
    }

    private fun durable(type: String, data: String, seq: Long) = "event: $type\ndata: $data\nid: $seq\n\n"

    private fun transient(type: String, data: String) = "event: $type\ndata: $data\n\n"

    @Test
    fun `streams typed events and reconnects with the last durable seq`() = runTest {
        sse(
            durable("turn.finished", """{"session_id":"s1"}""", 5) +
                transient("turn.intermediate", """{"session_id":"s1","text":"…"}""") +
                ": ping\n\n" +
                durable("unread.changed", """{"session_id":"s1","no_leidos":1}""", 6),
        )
        sse(durable("session.deleted", """{"session_id":"s1"}""", 7))

        val updates = stream.updates(lastEventId = null).take(7).toList()

        assertIs<StreamUpdate.Connected>(updates[0])
        assertEquals(5L, assertIs<ServerEvent.TurnFinished>(assertIs<StreamUpdate.Event>(updates[1]).event).seq)
        assertIs<ServerEvent.TurnIntermediate>(assertIs<StreamUpdate.Event>(updates[2]).event)
        assertIs<ServerEvent.UnreadChanged>(assertIs<StreamUpdate.Event>(updates[3]).event)
        assertEquals(1_000L, assertIs<StreamUpdate.Disconnected>(updates[4]).retryInMillis)
        assertIs<StreamUpdate.Connected>(updates[5])
        assertIs<ServerEvent.SessionDeleted>(assertIs<StreamUpdate.Event>(updates[6]).event)

        val first = server.takeRequest()
        assertEquals("/v1/events", first.url.encodedPath)
        assertEquals("Bearer device-token", first.headers["Authorization"])
        assertEquals("text/event-stream", first.headers["Accept"])
        assertNull(first.headers["Last-Event-ID"])
        assertEquals("6", server.takeRequest().headers["Last-Event-ID"])
        assertEquals(listOf(1_000L), sleeps)
    }

    @Test
    fun `the first connection resumes from the stored seq`() = runTest {
        sse(durable("turn.finished", """{"session_id":"s1"}""", 41))

        stream.updates(lastEventId = 40).take(2).toList()

        assertEquals("40", server.takeRequest().headers["Last-Event-ID"])
    }

    @Test
    fun `a revoked device stops the stream with unauthorized`() = runTest {
        json(401, """{"error":"no_autenticado","detalle":"El dispositivo ya no está vinculado a un usuario."}""")

        val updates = stream.updates(lastEventId = 3).toList()

        val unauthorized = assertIs<StreamUpdate.Unauthorized>(updates.single())
        assertEquals(ApiResult.NOT_AUTHENTICATED, unauthorized.error.error)
        assertEquals(emptyList(), sleeps)
    }

    @Test
    fun `without a stored token nothing is requested`() = runTest {
        token = null

        assertIs<StreamUpdate.Unauthorized>(stream.updates(lastEventId = null).toList().single())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `rate limiting waits at least Retry-After`() = runTest {
        json(429, """{"error":"limite_excedido","detalle":"x"}""", "Retry-After" to "7")
        sse(durable("turn.finished", """{"session_id":"s1"}""", 1))

        val updates = stream.updates(lastEventId = null).take(3).toList()

        val disconnected = assertIs<StreamUpdate.Disconnected>(updates[0])
        assertEquals(7_000L, disconnected.retryInMillis)
        assertEquals("limite_excedido", assertIs<ApiResult.HttpError>(disconnected.reason).error)
        assertIs<StreamUpdate.Connected>(updates[1])
        assertEquals(listOf(7_000L), sleeps)
    }

    @Test
    fun `backoff grows across failures and resets after a successful connection`() = runTest {
        server.enqueue(MockResponse.Builder().code(502).body("<html>bad gateway</html>").build())
        server.enqueue(MockResponse.Builder().code(502).body("<html>bad gateway</html>").build())
        sse(durable("turn.finished", """{"session_id":"s1"}""", 1))
        sse(durable("turn.finished", """{"session_id":"s1"}""", 2))

        val updates = stream.updates(lastEventId = null).take(8).toList()

        assertEquals(
            listOf("Disconnected", "Disconnected", "Connected", "Event", "Disconnected", "Connected", "Event"),
            updates.take(7).map { it::class.simpleName },
        )
        assertEquals(listOf(1_000L, 2_000L, 1_000L), sleeps.take(3))
        assertEquals(502, assertIs<ApiResult.HttpError>(assertIs<StreamUpdate.Disconnected>(updates[0]).reason).status)
    }

    @Test
    fun `server restarting is delivered and followed by a reconnect`() = runTest {
        sse(transient("server.restarting", "{}"))
        sse(durable("turn.finished", """{"session_id":"s1"}""", 1))

        val updates = stream.updates(lastEventId = 9).take(5).toList()

        assertIs<ServerEvent.ServerRestarting>(assertIs<StreamUpdate.Event>(updates[1]).event)
        assertIs<StreamUpdate.Disconnected>(updates[2])
        assertIs<StreamUpdate.Connected>(updates[3])
        server.takeRequest()
        assertEquals("9", server.takeRequest().headers["Last-Event-ID"])
    }
}
