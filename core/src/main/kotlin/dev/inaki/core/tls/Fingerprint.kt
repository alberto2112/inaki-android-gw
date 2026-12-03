package dev.inaki.core.tls

import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Base64

/** SHA-256 of a certificate's SubjectPublicKeyInfo: what a pinned server is trusted by (S15). */
class Fingerprint private constructor(private val sha256: ByteArray) {
    /** `base64url` without padding, as carried by the pairing QR and stored per server. */
    val pin: String get() = Base64.getUrlEncoder().withoutPadding().encodeToString(sha256)

    /** First 80 bits in base32, `XXXX-XXXX-XXXX-XXXX`, for a person to compare by eye. */
    val display: String get() = base32(sha256.copyOf(DISPLAY_BYTES)).chunked(4).joinToString("-")

    override fun equals(other: Any?): Boolean =
        other is Fingerprint && MessageDigest.isEqual(sha256, other.sha256)

    override fun hashCode(): Int = sha256.contentHashCode()

    override fun toString(): String = "Fingerprint($display)"

    companion object {
        private const val SHA256_BYTES = 32
        private const val DISPLAY_BYTES = 10
        private val PIN_SHAPE = Regex("^[A-Za-z0-9_-]{43}$")
        private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

        fun of(certificate: X509Certificate): Fingerprint =
            Fingerprint(MessageDigest.getInstance("SHA-256").digest(certificate.publicKey.encoded))

        /** Strict: exactly 43 base64url characters, the form the QR and the database hold. */
        fun fromPin(pin: String): Fingerprint? {
            if (!PIN_SHAPE.matches(pin)) return null
            val bytes = try {
                Base64.getUrlDecoder().decode(pin)
            } catch (_: IllegalArgumentException) {
                return null
            }
            return if (bytes.size == SHA256_BYTES) Fingerprint(bytes) else null
        }

        /** RFC 4648 base32 without padding; [bytes] is a multiple of 5 long. */
        private fun base32(bytes: ByteArray): String {
            val out = StringBuilder()
            var buffer = 0
            var bits = 0
            for (b in bytes) {
                buffer = (buffer shl 8) or (b.toInt() and 0xFF)
                bits += 8
                while (bits >= 5) {
                    out.append(ALPHABET[(buffer shr (bits - 5)) and 0x1F])
                    bits -= 5
                }
            }
            return out.toString()
        }
    }
}
