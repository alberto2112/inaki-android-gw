package dev.inaki.core.servers

import dev.inaki.core.devicetools.AgentKey
import org.junit.Test
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AgentAvatarStoreTest {
    private val root = Files.createTempDirectory("avatar-store").toFile().apply { deleteOnExit() }
    private val key = AgentKey("srv", "my-agent_1")

    private fun AgentAvatarStore.put(version: String, body: String) {
        scratch(key).writeText(body)
        keep(key, version, scratch(key))
    }

    @Test
    fun `keeps the version in the file name, replacing older ones, and survives a restart`() {
        val store = AgentAvatarStore(root)
        store.put("aaaaaaaaaaaa", "ONE")
        store.put("bbbbbbbbbbbb", "TWO")

        assertEquals("bbbbbbbbbbbb", store.version(key))
        assertEquals(listOf("my-agent_1-bbbbbbbbbbbb.webp"), root.resolve("srv").list()!!.toList())

        val reopened = AgentAvatarStore(root)
        assertEquals("bbbbbbbbbbbb", reopened.version(key))
        assertEquals("TWO", reopened.file(key)!!.readText())
    }

    @Test
    fun `delete and deleteServer drop files and update the flow`() {
        val store = AgentAvatarStore(root)
        store.put("aaaaaaaaaaaa", "ONE")
        store.delete(key)
        assertNull(store.file(key))
        assertEquals(emptyMap(), store.files.value)

        store.put("aaaaaaaaaaaa", "ONE")
        store.deleteServer("srv")
        assertEquals(emptyMap(), store.files.value)
        assertEquals(false, root.resolve("srv").exists())
    }

    @Test
    fun `a restart sweeps leftover partial downloads`() {
        val store = AgentAvatarStore(root)
        store.scratch(key).writeText("half")
        AgentAvatarStore(root)
        assertEquals(emptyList(), root.resolve("srv").list()!!.toList())
    }
}
