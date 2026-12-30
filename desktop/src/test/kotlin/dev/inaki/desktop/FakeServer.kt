package dev.inaki.desktop

import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import java.util.concurrent.CopyOnWriteArrayList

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

    private fun answer(request: RecordedRequest): MockResponse = when {
        request.method == "HEAD" -> json(401, "{}")
        request.url.encodedPath == "/v1/pair" ->
            if (token in request.body!!.utf8()) json(200, """{"token_dispositivo":"device-tok","device_id":"dev1","usuario":$USER,"agentes":$AGENTS}""")
            else json(401, """{"error":"token_invalido","detalle":"no"}""")
        request.headers["Authorization"] != "Bearer device-tok" -> json(401, """{"error":"token_invalido","detalle":"no"}""")
        request.url.encodedPath == "/v1/me" -> json(200, """{"usuario":$USER,"agentes":$AGENTS}""")
        request.url.encodedPath == "/v1/sessions" -> json(200, """{"sesiones":[]}""")
        else -> json(404, """{"error":"no_encontrado","detalle":"no"}""")
    }

    private fun json(status: Int, body: String) =
        MockResponse.Builder().code(status).addHeader("Content-Type", "application/json").body(body).build()

    override fun close() = web.close()

    private companion object {
        const val USER = """{"id":"marta","nombre":"Marta","rol":"usuario"}"""
        const val AGENTS = """[{"id":"atlas","nombre":"Atlas","descripcion":""}]"""
    }
}
