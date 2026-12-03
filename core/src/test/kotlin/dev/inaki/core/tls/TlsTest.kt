package dev.inaki.core.tls

import dev.inaki.core.tls.TlsFixtures.serve
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.coroutines.executeAsync
import org.junit.After
import org.junit.Test
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class TlsTest {
    private val web = MockWebServer()
    private val client = TlsFixtures.baseClient()

    @After
    fun tearDown() {
        web.close()
    }

    @Test
    fun `a CA-valid certificate needs no pin`() = runTest {
        web.serve(TlsFixtures.caSigned)
        web.start()
        web.enqueue(MockResponse.Builder().code(401).build())

        assertEquals(Probe.CaTrusted, Tls.probe(client, web.url("/")))
    }

    @Test
    fun `a self-signed certificate is reported with its key, and nothing is sent`() = runTest {
        web.serve(TlsFixtures.selfSigned)
        web.start()

        val probe = assertIs<Probe.SelfSigned>(Tls.probe(client, web.url("/")))

        assertEquals(Fingerprint.of(TlsFixtures.selfSigned.certificate), probe.fingerprint)
        assertEquals(0, web.requestCount)
    }

    @Test
    fun `a CA certificate for another host is treated as self-signed`() = runTest {
        val otherHost = okhttp3.tls.HeldCertificate.Builder().signedBy(TlsFixtures.root)
            .addSubjectAlternativeName("elsewhere.example").build()
        web.serve(otherHost)
        web.start()

        val probe = assertIs<Probe.SelfSigned>(Tls.probe(client, web.url("/")))

        assertEquals(Fingerprint.of(otherHost.certificate), probe.fingerprint)
    }

    @Test
    fun `a server that does not answer is unreachable`() = runTest {
        web.start()
        val url = web.url("/")
        web.close()

        assertIs<Probe.Unreachable>(Tls.probe(client, url))
    }

    @Test
    fun `a pinned client reaches its server whatever the host name`() = runTest {
        web.serve(TlsFixtures.selfSigned)
        web.start()
        web.enqueue(MockResponse.Builder().body("ok").build())
        val pinned = Tls.pinned(client, Fingerprint.of(TlsFixtures.selfSigned.certificate))

        val body = pinned.newCall(Request.Builder().url(web.url("/v1/me")).build()).executeAsync().use { it.body.string() }

        assertEquals("ok", body)
    }

    @Test
    fun `a pinned client refuses any other key, even a CA-valid one, before sending`() = runTest {
        web.serve(TlsFixtures.caSigned)
        web.start()
        val pinned = Tls.pinned(client, Fingerprint.of(TlsFixtures.selfSigned.certificate))

        assertFailsWith<IOException> {
            pinned.newCall(Request.Builder().url(web.url("/v1/me")).build()).executeAsync().close()
        }
        assertEquals(0, web.requestCount)
    }

    @Test
    fun `a pinned client never follows a redirect to plain http`() = runTest {
        MockWebServer().use { plain ->
            plain.start()
            web.serve(TlsFixtures.selfSigned)
            web.start()
            web.enqueue(MockResponse.Builder().code(307).addHeader("Location", plain.url("/v1/pair")).build())
            val pinned = Tls.pinned(client, Fingerprint.of(TlsFixtures.selfSigned.certificate))

            val code = pinned.newCall(
                Request.Builder().url(web.url("/v1/pair")).post("secret".toRequestBody()).build(),
            ).executeAsync().use { it.code }

            assertEquals(307, code)
            assertEquals(0, plain.requestCount)
        }
    }
}
