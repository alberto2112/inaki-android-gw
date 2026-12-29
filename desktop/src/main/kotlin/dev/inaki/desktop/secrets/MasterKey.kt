package dev.inaki.desktop.secrets

import java.security.SecureRandom
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * The app's AES-256 key, kept in the system's [store]: it seals the device tokens, as the Android
 * Keystore key does on the phone. Made the first time; a store that refuses is an error and never
 * "there is no key", so a denied prompt cannot leave the tokens sealed with a key thrown away.
 */
class MasterKey(private val store: SecretStore, private val name: String = NAME) {
    private var loaded: SecretKey? = null

    @Synchronized
    fun get(): SecretKey = loaded ?: SecretKeySpec(bytes(), "AES").also { loaded = it }

    private fun bytes(): ByteArray {
        val kept = store.read(name)
            ?: return ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it); store.create(name, it) }
        if (kept.size != KEY_BYTES) throw SecretStoreException("The key has ${kept.size} bytes")
        return kept
    }

    private companion object {
        const val NAME = "master-key.v1"
        const val KEY_BYTES = 32
    }
}
