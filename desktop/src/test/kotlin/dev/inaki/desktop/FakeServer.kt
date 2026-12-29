package dev.inaki.desktop

import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.BufferedSink
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** An Iñaki server with its own certificate that pairs whoever brings [token]. */
class FakeServer(private val token: String = "ABCD-EFGH") : AutoCloseable {
    private val certificate = HeldCertificate.Builder().addSubjectAlternativeName("harness.invalid").build()
    val requests = CopyOnWriteArrayList<RecordedRequest>()

    private val web = MockWebServer().apply {
        useHttps(HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory())
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return answer(request)
            }
        }
        start()
    }

    val url: String get() = "https://${web.hostName}"
    val port: Int get() = web.port

    /** The requests that carried the token to register, however many tries. */
    val pairings get() = requests.filter { it.url.encodedPath == "/v1/pair" }

    /** What `GET /v1/sessions` lists, by id. */
    val sessions = ConcurrentHashMap<String, String>()

    /** Holds the answer to a pairing until it is counted down. */
    @Volatile
    var pairingHeld: CountDownLatch? = null

    private val events = LinkedBlockingQueue<String>()

    @Volatile
    private var closed = false

    fun session(id: String, title: String?, unread: Int = 0, kind: String = "persistente", updated: String = "2026-01-02T10:00:00Z") =
        """{"session_id":"$id","agent_id":"atlas","tipo":"$kind","titulo":${title?.let { "\"$it\"" }},"creada":"2026-01-01T10:00:00Z","actualizada":"$updated","no_leidos":$unread}"""

    /** Sends an event by the open stream. */
    fun say(type: String, data: String) {
        events += "event: $type\ndata: $data\n\n"
    }

    /** The event stream: open until the server closes, with what [say] gives it. */
    private fun stream() = MockResponse.Builder().code(200).addHeader("Content-Type", "text/event-stream").body(
        object : MockResponseBody {
            override val contentLength = -1L

            override fun writeTo(sink: BufferedSink) {
                try {
                    while (!closed) sink.writeUtf8(events.poll(50, TimeUnit.MILLISECONDS) ?: ": \n\n").flush()
                } catch (_: IOException) {
                    // The app went away.
                }
            }
        },
    ).build()

    private fun answer(request: RecordedRequest): MockResponse = when {
        request.method == "HEAD" -> json(401, "{}")
        request.url.encodedPath == "/v1/pair" ->
            pairingHeld?.await().let { if (token in request.body!!.utf8()) json(200, """{"token_dispositivo":"device-tok","device_id":"dev1","usuario":$USER,"agentes":$AGENTS}""")
            else json(401, """{"error":"token_invalido","detalle":"no"}""") }
        request.headers["Authorization"] != "Bearer device-tok" -> json(401, """{"error":"token_invalido","detalle":"no"}""")
        request.url.encodedPath == "/v1/me" -> json(200, """{"usuario":$USER,"agentes":$AGENTS}""")
        request.url.encodedPath == "/v1/events" -> stream()
        request.url.encodedPath == "/v1/sessions" && request.method == "POST" -> {
            sessions["created"] = session("created", null, updated = "2026-01-03T10:00:00Z")
            json(201, """{"sesion":${sessions["created"]}}""")
        }
        request.url.encodedPath == "/v1/sessions" -> json(200, """{"sesiones":[${sessions.values.joinToString()}]}""")
        request.method == "PATCH" -> {
            val id = request.url.pathSegments[2]
            val title = Regex("\"titulo\":\"([^\"]*)\"").find(request.body!!.utf8())!!.groupValues[1]
            sessions[id] = session(id, title)
            json(200, """{"sesion":${sessions[id]}}""")
        }
        request.url.encodedPath.endsWith("/unread") -> json(200, """{"no_leidos":${if ("true" in request.body!!.utf8()) 1 else 0}}""")
        else -> json(404, """{"error":"no_encontrado","detalle":"no"}""")
    }

    private fun json(status: Int, body: String) =
        MockResponse.Builder().code(status).addHeader("Content-Type", "application/json").body(body).build()

    override fun close() {
        closed = true
        pairingHeld?.countDown()
        web.close()
    }

    private companion object {
        const val USER = """{"id":"marta","nombre":"Marta","rol":"usuario"}"""
        const val AGENTS = """[{"id":"atlas","nombre":"Atlas","descripcion":""}]"""
    }
}
