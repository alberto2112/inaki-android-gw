package dev.inaki.app.data.crypto

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class DataStoreTokenVaultTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private lateinit var store: DataStore<Preferences>

    private fun TestScope.vault(): Pair<DataStoreTokenVault, java.io.File> {
        val file = folder.newFile("tokens.preferences_pb").also { it.delete() }
        store = PreferenceDataStoreFactory.create(
            scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
            produceFile = { file },
        )
        return DataStoreTokenVault(store, AesGcmCipher { key }) to file
    }

    @Test
    fun `stores, reads and removes a token per server`() = runTest {
        val (vault, _) = vault()

        vault.put("srv-1", "tok-1")
        vault.put("srv-2", "tok-2")
        assertEquals("tok-1", vault.get("srv-1"))
        assertEquals("tok-2", vault.get("srv-2"))

        vault.remove("srv-1")
        assertNull(vault.get("srv-1"))
        assertEquals("tok-2", vault.get("srv-2"))
    }

    @Test
    fun `the token never reaches the file in clear`() = runTest {
        val (vault, file) = vault()

        vault.put("srv-1", "very-recognisable-device-token")

        assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains("very-recognisable-device-token"))
    }

    @Test
    fun `a token copied under another server id does not decrypt`() = runTest {
        val (vault, _) = vault()
        vault.put("srv-1", "tok-1")

        val raw = store.data.first()[DataStoreTokenVault.keyFor("srv-1")]!!
        store.edit { it[DataStoreTokenVault.keyFor("srv-2")] = raw }

        assertNull(vault.get("srv-2"))
    }

    @Test
    fun `a key that cannot be loaded reads as no token instead of crashing`() = runTest {
        val (vault, _) = vault()
        vault.put("srv-1", "tok-1")

        val broken = DataStoreTokenVault(store, AesGcmCipher { throw java.security.ProviderException("keystore busy") })

        assertNull(broken.get("srv-1"))
        assertEquals("tok-1", vault.get("srv-1"))
    }
}
