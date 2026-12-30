package dev.inaki.desktop.artifacts

import dev.inaki.core.artifacts.ArtifactFormat
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.BindException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLConnection
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * Serves one unpacked artifact on this computer, at a port of its own: each artifact is its own
 * origin, and what one saves cannot be read by another (cookies apart, which have no port). The
 * page reaches the secure web, and by its policy nothing that listens in plain `http:` on this
 * computer or its network.
 *
 * Only who comes in by [start] is answered: other programs and the sites open in the browser can
 * also knock on the port.
 *
 * It speaks the little HTTP a page needs, instead of using the server that comes with Java: that
 * one answers by itself to what it does not understand, and a page can open such an answer in a
 * frame, which has no policy, and go out from there. Here every answer goes through [send].
 */
internal class ArtifactServer(root: File, port: Int = 0, door: (Int) -> ServerSocket = { listen(it) }) : AutoCloseable {
    private val base = root.canonicalFile
    private val door = try {
        door(port)
    } catch (_: BindException) {
        door(0)
    }

    /** False when another program has the port asked for: what the page saved there is out of its reach. */
    val atItsAddress = port == 0 || this.door.localPort == port
    private val open = ConcurrentHashMap.newKeySet<Socket>()
    private val host = "127.0.0.1:${this.door.localPort}"
    private val key = ByteArray(24).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
    private val cookie = "inaki_artifact_${this.door.localPort}=$key"

    val origin = "http://$host"

    /** Where the page is opened: it leaves the key and goes on to the first file. */
    val start = "$origin/$key"

    init {
        // One thread for each request, of the light ones: a film that nobody reads holds only its own.
        Thread.ofVirtual().name("artifact").start {
            while (!this.door.isClosed) {
                try {
                    val socket = this.door.accept()
                    Thread.ofVirtual().name("artifact").start { attend(socket) }
                } catch (_: IOException) {
                    // Closed, or one that could not come in: the next one may, once there is room.
                    Thread.sleep(PAUSE)
                }
            }
        }
    }

    private fun attend(socket: Socket) {
        open += socket
        try {
            socket.use {
                if (door.isClosed) return
                it.soTimeout = PATIENCE
                val input = it.getInputStream()
                val head = headOf(input)
                send(it.getOutputStream(), if (head == null) Answer(431) else answerTo(head), body = head?.method != "HEAD")
                // Closing with something unread would throw the answer away.
                if (head == null || head.all("Content-Length").isNotEmpty() || head.all("Transfer-Encoding").isNotEmpty()) {
                    it.shutdownOutput()
                    it.soTimeout = LINGER
                    val rest = ByteArray(BUFFER)
                    var left = MOST_LEFT_OVER
                    while (left > 0) {
                        val read = input.read(rest)
                        if (read < 0) break
                        left -= read
                    }
                }
            }
        } catch (_: IOException) {
            // The page did not wait for the rest.
        } finally {
            open -= socket
        }
    }

    private class Head(val method: String, val target: String, private val fields: List<Pair<String, String>>) {
        fun all(name: String) = fields.filter { it.first.equals(name, ignoreCase = true) }.map { it.second }
    }

    private class Answer(val status: Int, val headers: Map<String, String> = emptyMap(), val file: File? = null, val part: LongRange = LongRange.EMPTY)

