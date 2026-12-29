package dev.inaki.desktop.artifacts

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import dev.inaki.core.artifacts.ArtifactFormat
import java.io.File
import java.io.IOException
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLConnection
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors

/**
 * Serves one unpacked artifact on this computer, at a port of its own: each artifact is its own
 * origin, and what one saves cannot be read by another (cookies apart, which have no port). The
 * page reaches the secure web, and by its policy nothing else on this computer or its network.
 *
 * Only who comes in by [start] is answered: other programs and the sites open in the browser can
 * also knock on the port.
 */
internal class ArtifactServer(root: File, port: Int = 0) : AutoCloseable {
    private val base = root.canonicalFile
    private val pool = Executors.newFixedThreadPool(4) { Thread(it, "artifact").apply { isDaemon = true } }
    private val server = try {
        listen(port)
    } catch (_: BindException) {
        listen(0)
    }
    private val host = "127.0.0.1:${server.address.port}"
    private val key = ByteArray(24).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
    private val cookie = "inaki_artifact_${server.address.port}=$key"

    val origin = "http://$host"

    /** Where the page is opened: it leaves the key and goes on to the first file. */
    val start = "$origin/$key"

    init {
        server.executor = pool
        server.createContext("/") { exchange ->
            exchange.use {
                try {
                    serve(it)
                } catch (_: IOException) {
                    // The page did not wait for the rest.
                }
            }
        }
        server.start()
    }

    private fun serve(exchange: HttpExchange) {
        val asked = exchange.requestHeaders
        // Another name is a site that made its own lead to this computer.
        if (asked.getFirst("Host") != host) return exchange.answer(403)
        if (exchange.requestMethod != "GET" && exchange.requestMethod != "HEAD") return exchange.answer(405)
        val path = exchange.requestURI.path.orEmpty().removePrefix("/")
        if (path == key) {
            exchange.responseHeaders.add("Set-Cookie", "$cookie; Path=/; HttpOnly; SameSite=Strict")
            exchange.responseHeaders.add("Location", "/${ArtifactFormat.INDEX}")
            return exchange.answer(302)
        }
        if (asked["Cookie"].orEmpty().flatMap { it.split(';') }.none { it.trim() == cookie }) return exchange.answer(403)

        val file = File(base, path.ifEmpty { ArtifactFormat.INDEX }).canonicalFile
        if (!file.path.startsWith(base.path + File.separator) || !file.isFile) return exchange.answer(404)
        val length = file.length()
        exchange.responseHeaders.apply {
            set("Content-Type", mimeOf(file))
            set("Content-Security-Policy", POLICY)
            set("Cross-Origin-Resource-Policy", "same-origin")
            set("X-Content-Type-Options", "nosniff")
            set("Referrer-Policy", "no-referrer")
            set("Cache-Control", "no-store")
            set("Accept-Ranges", "bytes")
        }
        val part = asked.getFirst("Range")?.let { partOf(it, length) }
        if (part != null && part.isEmpty()) {
            exchange.responseHeaders.set("Content-Range", "bytes */$length")
            return exchange.answer(416)
        }
        if (part != null) exchange.responseHeaders.set("Content-Range", "bytes ${part.first}-${part.last}/$length")
        val size = if (part != null) part.last - part.first + 1 else length
        val status = if (part != null) 206 else 200
        if (exchange.requestMethod == "HEAD" || size == 0L) return exchange.answer(status)
        exchange.sendResponseHeaders(status, size)
        file.inputStream().use { source ->
            source.skipNBytes(part?.first ?: 0)
            val buffer = ByteArray(64 * 1024)
            var left = size
            while (left > 0) {
                val read = source.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                if (read < 0) break
                exchange.responseBody.write(buffer, 0, read)
                left -= read
            }
        }
    }

    private fun HttpExchange.answer(status: Int) = sendResponseHeaders(status, -1)

    override fun close() {
        server.stop(0)
        pool.shutdownNow()
    }

    private companion object {
        /** Everything from here or from the secure web: not `http:`, which is what listens on this computer and its network. */
        const val POLICY = "default-src 'self' 'unsafe-inline' 'unsafe-eval' data: blob: https: wss:; " +
            "object-src 'none'; base-uri 'self'; form-action 'self' https:; frame-ancestors 'self'"

        fun listen(port: Int): HttpServer = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 0)

        /** The one part asked for; empty when there is none like it, null for the whole of it. */
        fun partOf(range: String, length: Long): LongRange? {
            val (first, last) = PART.matchEntire(range.trim())?.destructured ?: return null
            return when {
                first.isNotEmpty() -> (first.toLongOrNull() ?: return null)..minOf(last.toLongOrNull() ?: Long.MAX_VALUE, length - 1)
                last.isNotEmpty() -> maxOf(0, length - (last.toLongOrNull() ?: return null))..<length
                else -> null
            }
        }

        val PART = Regex("bytes=(\\d*)-(\\d*)")

        fun mimeOf(file: File): String = when (file.extension.lowercase()) {
            "html", "htm" -> "text/html; charset=utf-8"
            "js", "mjs" -> "text/javascript"
            "css" -> "text/css"
            "json" -> "application/json"
            "svg" -> "image/svg+xml"
            "webp" -> "image/webp"
            "wasm" -> "application/wasm"
            "woff2" -> "font/woff2"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "mp4" -> "video/mp4"
            else -> URLConnection.guessContentTypeFromName(file.name) ?: "application/octet-stream"
        }
    }
}

/**
 * The port of the artifact known as [name], always the same: what a page saves belongs to its
 * address, port included. Below the ones the system lends to whoever asks for any.
 */
internal fun artifactPort(name: String): Int {
    val digest = MessageDigest.getInstance("SHA-256").digest(name.toByteArray())
    return 20_000 + ((digest[0].toInt() and 0xff shl 16) or (digest[1].toInt() and 0xff shl 8) or (digest[2].toInt() and 0xff)) % 29_000
}
