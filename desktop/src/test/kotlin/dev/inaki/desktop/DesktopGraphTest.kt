package dev.inaki.desktop

import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerError
import dev.inaki.core.servers.ServerResult
import dev.inaki.core.servers.ServerStatus
import dev.inaki.desktop.secrets.MemorySecretStore
import dev.inaki.desktop.secrets.SecretStoreException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.util.Base64
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DesktopGraphTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val directory by lazy { folder.root.resolve("Inaki") }
    private val secrets = MemorySecretStore()
    private val server = FakeServer()

    @After
    fun close() = server.close()

    private fun <T> withApp(block: suspend (DesktopGraph) -> T): T = runBlocking {
        val graph = DesktopGraph.create(directory, directory.resolve("cache"), secrets, "Mac of tests")
        try {
            block(graph)
        } finally {
            graph.close()
        }
    }

    private suspend fun DesktopGraph.pair(): String {
        val id = assertIs<ServerResult.Ok<Server>>(serverActions.add("Home", server.url, server.port)).value.id
        val ask = assertIs<ServerError.ConfirmFingerprint>(assertIs<ServerResult.Err>(serverActions.pair(id, "ABCD-EFGH", null)).error)
        assertTrue(server.pairings.isEmpty(), "the token left before the fingerprint was confirmed")
        assertIs<ServerResult.Ok<*>>(serverActions.pair(id, "ABCD-EFGH", ask.fingerprint))
        return id
    }

    @Test
    fun `a paired server is still paired after opening the app again`() {
        val id = withApp { it.pair() }

        assertEquals(ServerStatus.ONLINE, withApp { it.hub.refresh(id) })
        assertTrue("Mac of tests" in server.pairings.single().body!!.utf8())
    }

    @Test
    fun `the device token is nowhere on the disk in the clear`() {
        withApp { it.pair() }

        val files = directory.walk().filter { it.isFile }.toList()
        assertTrue(files.any { it.name == "device-tokens.preferences_pb" })
        // As it is, or in Base64, which is how the sealed one is written.
        val clear = listOf("device-tok", Base64.getEncoder().withoutPadding().encodeToString("device-tok".toByteArray()))
        assertEquals(emptyList(), files.filter { file -> clear.any { it in file.readText(Charsets.ISO_8859_1) } }.map { it.name })
    }

    @Test
    fun `without the key nothing is opened, and it can be tried again`() {
        secrets.refusing = true
        assertFailsWith<SecretStoreException> { DesktopGraph.create(directory, directory.resolve("cache"), secrets, "Mac") }
        assertTrue(!directory.exists())

        secrets.refusing = false

        withApp { it.pair() }
    }

    @Test
    fun `a removed server is gone the next time`() {
        withApp { it.serverActions.remove(it.pair()) }

        assertEquals(emptyList(), withApp { graph -> graph.hub.servers.first { it != null } })
    }

    @Test
    fun `closing while a pairing is on its way does not lose the token`() {
        val held = CountDownLatch(1).also { server.pairingHeld = it }
        val id = withApp { graph ->
            val id = assertIs<ServerResult.Ok<Server>>(graph.serverActions.add("Home", server.url, server.port)).value.id
            val ask = assertIs<ServerError.ConfirmFingerprint>(assertIs<ServerResult.Err>(graph.serverActions.pair(id, "ABCD-EFGH", null)).error)
            // The form that asked goes away with the window.
            val form = CoroutineScope(Dispatchers.Default)
            form.launch { graph.serverActions.pair(id, "ABCD-EFGH", ask.fingerprint) }
            withTimeout(10_000) { while (server.pairings.isEmpty()) delay(10) }
            form.cancel()
            thread { Thread.sleep(200); held.countDown() }
            id
        }

        assertEquals(ServerStatus.ONLINE, withApp { it.hub.refresh(id) })
    }

    @Test
    fun `a database that cannot be read is told, and opens once it can`() {
        withApp { it.pair() }
        val database = directory.resolve("inaki.db")
        val good = database.readBytes()
        database.writeText("this is not a database".repeat(1000))

        assertFails { DesktopGraph.create(directory, directory.resolve("cache"), secrets, "Mac") }

        database.writeBytes(good)
        assertEquals(1, withApp { graph -> graph.hub.servers.first { it != null }!!.size })
    }
}
