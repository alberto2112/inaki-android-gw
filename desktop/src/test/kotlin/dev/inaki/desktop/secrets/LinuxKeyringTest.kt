package dev.inaki.desktop.secrets

import java.io.File
import java.util.Base64
import java.util.UUID
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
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

/**
 * Against a keyring that says it holds nothing while it is locked, as KeePassXC does. A new key there
 * would leave every token of the person sealed with the one it took the place of.
 */
class HiddenKeyringTest {
    @Test
    fun `a locked keyring that hides what it holds does not lose the key`() {
        assumeTrue(System.getenv("INAKI_TEST_KEYRING") == "hides")
        val key = ByteArray(32) { it.toByte() }
        val script = File(javaClass.getResource("/keyring_that_hides.py")!!.toURI())
        val fake = ProcessBuilder("/usr/bin/python3", script.path, SERVICE, "key", Base64.getEncoder().encodeToString(key))
            .redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            assertEquals("ready", fake.inputStream.bufferedReader().readLine())
            val keyring = LinuxKeyring(SERVICE)
            // The first time the person does not open it.
            assertFailsWith<SecretStoreException> { MasterKey(keyring, "key").get() }
            assertContentEquals(key, MasterKey(keyring, "key").get().encoded)
            assertFailsWith<SecretStoreException> { keyring.create("key", ByteArray(32)) }
            assertContentEquals(key, keyring.read("key"))
        } finally {
            fake.destroy()
        }
    }

    private companion object {
        const val SERVICE = "es.albertohernandez.inaki.test"
    }
}
