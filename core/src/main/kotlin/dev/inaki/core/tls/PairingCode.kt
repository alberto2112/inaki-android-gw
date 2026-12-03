package dev.inaki.core.tls

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * What the person pastes or scans to pair: a bare registration token, or the QR
 * `inaki://pair?token=<XXXX-XXXX>&pin=<base64url spki sha256>` (S15).
 */
data class PairingCode(val token: String, val pin: Fingerprint?) {
    companion object {
        private const val PREFIX = "inaki://pair"

        /** Null for blank input, or for a QR whose token is missing or whose pin is broken. */
        fun parse(text: String): PairingCode? {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return null
            if (!trimmed.contains("://")) return PairingCode(trimmed, null)
            // Some scanners upper-case the scheme; it is matched without case. Parameter names and
            // the base64url pin are case-sensitive, so a wholly upper-cased QR is refused.
            if (!trimmed.startsWith(PREFIX, ignoreCase = true)) return null
            val query = trimmed.substring(PREFIX.length)
            if (query.isNotEmpty() && !query.startsWith("?")) return null
            // HttpUrl parses the query; the scheme and host are not used.
            val url = ("https://pair.invalid/$query").toHttpUrlOrNull() ?: return null
            val token = url.queryParameter("token")?.trim().orEmpty()
            if (token.isEmpty()) return null
            val pinText = url.queryParameter("pin") ?: return PairingCode(token, null)
            val pin = Fingerprint.fromPin(pinText) ?: return null
            return PairingCode(token, pin)
        }
    }
}
