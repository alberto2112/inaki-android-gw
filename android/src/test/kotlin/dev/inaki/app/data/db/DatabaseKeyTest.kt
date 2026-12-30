package dev.inaki.app.data.db

import dev.inaki.app.data.crypto.AesGcmCipher
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.InvalidKeyException
import javax.crypto.KeyGenerator
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DatabaseKeyTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val cipher = AesGcmCipher { key }
    private var drops = 0

    private fun databaseKey(file: java.io.File, cipher: AesGcmCipher = this.cipher) = DatabaseKey(file, cipher) { drops++ }

    @Test
    fun `creates a random 32 byte passphrase once and reuses it`() {
        val file = folder.root.resolve("db.key")

        val first = assertIs<DatabaseKey.Loaded.Created>(databaseKey(file).load())
        val second = assertIs<DatabaseKey.Loaded.Existing>(databaseKey(file).load())

        assertEquals(32, first.passphrase.size)
        assertContentEquals(first.passphrase, second.passphrase)
        assertFalse(file.readBytes().toList().windowed(32).any { it == first.passphrase.toList() })
    }

    @Test
    fun `an unreadable wrapped key is replaced and reported so the old database is dropped`() {
        val file = folder.root.resolve("db.key")
        databaseKey(file).load()
        val otherKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        val reloaded = databaseKey(file, AesGcmCipher { otherKey }).load()

        val replaced = assertIs<DatabaseKey.Loaded.Created>(reloaded)
        assertTrue(replaced.previousLost)
        assertEquals(2, drops)
        assertIs<DatabaseKey.Loaded.Existing>(databaseKey(file, AesGcmCipher { otherKey }).load())
    }

    @Test
    fun `a key that cannot be loaded is not treated as lost`() {
        val file = folder.root.resolve("db.key")
        databaseKey(file).load()
        val wrapped = file.readBytes()
        drops = 0

        var lookups = 0
        val flaky = AesGcmCipher { if (lookups++ == 0) throw InvalidKeyException("keystore busy") else key }

        assertFailsWith<InvalidKeyException> { databaseKey(file, flaky).load() }

        assertEquals(0, drops)
        assertContentEquals(wrapped, file.readBytes())
    }

    @Test
    fun `the old database is dropped before a new key is stored, so a crash in between cannot strand it`() {
        val file = folder.root.resolve("db.key")
        databaseKey(file).load()
        val wrapped = file.readBytes()
        val otherKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        assertFails { DatabaseKey(file, AesGcmCipher { otherKey }) { error("process died") }.load() }

        assertContentEquals(wrapped, file.readBytes())
    }
}
