package dev.inaki.core.tls

import org.junit.Test
import java.security.MessageDigest
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class FingerprintTest {
    private val cert = TlsFixtures.selfSigned.certificate

    @Test
    fun `the pin is the base64url sha256 of the public key info`() {
        val expected = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded))

        assertEquals(expected, Fingerprint.of(cert).pin)
        assertEquals(43, Fingerprint.of(cert).pin.length)
    }

    @Test
    fun `the display form is the first 80 bits in grouped base32`() {
        val pin = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { it.toByte() })

        assertEquals("AAAQ-EAYE-AUDA-OCAJ", Fingerprint.fromPin(pin)!!.display)
    }

    @Test
    fun `a pin round trips and compares by value`() {
        val fp = Fingerprint.of(cert)

        assertEquals(fp, Fingerprint.fromPin(fp.pin))
        assertEquals(fp.hashCode(), Fingerprint.fromPin(fp.pin).hashCode())
        assertNotEquals(fp, Fingerprint.of(TlsFixtures.caSigned.certificate))
        assertNull(Fingerprint.fromPin("not base64!"))
        assertNull(Fingerprint.fromPin("AAAA"))
        assertNull(Fingerprint.fromPin("${fp.pin}="))
        assertNull(Fingerprint.fromPin("+" + fp.pin.drop(1)))
        assertNull(Fingerprint.fromPin("/" + fp.pin.drop(1)))
    }
}
