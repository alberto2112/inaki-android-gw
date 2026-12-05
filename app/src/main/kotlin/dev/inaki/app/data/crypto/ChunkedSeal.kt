package dev.inaki.app.data.crypto

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM over a stream, in chunks, so a file of tens of megabytes is sealed and read back
 * without holding it in memory. Each chunk is sealed on its own:
 * - its nonce is its index, so chunks cannot be reordered or repeated;
 * - its associated data says whether it is the last one, so a file cut short after a chunk
 *   does not pass for whole.
 *
 * A nonce is never reused because every key seals one stream only: callers use a fresh random
 * key per stream (see [newKey]).
 *
 * Layout: `version(1) | chunk(plain ≤ CHUNK + tag) ... | last chunk (possibly empty plain + tag)`.
 */
object ChunkedSeal {
    const val KEY_BYTES = 32
    internal const val CHUNK = 64 * 1024
    private const val TAG_BYTES = 16
    private const val VERSION: Byte = 1

    fun newKey(random: java.security.SecureRandom): ByteArray = ByteArray(KEY_BYTES).also(random::nextBytes)

    /** What is written to the returned stream reaches [out] sealed; [OutputStream.close] seals the last chunk. */
    fun sealing(out: OutputStream, key: ByteArray): OutputStream {
        require(key.size == KEY_BYTES)
        out.write(VERSION.toInt())
        return object : OutputStream() {
            private val pending = ByteArrayOutputStream(CHUNK)
            private var index = 0L
            private var closed = false

            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

            override fun write(b: ByteArray, off: Int, len: Int) {
                check(!closed) { "Closed" }
                var at = off
                val end = off + len
                while (at < end) {
                    // A full chunk is sealed only once more data follows: the last one must say it is.
                    if (pending.size() == CHUNK) flushChunk(last = false)
                    val take = minOf(CHUNK - pending.size(), end - at)
                    pending.write(b, at, take)
                    at += take
                }
            }

            override fun close() {
                if (closed) return
                flushChunk(last = true)
                closed = true
                out.close()
            }

            private fun flushChunk(last: Boolean) {
                out.write(cipher(Cipher.ENCRYPT_MODE, key, index++, last).doFinal(pending.toByteArray()))
                pending.reset()
            }
        }
    }

    /**
     * Writes what [input] holds, opened, to [out]. False when it does not authenticate (another
     * key, a changed or reordered chunk, a cut stream); what reached [out] by then is not to be
     * trusted. A failure to read or write is an [IOException], not a false.
     */
    fun open(input: InputStream, key: ByteArray, out: OutputStream): Boolean {
        require(key.size == KEY_BYTES)
        if (input.read() != VERSION.toInt()) return false
        var index = 0L
        var current = readBlock(input)
        while (true) {
            val next = if (current.size == CHUNK + TAG_BYTES) readBlock(input) else ByteArray(0)
            val last = next.isEmpty()
            if (current.size < TAG_BYTES) return false
            val plain = try {
                cipher(Cipher.DECRYPT_MODE, key, index++, last).doFinal(current)
            } catch (_: AEADBadTagException) {
                return false
            }
            out.write(plain)
            if (last) return true
            current = next
        }
    }

    private fun readBlock(input: InputStream): ByteArray {
        val block = ByteArray(CHUNK + TAG_BYTES)
        var filled = 0
        while (filled < block.size) {
            val n = input.read(block, filled, block.size - filled)
            if (n < 0) break
            filled += n
        }
        return if (filled == block.size) block else block.copyOf(filled)
    }

    private fun cipher(mode: Int, key: ByteArray, index: Long, last: Boolean): Cipher {
        val nonce = ByteBuffer.allocate(12).putInt(0).putLong(index).array()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BYTES * 8, nonce))
            updateAAD(byteArrayOf(VERSION, if (last) 1 else 0))
        }
    }
}
