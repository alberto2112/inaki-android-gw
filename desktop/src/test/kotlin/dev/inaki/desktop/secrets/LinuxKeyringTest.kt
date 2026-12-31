package dev.inaki.desktop.secrets

import java.util.UUID
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Against a real keyring, only where there is one to try with: never in the person's own. */
class LinuxKeyringTest {
    private val keyring = LinuxKeyring("es.albertohernandez.inaki.test.${UUID.randomUUID()}")

    @Before
    fun `only with a keyring for tests`() = assumeTrue(System.getenv("INAKI_TEST_KEYRING") == "1")

    @After
    fun clean() {
        if (System.getenv("INAKI_TEST_KEYRING") == "1") keyring.delete("key")
    }

    @Test
    fun `what is kept is read back, byte by byte`() {
        assertNull(keyring.read("key"))
        val secret = ByteArray(32) { (it * 9).toByte() }
        keyring.create("key", secret)
        assertContentEquals(secret, keyring.read("key"))
        assertNull(keyring.read("another"))
    }

    @Test
    fun `one already there is not replaced`() {
        keyring.create("key", byteArrayOf(1, 0, 2))
        assertFailsWith<SecretStoreException> { keyring.create("key", byteArrayOf(3)) }
        assertContentEquals(byteArrayOf(1, 0, 2), keyring.read("key"))
    }

    @Test
    fun `the key of the app is the same the next time`() {
        val first = MasterKey(keyring, "key").get()
        assertContentEquals(first.encoded, MasterKey(keyring, "key").get().encoded)
    }
}
