package dev.inaki.core.api

import java.net.URLDecoder
import java.nio.charset.Charset

/** File name from a `Content-Disposition` header, as Starlette's `FileResponse` writes it. */
internal object ContentDisposition {
    private val EXTENDED = Regex("""filename\*\s*=\s*([^']*)'[^']*'([^;]+)""", RegexOption.IGNORE_CASE)
    private val QUOTED = Regex("""filename\s*=\s*"((?:[^"\\]|\\.)*)"""", RegexOption.IGNORE_CASE)
    private val BARE = Regex("""filename\s*=\s*([^";]+)""", RegexOption.IGNORE_CASE)

    /** RFC 5987 `filename*` wins over `filename`; null when the header has neither. */
    fun fileName(header: String?): String? {
        if (header == null) return null
        EXTENDED.find(header)?.let { match ->
            val charset = runCatching { Charset.forName(match.groupValues[1].ifBlank { "UTF-8" }) }
                .getOrDefault(Charsets.UTF_8)
            // URLDecoder treats '+' as a space; RFC 5987 does not, so protect it first.
            return URLDecoder.decode(match.groupValues[2].trim().replace("+", "%2B"), charset)
        }
        QUOTED.find(header)?.let { return it.groupValues[1].replace(Regex("""\\(.)"""), "$1") }
        return BARE.find(header)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
    }
}
