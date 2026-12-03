package dev.inaki.core.tls

import dev.inaki.core.api.ApiResult
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.coroutines.executeAsync
import java.io.IOException
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.X509TrustManager

/** Outcome of looking at a server's TLS before trusting it with anything. */
sealed interface Probe {
    /** The certificate chains to a trusted CA and matches the host: plain TLS, no pin. */
    data object CaTrusted : Probe

    /** Anything else: only this certificate's key may be trusted, and only if confirmed. */
    data class SelfSigned(val fingerprint: Fingerprint) : Probe

    data class Unreachable(val error: ApiResult.NetworkError) : Probe
}

object Tls {
    /**
     * Looks at [baseUrl]'s certificate. With [client]'s normal trust first; if that fails the
     * TLS checks, a second handshake records the leaf key and is aborted by this side, so no
     * request is ever sent to an unconfirmed server.
     */
    suspend fun probe(client: OkHttpClient, baseUrl: HttpUrl): Probe {
        val url = baseUrl.resolve("v1/me") ?: baseUrl
        val first = try {
            client.newCall(Request.Builder().url(url).head().build()).executeAsync().close()
            return Probe.CaTrusted
        } catch (e: IOException) {
            // Only a rejected certificate or host name means "look at the key". A reset or a
            // timeout mid-handshake is a network failure: probing again could pin a CA
            // server's rotating key. OkHttp races routes, so the cause may be suppressed.
            if (!e.hasCause { it is CertificateException || it is SSLPeerUnverifiedException }) {
                return Probe.Unreachable(ApiResult.NetworkError(e))
            }
            e
        }
        val recorder = RecordingTrustManager()
        try {
            client.newBuilder()
                .sslSocketFactory(sslContext(recorder).socketFactory, recorder)
                .build()
                .newCall(Request.Builder().url(url).head().build())
                .executeAsync()
                .close()
        } catch (_: IOException) {
            // Expected: the recorder always aborts the handshake.
        }
        val seen = recorder.seen ?: return Probe.Unreachable(ApiResult.NetworkError(first))
        return Probe.SelfSigned(seen)
    }

    /**
     * A client that accepts exactly the key behind [pin], whatever the host name. Like
     * [noRedirects], it never follows a redirect, so a body is never replayed elsewhere.
     */
    fun pinned(client: OkHttpClient, pin: Fingerprint): OkHttpClient {
        val trust = PinnedTrustManager(pin)
        return noRedirects(client).newBuilder()
            .sslSocketFactory(sslContext(trust).socketFactory, trust)
            .hostnameVerifier { _, session ->
                val leaf = session.peerCertificates.firstOrNull() as? X509Certificate
                leaf != null && Fingerprint.of(leaf) == pin
            }
            .build()
    }

    /**
     * The `/v1` API never redirects. Following one could replay a request body (the
     * registration token) to another URL, plain `http` included, so redirects are refused.
     */
    fun noRedirects(client: OkHttpClient): OkHttpClient =
        client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    /**
     * True when [error] comes from a pinned server presenting a key other than its pin: the
     * server's key changed (or the stored pin is unusable), so the device has to pair again.
     * Any other failure is a plain network error.
     */
    fun isKeyMismatch(error: Throwable): Boolean = error.hasCause { it is KeyMismatchException }

    private fun Throwable.hasCause(
        seen: MutableSet<Throwable> = mutableSetOf(),
        match: (Throwable) -> Boolean,
    ): Boolean {
        if (!seen.add(this)) return false
        if (match(this)) return true
        return cause?.hasCause(seen, match) == true || suppressed.any { it.hasCause(seen, match) }
    }

    private class KeyMismatchException : CertificateException("Server key does not match the pairing pin")

    private fun sslContext(trust: X509TrustManager): SSLContext =
        SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }

    private class PinnedTrustManager(private val pin: Fingerprint) : X509TrustManager {
        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
            val leaf = chain.firstOrNull() ?: throw CertificateException("No server certificate")
            if (Fingerprint.of(leaf) != pin) throw KeyMismatchException()
        }

        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) =
            throw CertificateException("Client certificates are not accepted")

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    /** Records the leaf key and always refuses it, so the connection never carries data. */
    private class RecordingTrustManager : X509TrustManager {
        @Volatile
        var seen: Fingerprint? = null

        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
            chain.firstOrNull()?.let { seen = Fingerprint.of(it) }
            throw CertificateException("Recorded, not trusted")
        }

        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) =
            throw CertificateException("Client certificates are not accepted")

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
