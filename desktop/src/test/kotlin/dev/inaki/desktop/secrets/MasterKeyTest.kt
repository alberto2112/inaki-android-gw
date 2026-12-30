package dev.inaki.desktop.secrets

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MasterKeyTest {
    private val store = MemorySecretStore()

    @Test
    fun `the key is made once and is the same afterwards`() {
        val first = MasterKey(store).get().encoded

        assertEquals(32, first.size)
        assertContentEquals(first, MasterKey(store).get().encoded)
    }

    @Test
    fun `each computer makes its own`() {
        assertTrue(!MasterKey(store).get().encoded.contentEquals(MasterKey(MemorySecretStore()).get().encoded))
    }

    @Test
    fun `a store that refuses is an error, and the key is still there later`() {
        val key = MasterKey(store).get().encoded
        store.refusing = true
        assertFailsWith<SecretStoreException> { MasterKey(store).get() }

        store.refusing = false

        assertContentEquals(key, MasterKey(store).get().encoded)
    }

    @Test
    fun `something that is not a key is never used nor replaced`() {
        store.secrets["master-key.v1"] = ByteArray(5)

        assertFailsWith<SecretStoreException> { MasterKey(store).get() }
        assertEquals(5, store.secrets.getValue("master-key.v1").size)
    }
}
