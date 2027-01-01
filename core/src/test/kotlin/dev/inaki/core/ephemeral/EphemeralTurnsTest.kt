package dev.inaki.core.ephemeral

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Message
import dev.inaki.core.api.TurnState
import dev.inaki.core.api.Upload
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EphemeralTurnsTest {
    private val server = MockWebServer()
    private lateinit var turns: EphemeralTurns

    private val history = listOf(
        Message(role = "user", content = "hola"),
        Message(role = "assistant", content = "¡Hola!"),
    )

    @Before
    fun setUp() {
        server.start()
        turns = EphemeralTurns(server.url("/"), OkHttpClient()) { "device-token" }
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun sse(body: String) = server.enqueue(
        MockResponse.Builder().code(200).addHeader("Content-Type", "text/event-stream").body(body).build(),
    )

    /** The server writes compact one-line JSON (`separators=(",", ":")`), as SSE needs. */
    private fun event(type: String, data: String) =
        "event: $type\ndata: ${data.lines().joinToString("") { it.trim() }}\n\n"

    private fun turn(text: String? = "¿y mañana?", ephId: String = "eph_abcdefgh") =
        EphemeralTurn(
            agentId = "inaki",
            ephId = ephId,
            history = history,
            state = TurnState(stickySkills = mapOf("clima" to 2)),
            text = text,
        )

    @Test
    fun `a text turn posts datos as json and streams until final`() = runTest {
        sse(
            event("turn.started", """{"eph_id":"eph_abcdefgh"}""") +
                event("turn.thinking", """{"eph_id":"eph_abcdefgh"}""") +
                event("tool.started", """{"eph_id":"eph_abcdefgh","name":"weather"}""") +
                event("tool.finished", """{"eph_id":"eph_abcdefgh","name":"weather","ok":true}""") +
                ": ping\n\n" +
                event("turn.intermediate", """{"eph_id":"eph_abcdefgh","text":"Miro el pronóstico…"}""") +
                event(
                    "final",
                    """{"respuesta":"Soleado","mensajes_nuevos":[
                        {"id":null,"role":"user","content":"¿y mañana?","timestamp":"2026-12-02T10:00:00+00:00"},
                        {"id":null,"role":"assistant","content":"Soleado","timestamp":"2026-12-02T10:00:05+00:00"}],
                       "estado":{"sticky_skills":{"clima":1},"sticky_tools":{}},"titulo":"Pronóstico"}""",
                ),
        )

        val events = turns.send(turn()).toList()

        assertEquals(
            listOf("Started", "Thinking", "ToolStarted", "ToolFinished", "Intermediate", "Final"),
            events.map { it::class.simpleName },
        )
        assertEquals("Miro el pronóstico…", assertIs<EphemeralEvent.Intermediate>(events[4]).text)
        val final = assertIs<EphemeralEvent.Final>(events.last())
        assertEquals("Soleado", final.reply)
        assertEquals(listOf("user", "assistant"), final.newMessages.map { it.role })
        assertEquals(mapOf("clima" to 1), final.state.stickySkills)
        assertEquals("Pronóstico", final.title)
        assertNull(final.notIncorporated)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1/ephemeral/turn", request.url.encodedPath)
        assertEquals("Bearer device-token", request.headers["Authorization"])
        assertEquals("text/event-stream", request.headers["Accept"])
        assertTrue(request.headers["Content-Type"]!!.startsWith("application/json"))
        val datos = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
        assertEquals("inaki", datos["agent_id"]!!.jsonPrimitive.content)
        assertEquals("eph_abcdefgh", datos["eph_id"]!!.jsonPrimitive.content)
        assertEquals("¿y mañana?", datos["texto"]!!.jsonPrimitive.content)
        val sent = datos["historial"]!!.jsonArray
        assertEquals(2, sent.size)
        assertEquals(setOf("role", "content"), (sent[0] as JsonObject).keys)
        assertEquals(2, datos["estado"]!!.jsonObject["sticky_skills"]!!.jsonObject["clima"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `a turn with files posts datos and files as multipart`() = runTest {
        sse(event("final", """{"respuesta":"ok","mensajes_nuevos":[],"estado":{"sticky_skills":{},"sticky_tools":{}}}"""))
        val photo = Upload("gato.jpg", "image/jpeg", "jpg".toByteArray().toRequestBody("image/jpeg".toMediaType()))

        turns.send(turn(text = null), files = listOf(photo)).toList()

        val request = server.takeRequest()
        assertTrue(request.headers["Content-Type"]!!.startsWith("multipart/form-data"))
        val body = request.body!!.utf8()
        assertTrue(body.contains("name=\"datos\""), body)
        assertTrue(body.contains("\"eph_id\":\"eph_abcdefgh\""), body)
        assertTrue(body.contains("name=\"files[]\"; filename=\"gato.jpg\""), body)
    }

    @Test
    fun `the first turn sends an empty history and no state`() = runTest {
        sse(event("final", """{"respuesta":"ok","mensajes_nuevos":[],"estado":{"sticky_skills":{},"sticky_tools":{}}}"""))

        turns.send(EphemeralTurn("inaki", "eph_abcdefgh", emptyList(), null, "hola")).toList()

        val datos = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
        assertEquals(JsonArray(emptyList()), datos["historial"])
        assertEquals(JsonNull, datos["estado"])
    }

    @Test
    fun `the chosen devices travel with the turn, and only when there are some`() = runTest {
        repeat(2) { sse(event("turn.failed", """{"error_clase":"X"}""")) }

        turns.send(turn().copy(deviceIds = listOf("phone", "studio"))).toList()
        turns.send(turn()).toList()

        val sent = List(2) { Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject }
        assertEquals(listOf("phone", "studio"), sent[0]["device_ids"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertNull(sent[1]["device_ids"])
    }

    @Test
    fun `an unreadable final is surfaced as interrupted, not as a silent hang`() = runTest {
        sse("event: final\ndata: {\"respuesta\":\n\n")

        val interrupted = assertIs<EphemeralEvent.Interrupted>(turns.send(turn()).toList().single())

        assertEquals(ApiResult.UNPARSEABLE_RESPONSE, assertIs<ApiResult.HttpError>(interrupted.error).error)
    }

    @Test
    fun `a message sent while a turn is alive ends with queued`() = runTest {
        sse(event("inflight.ack", """{"eph_id":"eph_abcdefgh"}"""))

        assertIs<EphemeralEvent.Queued>(turns.send(turn()).toList().single())
    }

    @Test
    fun `a failed turn returns what was not incorporated`() = runTest {
        sse(
            event("turn.started", """{"eph_id":"eph_abcdefgh"}""") +
                event("turn.failed", """{"error_clase":"timeout","no_incorporados":"y otra cosa"}"""),
        )

        val failed = assertIs<EphemeralEvent.Failed>(turns.send(turn()).toList().last())

        assertEquals("timeout", failed.errorClass)
        assertEquals("y otra cosa", failed.notIncorporated)
    }

    @Test
    fun `validation errors arrive before the stream as rejected`() = runTest {
        server.enqueue(
            MockResponse.Builder().code(422).addHeader("Content-Type", "application/json")
                .body("""{"error":"historial_demasiado_grande","detalle":"historial: máximo 500 mensajes"}""").build(),
        )

        val rejected = assertIs<EphemeralEvent.Rejected>(turns.send(turn()).toList().single())

        assertEquals(422, assertIs<ApiResult.HttpError>(rejected.error).status)
        assertEquals("historial_demasiado_grande", assertIs<ApiResult.HttpError>(rejected.error).error)
    }

    @Test
    fun `a stream that ends without a terminal event is interrupted`() = runTest {
        sse(event("turn.started", """{"eph_id":"eph_abcdefgh"}"""))

        val events = turns.send(turn()).toList()

        assertIs<EphemeralEvent.Started>(events.first())
        assertIs<EphemeralEvent.Interrupted>(events.last())
    }

    @Test
    fun `a dropped connection is interrupted with a network error`() = runTest {
        server.enqueue(MockResponse.Builder().onRequestStart(SocketEffect.CloseSocket()).build())

        val interrupted = assertIs<EphemeralEvent.Interrupted>(turns.send(turn()).toList().single())

        assertIs<ApiResult.NetworkError>(interrupted.error)
    }

    @Test
    fun `an invalid eph id is rejected without a request`() = runTest {
        val rejected = assertIs<EphemeralEvent.Rejected>(turns.send(turn(ephId = "short")).toList().single())

        assertEquals(ApiResult.INVALID_REQUEST, assertIs<ApiResult.HttpError>(rejected.error).error)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `an empty turn is rejected without a request`() = runTest {
        assertIs<EphemeralEvent.Rejected>(turns.send(turn(text = "  ")).toList().single())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `new ids are valid and distinct`() {
        val ids = List(100) { EphemeralIds.newId() }

        assertTrue(ids.all(EphemeralIds::isValid))
        assertEquals(100, ids.toSet().size)
        assertFalse(EphemeralIds.isValid("bad id!"))
    }
}
