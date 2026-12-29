package dev.inaki.app.data.outbox

import dev.inaki.app.data.crypto.ChunkedSeal
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody
import okio.BufferedSink
import okio.buffer
import okio.sink
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.security.SecureRandom
import java.util.UUID

/**
 * Where the files of queued messages wait for the network (S16): each one sealed with
 * [ChunkedSeal] under a key of its own, kept by the caller in the encrypted database. A file
 * here is never readable without its database row.
 */
class AttachmentVault(private val dir: File, private val random: SecureRandom = SecureRandom()) {
    /** A sealed file: its name here, its key, and how many bytes it holds open. */
    class Sealed(val blob: String, val key: ByteArray, val size: Long)

    /** Copies [body] here, sealed. On any failure nothing is left behind. */
    fun seal(body: RequestBody): Sealed {
        dir.mkdirs()
        val blob = UUID.randomUUID().toString()
        val file = File(dir, blob)
        val key = ChunkedSeal.newKey(random)
        val counting = CountingStream(ChunkedSeal.sealing(file.outputStream(), key))
        try {
            counting.sink().buffer().use { body.writeTo(it) }
        } catch (failure: Throwable) {
            file.delete()
            // A provider can refuse with an unchecked exception (a grant that is gone).
            throw failure as? IOException ?: IOException("Cannot keep the file", failure)
        }
        return Sealed(blob, key, counting.count)
    }

    /**
     * The file, read back as an upload. Null when it is gone or does not authenticate: it is
     * checked in full first, so a damaged file is not half sent. A file that is there but
     * cannot be read right now is an [IOException]: it is not lost, the send waits.
     */
    fun open(blob: String, key: ByteArray, mime: String, size: Long): RequestBody? {
        val file = File(dir, blob)
        if (!file.exists()) return null
        val intact = file.inputStream().use { ChunkedSeal.open(it, key, Discard) }
        if (!intact) return null
        val type = mime.toMediaTypeOrNull()
        return object : RequestBody() {
            override fun contentType() = type

            override fun contentLength() = size

            override fun writeTo(sink: BufferedSink) {
                val opened = file.inputStream().use { ChunkedSeal.open(it, key, sink.outputStream()) }
                if (!opened) throw IOException("The kept file no longer authenticates")
            }
        }
    }

    fun delete(blob: String) {
        File(dir, blob).delete()
    }

    /**
     * Deletes files no row points to any more: their server was removed, or the app stopped
     * between sealing a file and saving its row. Files newer than [since] are left alone,
     * since their row may still be on its way.
     */
    fun sweep(keep: Set<String>, since: Long) {
        dir.listFiles()?.forEach { file ->
            if (file.name !in keep && file.lastModified() < since) file.delete()
        }
    }

    private object Discard : OutputStream() {
        override fun write(b: Int) = Unit

        override fun write(b: ByteArray, off: Int, len: Int) = Unit
    }

    private class CountingStream(private val out: OutputStream) : OutputStream() {
        var count = 0L
            private set

        override fun write(b: Int) {
            out.write(b)
            count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            count += len
        }

        override fun flush() = out.flush()

        override fun close() = out.close()
    }
}
