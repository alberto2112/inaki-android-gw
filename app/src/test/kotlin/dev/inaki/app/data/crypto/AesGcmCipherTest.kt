package dev.inaki.app.data.crypto

import org.junit.Test
import java.security.InvalidKeyException
import javax.crypto.KeyGenerator
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class AesGcmCipherTest {
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val cipher = AesGcmCipher { key }

    @Test
    fun `round trips with the same associated data`() {
        val sealed = cipher.encrypt("secreto".toByteArray(), aad = "srv-1".toByteArray())

        assertContentEquals("secreto".toByteArray(), cipher.decrypt(sealed, aad = "srv-1".toByteArray()))
    }

    @Test
    fun `every encryption uses a fresh nonce`() {
        val a = cipher.encrypt("x".toByteArray(), "a".toByteArray())
        val b = cipher.encrypt("x".toByteArray(), "a".toByteArray())

        assertFalse(a.contentEquals(b))
    }

    @Test
    fun `other associated data, tampering, another key or garbage do not decrypt`() {
        val sealed = cipher.encrypt("secreto".toByteArray(), "srv-1".toByteArray())
        val tampered = sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        val otherKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        assertNull(cipher.decrypt(sealed, "srv-2".toByteArray()))
        assertNull(cipher.decrypt(tampered, "srv-1".toByteArray()))
        assertNull(AesGcmCipher { otherKey }.decrypt(sealed, "srv-1".toByteArray()))
        assertNull(cipher.decrypt(byteArrayOf(1, 2, 3), "srv-1".toByteArray()))
        assertNull(cipher.decrypt(byteArrayOf(), "srv-1".toByteArray()))
    }

    @Test
    fun `a key that cannot be loaded fails loudly instead of looking like a wrong key`() {
        val sealed = cipher.encrypt("secreto".toByteArray(), "srv-1".toByteArray())
        val broken = AesGcmCipher { throw InvalidKeyException("keystore busy") }

        assertFailsWith<InvalidKeyException> { broken.decrypt(sealed, "srv-1".toByteArray()) }
    }
}
