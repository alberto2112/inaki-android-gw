package dev.inaki.core.api

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object ServerAddress {
    /**
     * Base URL for a server entered by hand (alias, URL and port; D-24). `/v1` lives under it,
     * so a path prefix is kept. A bare host means https. An explicit [port] wins over the
     * one written in [url]. Null when the input cannot be a server address, and for plain
     * `http`: nothing travels in clear (S15).
     */
    fun baseUrl(url: String, port: Int?): HttpUrl? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        if (port != null && port !in 1..65535) return null
        val withScheme = if ("://" in trimmed) trimmed else "https://$trimmed"
        val parsed = withScheme.toHttpUrlOrNull() ?: return null
        if (!parsed.isHttps || parsed.query != null || parsed.fragment != null) return null
        val builder = parsed.newBuilder()
        if (port != null) builder.port(port)
        val path = parsed.encodedPath
        builder.encodedPath(if (path.endsWith("/")) path else "$path/")
        return builder.build()
    }
}
