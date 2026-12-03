package dev.inaki.core

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.InakiApi
import dev.inaki.core.api.Message
import dev.inaki.core.api.TurnState
import dev.inaki.core.ephemeral.EphemeralEvent
import dev.inaki.core.ephemeral.EphemeralTurn
import dev.inaki.core.ephemeral.EphemeralTurns
import dev.inaki.core.events.EventStream
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.tls.Probe
import dev.inaki.core.tls.Tls
import dev.inaki.core.tls.TlsFixtures
import dev.inaki.core.tls.TlsFixtures.serve
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * Android kills an app that touches a socket on its main thread (StrictMode). Callers collect
 * from `Dispatchers.Main`, so every network read and write must move off the caller's thread.
 * This stands a guarded thread in for the main one and fails any socket I/O made on it.
 */
class NoNetworkOnCallerThreadTest {
    private val onMain = ThreadLocal.withInitial { false }
    private val main: ExecutorCoroutineDispatcher =
        Executors.newSingleThreadExecutor { task -> Thread({ onMain.set(true); task.run() }, "fake-main") }.asCoroutineDispatcher()
    private val server = MockWebServer()

    @After
    fun tearDown() {
        server.close()
        main.close()
    }

    private inner class GuardedSocket : Socket() {
        private fun check() = check(!onMain.get()) { "network on the caller's thread" }
        override fun getInputStream(): InputStream = object : InputStream() {
            private val real = super@GuardedSocket.getInputStream()
            override fun read(): Int = check().let { real.read() }
            override fun read(b: ByteArray, off: Int, len: Int): Int = check().let { real.read(b, off, len) }
            override fun available(): Int = real.available()
            override fun close() = real.close()
        }
        override fun getOutputStream(): OutputStream = object : OutputStream() {
            private val real = super@GuardedSocket.getOutputStream()
            override fun write(b: Int) = check().let { real.write(b) }
            override fun write(b: ByteArray, off: Int, len: Int) = check().let { real.write(b, off, len) }
            override fun flush() = real.flush()
            override fun close() = real.close()
        }
    }

    private val guarded = object : SocketFactory() {
        override fun createSocket(): Socket = GuardedSocket()
        override fun createSocket(host: String, port: Int): Socket = unsupported()
        override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket = unsupported()
        override fun createSocket(host: InetAddress, port: Int): Socket = unsupported()
        override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket = unsupported()
        private fun unsupported(): Nothing = throw UnsupportedOperationException()
    }

    private fun client(base: OkHttpClient = OkHttpClient()) = base.newBuilder().socketFactory(guarded).build()

    // The body comes after the headers, as on a real network: it is not already buffered.
    private fun json(code: Int, body: String) = server.enqueue(
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body)
            .bodyDelay(100, TimeUnit.MILLISECONDS).build(),
    )

    private fun sse(body: String) = server.enqueue(
        MockResponse.Builder().code(200).addHeader("Content-Type", "text/event-stream").body(body)
            .bodyDelay(100, TimeUnit.MILLISECONDS).build(),
    )

    @Test
    fun `api calls and their error bodies are read off the caller's thread`() = runBlocking<Unit>(main) {
        server.start()
        json(200, """{"usuario":{"id":"m","nombre":"M","rol":"usuario"},"agentes":[]}""")
        json(401, """{"error":"token_invalido","detalle":"x"}""")
        val api = InakiApi(server.url("/"), client()) { "device-token" }

        assertIs<ApiResult.Ok<*>>(api.me())
        assertEquals("token_invalido", assertIs<ApiResult.HttpError>(api.pair("ABCD-EFGH", "Pixel")).error)
    }

    @Test
    fun `the TLS probe runs off the caller's thread`() = runBlocking<Unit>(main) {
        server.serve(TlsFixtures.caSigned)
        server.start()
        server.enqueue(MockResponse.Builder().code(401).body("""{"error":"no_autenticado","detalle":"x"}""").build())

        assertEquals(Probe.CaTrusted, Tls.probe(client(TlsFixtures.baseClient()), server.url("/")))
    }

    @Test
    fun `the event stream is read off the collector's thread`() = runBlocking<Unit>(main) {
        server.start()
        sse("event: unread.changed\ndata: {\"session_id\":\"s1\",\"no_leidos\":1}\nid: 3\n\n")
        val stream = EventStream(server.url("/"), client(), token = { "device-token" })

        assertIs<StreamUpdate.Connected>(stream.updates(lastEventId = null).first())
    }

    @Test
    fun `an ephemeral turn is read off the collector's thread`() = runBlocking<Unit>(main) {
        server.start()
        sse("event: turn.failed\ndata: {\"eph_id\":\"eph_abcdefgh\",\"error_clase\":\"x\"}\n\n")
        val turns = EphemeralTurns(server.url("/"), client()) { "device-token" }
        val turn = EphemeralTurn(
            agentId = "inaki",
            ephId = "eph_abcdefgh",
            history = listOf(Message(role = "user", content = "hola")),
            state = TurnState(),
            text = "¿y mañana?",
        )

        assertIs<EphemeralEvent.Failed>(turns.send(turn).toList().last())
    }
}
