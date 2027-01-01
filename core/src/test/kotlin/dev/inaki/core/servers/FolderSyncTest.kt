package dev.inaki.core.servers

import dev.inaki.core.api.RemoteFolder
import dev.inaki.core.api.User
import dev.inaki.core.servers.PendingFolder.Action.CHANGE
import dev.inaki.core.servers.PendingFolder.Action.CREATE
import dev.inaki.core.servers.PendingFolder.Action.DELETE
import dev.inaki.core.tls.TlsFixtures
import dev.inaki.core.tls.TlsFixtures.serve
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the sync sends, in which order, and what it does with each answer (folder-sync S4, S5). */
class FolderSyncTest {
    private val web = MockWebServer()
    private val repo = FakeServerRepository()
    private val vault = FakeTokenVault()
    private val device = FakeFolderCopies()
    private val scope = CoroutineScope(Dispatchers.Default)
    private val sync = FolderSync(repo, ServerManager(repo, vault, TlsFixtures.baseClient()) { "x" }, device, scope, retryAfterMillis = 20)

    /** What was asked, without `GET /v1/me`. */
    private val asked = CopyOnWriteArrayList<String>()
    private var capabilities = """"folders""""

    /** What the server answers to a request instead of taking it. */
    private var refuse: (String) -> Pair<Int, String>? = { null }

    /** Holds the answer to `GET /v1/folders`. */
    @Volatile
    private var held: CountDownLatch? = null

