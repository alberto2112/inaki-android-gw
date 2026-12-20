package dev.inaki.core.tls

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PairingCodeTest {
    private val pin = Fingerprint.of(TlsFixtures.selfSigned.certificate).pin

    @Test
    fun `a bare pasted token has no pin`() {
        assertEquals(PairingCode("ABCD-EFGH", null), PairingCode.parse("  ABCD-EFGH\n"))
    }

    @Test
    fun `the QR carries the token and the certificate pin`() {
        val code = assertNotNull(PairingCode.parse("inaki://pair?token=ABCD-EFGH&pin=$pin"))

        assertEquals("ABCD-EFGH", code.token)
        assertEquals(Fingerprint.of(TlsFixtures.selfSigned.certificate), code.pin)
    }

    @Test
    fun `a QR with a broken pin or no token is refused, not paired without a pin`() {
        assertNull(PairingCode.parse("inaki://pair?token=ABCD-EFGH&pin=short"))
        assertNull(PairingCode.parse("inaki://pair?token=ABCD-EFGH&pin=${pin}AA"))
        assertNull(PairingCode.parse("inaki://pair?pin=$pin"))
        assertNull(PairingCode.parse("inaki://pair?token=&pin=$pin"))
        assertNull(PairingCode.parse("https://evil.example/pair?token=ABCD-EFGH"))
        assertNull(PairingCode.parse("   "))
    }

    @Test
    fun `a QR without a pin is a bare token`() {
        assertEquals(PairingCode("ABCD-EFGH", null), PairingCode.parse("inaki://pair?token=ABCD-EFGH"))
    }

    @Test
    fun `a scanner that upper-cases the scheme still works`() {
        assertEquals("ABCD-EFGH", PairingCode.parse("INAKI://pair?token=ABCD-EFGH")?.token)
        assertNull(PairingCode.parse("inaki://pair?token=ABCD-EFGH&pin=$pin".uppercase()))
    }

    @Test
    fun `the QR of the browser first run carries the server address`() {
        val code = assertNotNull(
            PairingCode.parse("inaki://pair?token=ABCD-EFGH&pin=$pin&addr=https%3A%2F%2F192.168.1.42%3A6510"),
        )

        assertEquals("ABCD-EFGH", code.token)
        assertEquals("https://192.168.1.42", code.address)
        assertEquals(6510, code.port)
        assertEquals(PairingCode("ABCD-EFGH", null, "https://inaki.example", null), PairingCode.parse("inaki://pair?token=ABCD-EFGH&addr=https%3A%2F%2Finaki.example"))
        assertEquals("https://[fd00::1]", PairingCode.parse("inaki://pair?token=A&addr=https%3A%2F%2F%5Bfd00%3A%3A1%5D%3A6510")?.address)
    }

    @Test
    fun `a QR whose address is not a plain https server is refused, not paired somewhere else`() {
        for (addr in listOf("http%3A%2F%2F192.168.1.42%3A6510", "https%3A%2F%2Fuser%3Apw%40host", "https%3A%2F%2Fhost%2Fpath", "https%3A%2F%2Fhost%3Fq%3D1", "nonsense", "")) {
            assertNull(PairingCode.parse("inaki://pair?token=ABCD-EFGH&pin=$pin&addr=$addr"), addr)
        }
    }

    @Test
    fun `a QR without an address has none`() {
        assertNull(PairingCode.parse("inaki://pair?token=ABCD-EFGH&pin=$pin")?.address)
        assertNull(PairingCode.parse("ABCD-EFGH")?.address)
    }
}