    /** What is asked, or null when it does not end. */
    private fun headOf(input: InputStream): Head? {
        val read = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER)
        var end = -1
        while (end < 0) {
            if (read.size() > LONGEST_HEAD) return null
            val count = input.read(buffer)
            if (count < 0) throw EOFException()
            read.write(buffer, 0, count)
            end = read.toString(Charsets.ISO_8859_1).indexOf("\r\n\r\n")
        }
        val lines = read.toString(Charsets.ISO_8859_1).take(end).split("\r\n")
        val asked = lines.first().split(' ')
        return Head(
            method = asked.first(),
            target = asked.getOrElse(1) { "" },
            fields = lines.drop(1).map { it.substringBefore(':').trim() to it.substringAfter(':', "").trim() },
        )
    }

    private fun answerTo(head: Head): Answer {
        // Another name is a site that made its own lead to this computer.
        if (head.all("Host").singleOrNull() != host) return Answer(403)
        if (head.method != "GET" && head.method != "HEAD") return Answer(405)
        if (!head.target.startsWith("/")) return Answer(400)
        val path = try {
            URLDecoder.decode(head.target.drop(1).substringBefore('?').replace("+", "%2B"), Charsets.UTF_8)
        } catch (_: IllegalArgumentException) {
            return Answer(400)
        }
        if (path == key) {
            return Answer(302, mapOf("Set-Cookie" to "$cookie; Path=/; HttpOnly; SameSite=Strict", "Location" to "/${ArtifactFormat.INDEX}"))
        }
        if (head.all("Cookie").flatMap { it.split(';') }.none { it.trim() == cookie }) return Answer(403)

        val file = try {
            File(base, path.ifEmpty { ArtifactFormat.INDEX }).canonicalFile
        } catch (_: IOException) {
            return Answer(404)
        }
        if (!file.path.startsWith(base.path + File.separator) || !file.isFile) return Answer(404)
        val length = file.length()
        val headers = mapOf("Content-Type" to mimeOf(file), "Accept-Ranges" to "bytes")
        val part = head.all("Range").firstOrNull()?.let { partOf(it, length) } ?: return Answer(200, headers, file, 0..<length)
        if (part.isEmpty()) return Answer(416, mapOf("Content-Range" to "bytes */$length"))
        return Answer(206, headers + ("Content-Range" to "bytes ${part.first}-${part.last}/$length"), file, part)
    }

    /** The only way out: whatever the answer is, it carries the policy. */
    private fun send(output: OutputStream, answer: Answer, body: Boolean) {
        // An error says so in a line: a frame without anything to show would never end loading.
        val text = if (answer.status >= 400) REASONS.getValue(answer.status).toByteArray() else ByteArray(0)
        val size = if (answer.part.isEmpty()) text.size.toLong() else answer.part.last - answer.part.first + 1
        val lines = listOf("HTTP/1.1 ${answer.status} ${REASONS.getValue(answer.status)}", "Content-Length: $size", "Connection: close") +
            (ALWAYS + answer.headers).map { (name, value) -> "$name: $value" }
        output.write(lines.joinToString("\r\n", postfix = "\r\n\r\n").toByteArray(Charsets.ISO_8859_1))
        if (!body) return
        if (answer.file == null) return output.write(text)
        if (size == 0L) return
        answer.file.inputStream().use { source ->
            source.skipNBytes(answer.part.first)
            val buffer = ByteArray(BUFFER)
            var left = size
            while (left > 0) {
                val read = source.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                if (read < 0) break
                output.write(buffer, 0, read)
                left -= read
            }
        }
    }

    override fun close() {
        door.close()
        open.forEach(Socket::close)
    }

    private companion object {
        /** Everything from here or from the secure web: not `http:`, the usual of what listens on this computer and its network. */
        const val POLICY = "default-src 'self' 'unsafe-inline' 'unsafe-eval' data: blob: https: wss:; " +
            "object-src 'none'; base-uri 'self'; form-action 'self' https:; frame-ancestors 'self'"

        val ALWAYS = mapOf(
            "Content-Security-Policy" to POLICY,
            "Cross-Origin-Resource-Policy" to "same-origin",
            "X-Content-Type-Options" to "nosniff",
            "Referrer-Policy" to "no-referrer",
            "Cache-Control" to "no-store",
            "Content-Type" to "text/plain; charset=utf-8",
        )

        val REASONS = mapOf(
            200 to "OK", 206 to "Partial Content", 302 to "Found", 400 to "Bad Request", 403 to "Forbidden", 404 to "Not Found",
            405 to "Method Not Allowed", 416 to "Range Not Satisfiable", 431 to "Request Header Fields Too Large",
        )

        const val BUFFER = 64 * 1024
        const val LONGEST_HEAD = 256 * 1024
        const val MOST_LEFT_OVER = 16 * 1024 * 1024

        /** How long it waits for the next bytes of who is asking. */
        const val PATIENCE = 10_000
        const val LINGER = 1_000

        /** Between one that could not come in and the next. */
        const val PAUSE = 20L

        fun listen(port: Int) = ServerSocket(port, 50, InetAddress.getByName("127.0.0.1"))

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
