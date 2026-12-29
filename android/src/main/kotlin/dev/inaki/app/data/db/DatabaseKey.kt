package dev.inaki.app.data.db

import dev.inaki.app.data.crypto.AesGcmCipher
import java.io.File
import java.io.FileOutputStream
import java.security.SecureRandom

/**
 * The SQLCipher passphrase: 32 random bytes, stored only wrapped by the Keystore key
 * (diseño §13.2). If the wrapped value can no longer be opened (the Keystore key is gone,
 * e.g. after a restore on another device), a new one is created.
 *
 * Whenever a new passphrase is created, [dropDatabase] runs before it is stored: a database
 * left by an older passphrase could never be opened again. Doing it first means a process
 * death at any point leaves either the old key (and the database or nothing) or the new key
 * and no database, never a key that does not open the file on disk.
 */
class DatabaseKey(
    private val file: File,
    private val cipher: AesGcmCipher,
    private val dropDatabase: () -> Unit,
) {
    sealed interface Loaded {
        val passphrase: ByteArray

        class Existing(override val passphrase: ByteArray) : Loaded
        class Created(override val passphrase: ByteArray, val previousLost: Boolean) : Loaded
    }

    fun load(): Loaded {
        val existed = file.exists()
        if (existed) {
            cipher.decrypt(file.readBytes(), AAD)?.let { return Loaded.Existing(it) }
        }
        val passphrase = ByteArray(PASSPHRASE_BYTES).also(SecureRandom()::nextBytes)
        val tmp = File(file.parentFile, "${file.name}.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(cipher.encrypt(passphrase, AAD))
            out.fd.sync()
        }
        dropDatabase()
        check(tmp.renameTo(file)) { "Could not store the database key" }
        return Loaded.Created(passphrase, previousLost = existed)
    }

    private companion object {
        const val PASSPHRASE_BYTES = 32
        val AAD = "inaki.db-passphrase".toByteArray(Charsets.UTF_8)
    }
}
