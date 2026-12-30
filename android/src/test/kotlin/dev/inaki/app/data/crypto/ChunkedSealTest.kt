package dev.inaki.app.data.crypto

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** S16: a queued file is kept sealed and comes back whole, or not at all. */
class ChunkedSealTest {
    private val random = SecureRandom()
    private val key = ChunkedSeal.newKey(random)
    private val chunk = ChunkedSeal.CHUNK

    private fun seal(plain: ByteArray, key: ByteArray = this.key): ByteArray {
        val out = ByteArrayOutputStream()
        ChunkedSeal.sealing(out, key).use { stream ->
            // Odd write sizes, so chunk edges fall inside writes.
            var at = 0
            while (at < plain.size) {
                val n = minOf(7_777, plain.size - at)
                stream.write(plain, at, n)
                at += n
            }
        }
        return out.toByteArray()
    }

    private fun open(sealed: ByteArray, key: ByteArray = this.key): ByteArray? {
        val out = ByteArrayOutputStream()
        return if (ChunkedSeal.open(ByteArrayInputStream(sealed), key, out)) out.toByteArray() else null
    }

    @Test
    fun `what is sealed opens to the same bytes, at every size around a chunk edge`() {
        for (size in listOf(0, 1, chunk - 1, chunk, chunk + 1, 2 * chunk, 3 * chunk + 5)) {
            val plain = Random(size).nextBytes(size)

            val sealed = seal(plain)

            assertContentEquals(plain, open(sealed), "size $size")
            if (size > 16) assertFalse(sealed.toList().windowed(16).contains(plain.take(16)), "size $size is not in the clear")
        }
    }

    @Test
    fun `another key does not open it`() {
        val sealed = seal(Random(1).nextBytes(100))

        assertNotEquals(null, open(sealed))
        assertFalse(ChunkedSeal.open(ByteArrayInputStream(sealed), ChunkedSeal.newKey(random), ByteArrayOutputStream()))
    }

    @Test
    fun `a changed byte does not open`() {
        val sealed = seal(Random(2).nextBytes(chunk + 10))
        sealed[sealed.size / 2] = (sealed[sealed.size / 2].toInt() xor 1).toByte()

        assertTrue(open(sealed) == null)
    }

    @Test
    fun `a file cut after a whole chunk does not pass for complete`() {
        val sealed = seal(Random(3).nextBytes(2 * chunk + 10))
        val firstChunkOnly = sealed.copyOf(1 + chunk + 16)

        assertTrue(open(firstChunkOnly) == null)
    }

    @Test
    fun `chunks swapped around do not open`() {
        val plain = Random(4).nextBytes(3 * chunk)
        val sealed = seal(plain)
        val block = chunk + 16
        val swapped = sealed.copyOf()
        System.arraycopy(sealed, 1, swapped, 1 + block, block)
        System.arraycopy(sealed, 1 + block, swapped, 1, block)

        assertTrue(open(swapped) == null)
    }

    @Test
    fun `an empty or foreign file does not open`() {
        assertTrue(open(ByteArray(0)) == null)
        assertTrue(open(byteArrayOf(9, 1, 2, 3)) == null)
        assertTrue(open(byteArrayOf(1)) == null)
    }
}
