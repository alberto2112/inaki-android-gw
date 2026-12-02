package dev.inaki.app.data.crypto

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.inaki.core.servers.TokenVault
import kotlinx.coroutines.flow.first
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.util.Base64

/**
 * Device tokens in DataStore, each encrypted with the Keystore key (diseño §13.2) and bound
 * to its server id as associated data, so a value copied under another server never decrypts.
 * A token the Keystore cannot open right now reads as absent: the stored value is kept.
 */
class DataStoreTokenVault(
    private val store: DataStore<Preferences>,
    private val cipher: AesGcmCipher,
) : TokenVault {
    override suspend fun get(serverId: String): String? {
        val stored = store.data.first()[keyFor(serverId)] ?: return null
        val sealed = runCatching { Base64.getDecoder().decode(stored) }.getOrNull() ?: return null
        val plain = try {
            cipher.decrypt(sealed, aad(serverId))
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: ProviderException) {
            null
        }
        return plain?.toString(Charsets.UTF_8)
    }

    override suspend fun put(serverId: String, token: String) {
        val sealed = cipher.encrypt(token.toByteArray(Charsets.UTF_8), aad(serverId))
        store.edit { it[keyFor(serverId)] = Base64.getEncoder().encodeToString(sealed) }
    }

    override suspend fun remove(serverId: String) {
        store.edit { it.remove(keyFor(serverId)) }
    }

    private fun aad(serverId: String) = "inaki.token:$serverId".toByteArray(Charsets.UTF_8)

    companion object {
        fun keyFor(serverId: String): Preferences.Key<String> = stringPreferencesKey("token.$serverId")
    }
}
