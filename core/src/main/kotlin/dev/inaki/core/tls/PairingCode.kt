package dev.inaki.core.tls

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * What the person pastes or scans to pair: a bare registration token, or the QR
 * `inaki://pair?token=<XXXX-XXXX>&pin=<base64url spki sha256>` (S15).
 *
 * The QR drawn by the server's browser first run also carries where the server is
 * (`&addr=<https://host:port>`): [address] is `https://host` and [port] its port, null for 443.
 */
data class PairingCode(
    val token: String,
    val pin: Fingerprint?,
    val address: String? = null,
    val port: Int? = null,
) {
    companion object {
        private const val PREFIX = "inaki://pair"

        /**
         * Null for blank input, or for a QR whose token is missing, whose pin is broken or whose
         * address is not a plain https server: a damaged QR is refused, never half used.
         */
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
            val pin = url.queryParameter("pin")?.let { Fingerprint.fromPin(it) ?: return null }
            val server = url.queryParameter("addr")?.let { serverOf(it) ?: return null }
            return PairingCode(token, pin, server?.first, server?.second)
        }

        /** `https://host[:port]` and nothing else: no credentials, path, query or fragment. */
        private fun serverOf(text: String): Pair<String, Int?>? {
            val url = text.toHttpUrlOrNull() ?: return null
            val plain = url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
                url.encodedPath == "/" && url.query == null && url.fragment == null
            if (!plain) return null
            val host = if (":" in url.host) "[${url.host}]" else url.host
            return "https://$host" to url.port.takeIf { it != 443 }
        }
    }
}
