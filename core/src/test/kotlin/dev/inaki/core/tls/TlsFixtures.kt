package dev.inaki.core.tls

import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate

/** A test CA the base client trusts, a server signed by it, and a self-signed one. */
object TlsFixtures {
    val root: HeldCertificate = HeldCertificate.Builder().certificateAuthority(0).build()

    val caSigned: HeldCertificate = HeldCertificate.Builder()
        .signedBy(root)
        .addSubjectAlternativeName("localhost")
        .addSubjectAlternativeName("127.0.0.1")
        .build()

    val selfSigned: HeldCertificate = HeldCertificate.Builder()
        .addSubjectAlternativeName("harness.invalid")
        .build()

    /** What the app ships with in production is the system CA set; here, [root]. */
    fun baseClient(): OkHttpClient {
        val trusted = HandshakeCertificates.Builder().addTrustedCertificate(root.certificate).build()
        return OkHttpClient.Builder().sslSocketFactory(trusted.sslSocketFactory(), trusted.trustManager).build()
    }

    fun MockWebServer.serve(certificate: HeldCertificate) {
        val server = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        useHttps(server.sslSocketFactory())
    }
}