    @Before
    fun setUp() {
        web.serve(TlsFixtures.caSigned)
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.url.encodedPath == "/v1/me") {
                    return json(200, """{"usuario":{"id":"marta","nombre":"Marta","rol":"usuario"},"agentes":[],"capacidades":[$capabilities]}""")
                }
                val line = "${request.method} ${request.url.encodedPath.removePrefix("/v1/")} ${request.body?.utf8().orEmpty()}".trim()
                asked += line
                refuse(line)?.let { (status, error) -> return json(status, """{"error":"$error","detalle":""}""") }
                return when {
                    line == "GET folders" -> {
                        held?.await(10, TimeUnit.SECONDS)
                        json(200, """{"carpetas":[{"carpeta_id":"f1","nombre":"Casa","posicion":0,"sesiones":["s1"]}]}""")
                    }
                    request.method == "DELETE" -> MockResponse.Builder().code(204).build()
                    request.method == "PUT" -> json(200, """{"session_id":"s","carpeta_id":null}""")
                    else -> json(200, """{"carpeta":{"carpeta_id":"there","nombre":"Casa","posicion":0,"sesiones":[]}}""")
                }
            }
        }
        web.start()
        runBlocking {
            repo.insert(Server("srv", "Casa", web.url("/").toString(), null, ServerPairing("dev1", User("marta", "Marta", "usuario"))))
            vault.put("srv", "tok")
        }
    }

    @After
    fun tearDown() {
        scope.cancel()
        web.close()
    }

    private fun json(code: Int, body: String) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    private fun folder(id: String, action: PendingFolder.Action, name: String? = null, position: Int? = null) =
        PendingFolder("srv", id, action, name, position)

    private fun waitFor(what: String, met: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!met()) {
            assertTrue(System.nanoTime() < deadline, "never: $what; asked $asked")
            Thread.sleep(5)
        }
    }

    @Test
    fun `what waits goes first, then what the server has is taken`() = runBlocking {
        device.folders += listOf(folder("new", CREATE, "Casa", 0), folder("moved", CHANGE, position = 4), folder("gone", DELETE))
        device.filings += listOf(PendingFiling("srv", "s1", "there", 1), PendingFiling("srv", "s2", null, null))

        assertTrue(sync.sync("srv"))

        // Deleting and renaming free the names that a new folder may want.
        assertEquals(
            listOf(
                // A new folder may be there already, if the answer to an earlier try was lost.
                "GET folders",
                "DELETE folders/gone",
                """PATCH folders/moved {"posicion":4}""",
                """POST folders {"carpeta_id":"new","nombre":"Casa","posicion":0}""",
                """PUT sessions/s1/folder {"carpeta_id":"there"}""",
                """PUT sessions/s2/folder {"carpeta_id":null}""",
                "GET folders",
            ),
            asked,
        )
        assertEquals(emptyList(), device.folders.toList())
        assertEquals(emptyList(), device.filings.toList())
        assertEquals("there", device.created["new"]?.id)
        assertEquals(listOf(RemoteFolder("f1", "Casa", 0, listOf("s1"))), device.taken.single())
    }

    @Test
    fun `a change the server refuses for good is dropped`() = runBlocking {
        device.folders += listOf(folder("gone", CHANGE, name = "Otra"), folder("bad", CREATE, "", 0))
        device.filings += PendingFiling("srv", "s1", "gone", 1)
        refuse = {
            when {
                it.startsWith("PATCH") || it.startsWith("PUT") -> 404 to "carpeta_no_encontrada"
                it.startsWith("POST") -> 422 to "solicitud_invalida"
                else -> null
            }
        }

        assertTrue(sync.sync("srv"))

        assertEquals(0, device.folders.size + device.filings.size)
        assertEquals(1, device.taken.size)
    }

    @Test
    fun `a name still in use is tried again once the others were renamed`() = runBlocking {
        device.folders += listOf(folder("a", CHANGE, name = "B"), folder("b", CHANGE, name = "C"))
        var freed = false
        refuse = {
            if (it.startsWith("PATCH folders/b")) freed = true
            if (it.startsWith("PATCH folders/a") && !freed) 409 to "carpeta_existente" else null
        }

        assertTrue(sync.sync("srv"))

        assertEquals(listOf("a", "b", "a"), asked.filter { it.startsWith("PATCH") }.map { it.substringAfter("folders/").first().toString() })
        assertEquals(emptyList(), device.folders.toList())
    }

    @Test
    fun `a new folder the server already has is not sent again`() = runBlocking {
        device.folders += listOf(folder("f1", CREATE, "Casa", 0), folder("new", CREATE, "Otra", 0))

        assertTrue(sync.sync("srv"))

        assertEquals("f1", device.created["f1"]?.id)
        assertEquals(listOf("new"), asked.filter { it.startsWith("POST") }.map { it.substringAfter("carpeta_id\":\"").substringBefore('"') })
    }

    @Test
    fun `renames that go round for ever end`() = runBlocking {
        // The server refuses whatever is done to free the name.
        device.folders += folder("f1", CHANGE, name = "Casa")
        refuse = { if (it.startsWith("PATCH")) 409 to "carpeta_existente" else null }

        assertTrue(sync.sync("srv"))

        assertEquals(emptyList(), device.folders.toList())
    }

    @Test
    fun `a name that stays in use drops the rename`() = runBlocking {
        device.folders += folder("a", CHANGE, name = "B")
        refuse = { if (it.startsWith("PATCH")) 409 to "carpeta_existente" else null }

        assertTrue(sync.sync("srv"))

        assertEquals(1, asked.count { it.startsWith("PATCH") })
        assertEquals(emptyList(), device.folders.toList())
    }

    @Test
    fun `a server that cannot answer now keeps the changes waiting, and it is tried again`() = runBlocking {
        device.folders += listOf(folder("a", CHANGE, position = 1), folder("new", CREATE, "Casa", 0))
        refuse = { if (it.startsWith("PATCH")) 503 to "no_disponible" else null }

        assertFalse(sync.sync("srv"))
        // Nothing after it: a new folder may need the name of one still to be renamed.
        assertEquals(0, asked.count { it.startsWith("POST") })
        assertEquals(2, device.folders.size)

        sync.ask("srv")
        waitFor("a second try") { asked.count { it.startsWith("PATCH") } >= 3 }
        refuse = { null }
        waitFor("all sent") { device.folders.isEmpty() }
    }

    @Test
    fun `a device the server no longer knows keeps its changes`() = runBlocking {
        device.folders += folder("a", CHANGE, position = 1)
        refuse = { 401 to "no_autenticado" }

        sync.sync("srv")

        assertEquals(1, device.folders.size)
    }

    @Test
    fun `a server without folders is asked nothing`() = runBlocking {
        capabilities = """"message_queue""""
        device.folders += folder("new", CREATE, "Casa", 0)

        assertTrue(sync.sync("srv"))

        assertEquals(emptyList(), asked.toList())
        assertEquals(1, device.folders.size)
    }

    @Test
    fun `a notice that comes while reading has it read once more, and only once`() = runBlocking {
        held = CountDownLatch(1)
        val first = async(Dispatchers.Default) { sync.sync("srv") }
        waitFor("the first reading") { asked.size == 1 }

        val later = List(5) { async(Dispatchers.Default) { sync.sync("srv") } }
        // They wait for their turn: none can have been answered by a reading older than them.
        Thread.sleep(200)
        held!!.countDown()

        assertEquals(List(6) { true }, (listOf(first) + later).awaitAll())
        assertEquals(2, asked.size)
    }

    @Test
    fun `a failure of the device's database does not go further`() = runBlocking {
        device.broken = true

        assertFalse(sync.sync("srv"))
    }
}

/** What waits on the device, kept in memory. */
class FakeFolderCopies : FolderCopies {
    val folders = CopyOnWriteArrayList<PendingFolder>()
    val filings = CopyOnWriteArrayList<PendingFiling>()
    val created = mutableMapOf<String, RemoteFolder>()
    val taken = CopyOnWriteArrayList<List<RemoteFolder>>()
    var broken = false

    override suspend fun pendingFolders(serverId: String) = folders.filter { it.serverId == serverId }

    override suspend fun pendingFilings(serverId: String) = filings.filter { it.serverId == serverId }

    override suspend fun settle(sent: PendingFolder, created: RemoteFolder?) {
        folders -= sent
        created?.let { this.created[sent.id] = it }
    }

    override suspend fun settle(sent: PendingFiling) {
        filings -= sent
    }

    override suspend fun take(serverId: String, folders: List<RemoteFolder>) {
        check(!broken)
        taken += folders
    }
}
