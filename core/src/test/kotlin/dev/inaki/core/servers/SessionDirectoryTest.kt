package dev.inaki.core.servers

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Session
import dev.inaki.core.api.User
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.tls.Fingerprint
import dev.inaki.core.tls.TlsFixtures
import dev.inaki.core.tls.TlsFixtures.serve
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
import kotlin.test.assertIs

class SessionDirectoryTest {
    private val web = MockWebServer()
    private val repo = FakeServerRepository()
    private val vault = FakeTokenVault()
    private val store = FakeSessionStore()
    private val messages = FakeMessageCache()
    private val renames = FakePendingRenames()
    private val unreads = FakePendingUnreads()
    private val instructions = FakeSessionInstructionsStore()
    private lateinit var directory: SessionDirectory
    private val marta = ServerPairing("dev1", User("marta", "Marta", "usuario"))

    @Before
    fun setUp() {
        web.serve(TlsFixtures.caSigned)
        web.start()
        val manager = ServerManager(repo, vault, TlsFixtures.baseClient()) { "x" }
        directory = SessionDirectory(repo, manager, store, SessionSync(messages) { manager.api(repo.get(it)!!) }, renames, unreads, instructions)
    }

    @After
    fun tearDown() {
        web.close()
    }

    private suspend fun paired(id: String = "srv-1", pairing: ServerPairing = marta): Server {
        val server = Server(id, "Casa", web.url("/").toString(), null, pairing)
        repo.insert(server)
        vault.put(id, "device-tok")
        return server
    }

    private fun json(code: Int, body: String) = web.enqueue(
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build(),
    )

    private fun session(id: String, kind: String = "persistente") =
        """{"session_id":"$id","agent_id":"inaki","tipo":"$kind","titulo":"T $id",
           "creada":"2026-12-02T10:00:00+00:00","actualizada":"2026-12-02T10:00:00+00:00","no_leidos":1,"trabajando":false}"""

    private val me = """{"usuario":{"id":"marta","nombre":"Marta","rol":"usuario"},"agentes":[{"id":"inaki","nombre":"Iñaki"}]}"""

    @Test
    fun `refreshing a server reloads its agents and replaces its cached sessions`() = runTest {
        paired()
        store.replace("srv-1", listOf(Session("gone", "inaki", "persistente", null, "a", "a")))
        json(200, me)
        json(200, """{"sesiones":[${session("b", "bandeja")},${session("s1")}]}""")

        assertEquals(ServerStatus.ONLINE, directory.refresh("srv-1"))

        assertEquals(listOf("b", "s1"), directory.observe().first().map { it.session.id })
        assertEquals(listOf("inaki"), repo.agents("srv-1").map { it.id })
        assertEquals("Bearer device-tok", web.takeRequest().headers["Authorization"])
    }

    @Test
    fun `refreshing also brings the avatars in line and keeps the stored role current`() = runTest {
        val root = java.nio.file.Files.createTempDirectory("dir-avatars").toFile().apply { deleteOnExit() }
        val avatars = AgentAvatarStore(root)
        val manager = ServerManager(repo, vault, TlsFixtures.baseClient(), avatars) { "x" }
        val withAvatars = SessionDirectory(repo, manager, store, SessionSync(messages) { manager.api(repo.get(it)!!) }, renames, unreads, instructions)
        paired()
        json(200, """{"usuario":{"id":"marta","nombre":"Marta","rol":"operator"},"agentes":[{"id":"inaki","nombre":"Iñaki","avatar":"aaaaaaaaaaaa"}]}""")
        web.enqueue(MockResponse.Builder().code(200).addHeader("ETag", "\"aaaaaaaaaaaa\"").body("WEBP").build())
        json(200, """{"sesiones":[]}""")

        assertEquals(ServerStatus.ONLINE, withAvatars.refresh("srv-1"))

        assertEquals("aaaaaaaaaaaa", avatars.version(dev.inaki.core.devicetools.AgentKey("srv-1", "inaki")))
        assertEquals("operator", repo.get("srv-1")!!.pairing!!.user.role)
    }

    /** Folder sync S1: after the sessions, so that the ones in a folder are known. */
    @Test
    fun `refreshing brings the folders of a server that has them`() = runTest {
        val copies = FakeFolderCopies()
        val manager = ServerManager(repo, vault, TlsFixtures.baseClient()) { "x" }
        val withFolders = SessionDirectory(
            repo, manager, store, SessionSync(messages) { manager.api(repo.get(it)!!) }, renames, unreads, instructions,
            FolderSync(repo, manager, copies, backgroundScope),
        )
        paired()
        json(200, me.dropLast(1) + ""","capacidades":["folders"]}""")
        json(200, """{"sesiones":[${session("s1")}]}""")
        json(200, """{"carpetas":[{"carpeta_id":"f1","nombre":"Casa","posicion":0,"sesiones":["s1"]}]}""")

        assertEquals(ServerStatus.ONLINE, withFolders.refresh("srv-1"))

        assertEquals(listOf("s1"), copies.taken.single().single().sessions)
    }

    private fun sessionWith(id: String, unread: Int) =
        """{"session_id":"$id","agent_id":"inaki","tipo":"persistente","titulo":"T $id",
           "creada":"2026-12-02T10:00:00+00:00","actualizada":"2026-12-02T10:00:00+00:00","no_leidos":$unread,"trabajando":false}"""

    /** Offline history S5: after a refresh, sessions with unread messages get their newest page kept. */
    @Test
    fun `refreshing and syncing keeps the newest page of every session with unread messages`() = runTest {
        paired()
        json(200, me)
        json(200, """{"sesiones":[${sessionWith("nuevo", 2)},${sessionWith("leido", 0)}]}""")
        json(200, """{"mensajes":[{"id":8,"role":"assistant","content":"hola"},{"id":7,"role":"user","content":"ey"}],"siguiente":7}""")

        assertEquals(ServerStatus.ONLINE, directory.refreshAndSync("srv-1"))

        web.takeRequest()
        web.takeRequest()
        assertEquals("/v1/sessions/nuevo/messages", web.takeRequest().url.encodedPath)
        assertEquals(3, web.requestCount)
        assertEquals<List<Long?>?>(listOf(8L, 7L), messages.kept["srv-1" to "nuevo"]?.map { it.id })
        assertEquals(null, messages.kept["srv-1" to "leido"])
    }

    @Test
    fun `a page that cannot be fetched keeps nothing and the refresh still reads as online`() = runTest {
        paired()
        json(200, me)
        json(200, """{"sesiones":[${sessionWith("nuevo", 1)}]}""")
        json(500, """{"error":"interno","detalle":"x"}""")

        assertEquals(ServerStatus.ONLINE, directory.refreshAndSync("srv-1"))
        assertEquals(emptyMap(), messages.kept)
    }

    @Test
    fun `a copy that cannot be written does not fail the refresh`() = runTest {
        paired()
        val broken = object : MessageCache by messages {
            override suspend fun sync(
                serverId: String,
                sessionId: String,
                from: SyncMark,
                after: Long?,
                page: dev.inaki.core.api.MessagePage,
                replace: Boolean,
            ): Boolean =
                error("disk full")
        }
        val manager = ServerManager(repo, vault, TlsFixtures.baseClient()) { "x" }
        val directory = SessionDirectory(repo, manager, store, SessionSync(broken) { manager.api(repo.get(it)!!) }, renames, unreads, instructions)
        json(200, me)
        json(200, """{"sesiones":[${sessionWith("nuevo", 1)}]}""")
        json(200, """{"mensajes":[{"id":8,"role":"assistant","content":"hola"}],"siguiente":null}""")

        assertEquals(ServerStatus.ONLINE, directory.refreshAndSync("srv-1"))
        assertEquals(listOf("nuevo"), directory.observe().first().map { it.session.id })
    }

    @Test
    fun `an unreachable server is not synced`() = runTest {
        paired()
        store.replace("srv-1", listOf(Session("s1", "inaki", "persistente", null, "a", "a", unread = 3)))
        web.close()

        assertEquals(ServerStatus.OFFLINE, directory.refreshAndSync("srv-1"))
        assertEquals(emptyMap(), messages.kept)
    }

    @Test
    fun `an unreachable server keeps its cached list and reads as offline`() = runTest {
        paired()
        store.replace("srv-1", listOf(Session("s1", "inaki", "persistente", null, "a", "a")))
        web.close()

        assertEquals(ServerStatus.OFFLINE, directory.refresh("srv-1"))
        assertEquals(listOf("s1"), directory.observe().first().map { it.session.id })
    }

    @Test
    fun `a revoked device reads as revoked`() = runTest {
        paired()
        json(401, """{"error":"no_autenticado","detalle":"x"}""")

        assertEquals(ServerStatus.REVOKED, directory.refresh("srv-1"))
    }

    @Test
    fun `a pinned server presenting another key reads as key changed`() = runTest {
        paired(pairing = marta.copy(certPin = Fingerprint.of(TlsFixtures.selfSigned.certificate).pin))

        assertEquals(ServerStatus.KEY_CHANGED, directory.refresh("srv-1"))
        assertEquals(0, web.requestCount)
    }

    @Test
    fun `an unpaired server is not asked`() = runTest {
        repo.insert(Server("srv-2", "Oficina", web.url("/").toString(), null, null))

        assertEquals(mapOf("srv-2" to ServerStatus.UNPAIRED), directory.refreshAll())
        assertEquals(0, web.requestCount)
    }

    @Test
    fun `creating a session posts the agent and caches the result`() = runTest {
        paired()
        json(201, """{"sesion":${session("new")}}""")

        val created = assertIs<ServerResult.Ok<CachedSession>>(directory.create("srv-1", "inaki")).value

        assertEquals(CachedSession("srv-1", created.session), directory.observe().first().single())
        val body = Json.parseToJsonElement(web.takeRequest().body!!.utf8()).jsonObject
        assertEquals("inaki", body["agent_id"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a session created while the list is on its way stays when that list arrives`() = runTest {
        paired()
        val asked = CountDownLatch(1)
        val created = CountDownLatch(1)
        val onServer = CopyOnWriteArrayList<String>()
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = when {
                    request.url.encodedPath == "/v1/me" -> me
                    request.method == "POST" -> """{"sesion":${session("new")}}""".also { onServer += session("new") }
                    // What it has when it is asked, which is answered late.
                    else -> """{"sesiones":[${onServer.joinToString()}]}""".also {
                        asked.countDown()
                        created.await(10, TimeUnit.SECONDS)
                    }
                }
                return MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body(body).build()
            }
        }

        val refreshed = async(Dispatchers.IO) { directory.refresh("srv-1") }
        withContext(Dispatchers.IO) { asked.await(10, TimeUnit.SECONDS) }
        assertIs<ServerResult.Ok<CachedSession>>(directory.create("srv-1", "inaki"))
        created.countDown()

        assertEquals(ServerStatus.ONLINE, refreshed.await())
        assertEquals(listOf("new"), directory.observe().first().map { it.session.id })
    }

    @Test
    fun `renaming a session patches the trimmed title and caches the result`() = runTest {
        paired()
        store.upsert("srv-1", Session("s1", "inaki", "persistente", "Old", "2026-12-02T10:00:00+00:00", "2026-12-02T10:00:00+00:00"))
        json(200, """{"sesion":${session("s1").replace("T s1", "Viaje")}}""")

        val renamed = assertIs<ServerResult.Ok<CachedSession>>(directory.rename("srv-1", "s1", "  Viaje ")).value

        assertEquals("Viaje", renamed.session.title)
        assertEquals("Viaje", directory.observe().first().single().session.title)
        val request = web.takeRequest()
        assertEquals("PATCH", request.method)
        assertEquals("Viaje", Json.parseToJsonElement(request.body!!.utf8()).jsonObject["titulo"]!!.jsonPrimitive.content)
    }

    @Test
    fun `renaming while the agent answers keeps the session working`() = runTest {
        paired()
        store.upsert("srv-1", Session("s1", "inaki", "persistente", "Old", "2026-12-02T10:00:00+00:00", "2026-12-02T10:00:00+00:00", working = true))
        json(200, """{"sesion":{"session_id":"s1","agent_id":"inaki","tipo":"persistente","titulo":"Viaje",
           "creada":"2026-12-02T10:00:00+00:00","actualizada":"2026-12-02T10:00:00+00:00","no_leidos":0}}""")

        directory.rename("srv-1", "s1", "Viaje")

        val cached = directory.observe().first().single().session
        assertEquals("Viaje", cached.title)
        assertEquals(true, cached.working)
    }

    @Test
    fun `a blank title is refused without asking the server and keeps the cache`() = runTest {
        paired()
        store.upsert("srv-1", Session("s1", "inaki", "persistente", "Old", "2026-12-02T10:00:00+00:00", "2026-12-02T10:00:00+00:00"))

        assertIs<ServerResult.Err>(directory.rename("srv-1", "s1", "   "))

        assertEquals(0, web.requestCount)
        assertEquals("Old", directory.observe().first().single().session.title)
    }

    @Test
    fun `a refused rename reports the api error and keeps the cached title`() = runTest {
        paired()
        store.upsert("srv-1", Session("s1", "inaki", "persistente", "Old", "2026-12-02T10:00:00+00:00", "2026-12-02T10:00:00+00:00"))
        json(409, """{"error":"bandeja_no_renombrable","detalle":"x"}""")

        val error = assertIs<ServerError.Api>(assertIs<ServerResult.Err>(directory.rename("srv-1", "s1", "X")).error)

        assertEquals("bandeja_no_renombrable", assertIs<ApiResult.HttpError>(error.cause).error)
        assertEquals("Old", directory.observe().first().single().session.title)
    }

    private suspend fun cachedOld() =
        store.upsert("srv-1", Session("s1", "inaki", "persistente", "Old", "2026-12-02T10:00:00+00:00", "2026-12-02T10:00:00+00:00"))

    private fun titled(id: String, title: String) = session(id).replace("T $id", title)

    @Test
    fun `renaming without network shows the new title at once and keeps it to send later`() = runTest {
        paired()
        cachedOld()
        web.close()

        val renamed = assertIs<ServerResult.Ok<CachedSession>>(directory.rename("srv-1", "s1", " Viaje ")).value

        assertEquals("Viaje", renamed.session.title)
        assertEquals("Viaje", directory.observe().first().single().session.title)
        assertEquals(listOf(PendingRename("srv-1", "s1", "Viaje")), renames.of("srv-1"))
    }

    @Test
    fun `a server that cannot answer right now keeps the rename to send later too`() = runTest {
        paired()
        cachedOld()
        json(503, """{"error":"no_disponible","detalle":"x"}""")

        assertIs<ServerResult.Ok<CachedSession>>(directory.rename("srv-1", "s1", "Viaje"))

        assertEquals(listOf(PendingRename("srv-1", "s1", "Viaje")), renames.of("srv-1"))
    }

    @Test
    fun `a refused rename is not kept to send later`() = runTest {
        paired()
        cachedOld()
        json(409, """{"error":"bandeja_no_renombrable","detalle":"x"}""")

        assertIs<ServerResult.Err>(directory.rename("srv-1", "s1", "Viaje"))

        assertEquals(emptyList(), renames.of("srv-1"))
    }

    @Test
    fun `renaming again offline keeps only the last title`() = runTest {
        paired()
        cachedOld()
        web.close()

        directory.rename("srv-1", "s1", "Viaje")
        directory.rename("srv-1", "s1", "Viaje a Asturias")

        assertEquals(listOf(PendingRename("srv-1", "s1", "Viaje a Asturias")), renames.of("srv-1"))
    }

    @Test
    fun `a rename that reaches the server drops an older one still waiting`() = runTest {
        paired()
        cachedOld()
        renames.put(PendingRename("srv-1", "s1", "Viaje"))
        json(200, """{"sesion":${titled("s1", "Otro")}}""")

        directory.rename("srv-1", "s1", "Otro")

        assertEquals(emptyList(), renames.of("srv-1"))
    }

    @Test
    fun `refreshing sends the waiting renames before reading the list`() = runTest {
        paired()
        renames.put(PendingRename("srv-1", "s1", "Viaje"))
        json(200, me)
        json(200, """{"sesion":${titled("s1", "Viaje")}}""")
        json(200, """{"sesiones":[${titled("s1", "Viaje")}]}""")

        assertEquals(ServerStatus.ONLINE, directory.refresh("srv-1"))

        assertEquals(emptyList(), renames.of("srv-1"))
        assertEquals("Viaje", directory.observe().first().single().session.title)
        web.takeRequest()
        val patch = web.takeRequest()
        assertEquals("PATCH", patch.method)
        assertEquals("/v1/sessions/s1", patch.url.encodedPath)
        assertEquals("Viaje", Json.parseToJsonElement(patch.body!!.utf8()).jsonObject["titulo"]!!.jsonPrimitive.content)
        assertEquals("GET", web.takeRequest().method)
    }

    @Test
    fun `a waiting rename the server refuses for good is dropped and its title comes back`() = runTest {
        paired()
        renames.put(PendingRename("srv-1", "s1", "Viaje"))
        json(200, me)
        json(404, """{"error":"sesion_no_encontrada","detalle":"x"}""")
        json(200, """{"sesiones":[${titled("s1", "Old")}]}""")

        directory.refresh("srv-1")

        assertEquals(emptyList(), renames.of("srv-1"))
        assertEquals("Old", directory.observe().first().single().session.title)
    }

    @Test
    fun `a waiting rename the server cannot take yet stays and keeps its title over the list`() = runTest {
        paired()
        renames.put(PendingRename("srv-1", "s1", "Viaje"))
        json(200, me)
        json(503, """{"error":"no_disponible","detalle":"x"}""")
        json(200, """{"sesiones":[${titled("s1", "Old")}]}""")

        assertEquals(ServerStatus.ONLINE, directory.refresh("srv-1"))

        assertEquals(listOf(PendingRename("srv-1", "s1", "Viaje")), renames.of("srv-1"))
        assertEquals("Viaje", directory.observe().first().single().session.title)
    }

    @Test
    fun `creating on a revoked device reports the api error`() = runTest {
        paired()
        json(401, """{"error":"no_autenticado","detalle":"x"}""")

        val error = assertIs<ServerError.Api>(assertIs<ServerResult.Err>(directory.create("srv-1", "inaki")).error)
        assertEquals(ApiResult.NOT_AUTHENTICATED, assertIs<ApiResult.HttpError>(error.cause).error)
    }

    @Test
    fun `a 401 on the sessions call after a good me reads as revoked and keeps the cache`() = runTest {
        paired()
        store.replace("srv-1", listOf(Session("s1", "inaki", "persistente", null, "a", "a")))
        json(200, me)
        json(401, """{"error":"no_autenticado","detalle":"x"}""")

        assertEquals(ServerStatus.REVOKED, directory.refresh("srv-1"))
        assertEquals(listOf("s1"), directory.observe().first().map { it.session.id })
    }

    @Test
    fun `the live stream says how the server is too`() {
        val revoked = ApiResult.HttpError(401, ApiResult.NOT_AUTHENTICATED, "x")
        val unreachable = ApiResult.NetworkError(java.io.IOException("x"))

        assertEquals(ServerStatus.ONLINE, SessionDirectory.statusOf(StreamUpdate.Connected))
        assertEquals(ServerStatus.OFFLINE, SessionDirectory.statusOf(StreamUpdate.Disconnected(1000, null)))
        assertEquals(ServerStatus.OFFLINE, SessionDirectory.statusOf(StreamUpdate.Disconnected(1000, unreachable)))
        assertEquals(ServerStatus.REVOKED, SessionDirectory.statusOf(StreamUpdate.Unauthorized(revoked)))
        assertEquals(null, SessionDirectory.statusOf(StreamUpdate.Event(ServerEvent.Resync)))
    }

    @Test
    fun `other 401 or 403 errors and 5xx read as offline, never revoked`() {
        fun http(status: Int, error: String) = ApiResult.HttpError(status, error, "d", null, null)

        assertEquals(ServerStatus.OFFLINE, SessionDirectory.statusOf(http(401, "otra")))
        assertEquals(ServerStatus.OFFLINE, SessionDirectory.statusOf(http(403, "prohibido")))
        assertEquals(ServerStatus.OFFLINE, SessionDirectory.statusOf(http(502, "x")))
        assertEquals(ServerStatus.OFFLINE, SessionDirectory.statusOf(ApiResult.NetworkError(java.io.IOException("x"))))
    }

    // --- marking a session unread ---------------------------------------------------

    private suspend fun cachedUnread(unread: Int) =
        store.replace("srv-1", listOf(Session("s1", "inaki", "persistente", "T", "a", "a", unread = unread)))

    private fun unreadAnswer(n: Int) = json(200, """{"session_id":"s1","no_leidos":$n}""")

    private suspend fun cachedCount() = directory.observe().first().single().session.unread

    // --- session instructions -------------------------------------------------------------

    private fun instructionsBody(id: String, text: String) = """{"session_id":"$id","instrucciones":"$text"}"""

    private fun putBody(index: Int = 0): String {
        repeat(index) { web.takeRequest() }
        val put = web.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/v1/sessions/s1/instructions", put.url.encodedPath)
        return Json.parseToJsonElement(put.body!!.utf8()).jsonObject["instrucciones"]!!.jsonPrimitive.content
    }

    @Test
    fun `reading the instructions asks the server and keeps a copy on the device`() = runTest {
        paired()
        json(200, instructionsBody("s1", "Sé breve."))

        val read = assertIs<ServerResult.Ok<SessionInstructions>>(directory.instructions("srv-1", "s1")).value

        assertEquals(SessionInstructions("srv-1", "s1", "Sé breve."), read)
        assertEquals(read, instructions.get("srv-1", "s1"))
        assertEquals("/v1/sessions/s1/instructions", web.takeRequest().url.encodedPath)
    }

    @Test
    fun `without network the device copy is read, and with none the read fails`() = runTest {
        paired()
        instructions.put(SessionInstructions("srv-1", "s1", "Sé breve."))
        web.close()

        val read = assertIs<ServerResult.Ok<SessionInstructions>>(directory.instructions("srv-1", "s1")).value

        assertEquals("Sé breve.", read.text)
        assertIs<ServerResult.Err>(directory.instructions("srv-1", "s2"))
    }

    @Test
    fun `instructions waiting to be sent are read from the device, not over them from the server`() = runTest {
        paired()
        instructions.put(SessionInstructions("srv-1", "s1", "Nuevas", pending = true))

        val read = assertIs<ServerResult.Ok<SessionInstructions>>(directory.instructions("srv-1", "s1")).value

        assertEquals(SessionInstructions("srv-1", "s1", "Nuevas", pending = true), read)
        assertEquals(0, web.requestCount)
    }

    @Test
    fun `saving the instructions sends them trimmed and keeps what the server kept`() = runTest {
        paired()
        json(200, instructionsBody("s1", "Sé breve."))

        val saved = assertIs<ServerResult.Ok<SessionInstructions>>(
            directory.setInstructions("srv-1", "s1", "  Sé breve.\n"),
        ).value

        assertEquals(SessionInstructions("srv-1", "s1", "Sé breve."), saved)
        assertEquals(saved, instructions.get("srv-1", "s1"))
        assertEquals("Sé breve.", putBody())
    }

    @Test
    fun `saving without network keeps them on the device to send later`() = runTest {
        paired()
        cachedOld()
        web.close()

        val saved = assertIs<ServerResult.Ok<SessionInstructions>>(directory.setInstructions("srv-1", "s1", "Sé breve.")).value

        assertEquals(SessionInstructions("srv-1", "s1", "Sé breve.", pending = true), saved)
        assertEquals(listOf(saved), instructions.pending("srv-1"))
    }

    @Test
    fun `instructions the server refuses are not kept to send later`() = runTest {
        paired()
        cachedOld()
        json(404, """{"error":"sesion_no_encontrada","detalle":"x"}""")

        assertIs<ServerResult.Err>(directory.setInstructions("srv-1", "s1", "Sé breve."))

        assertEquals(null, instructions.get("srv-1", "s1"))
    }

    @Test
    fun `instructions longer than the server takes are refused without a request`() = runTest {
        paired()

        val result = directory.setInstructions("srv-1", "s1", "x".repeat(SessionDirectory.MAX_INSTRUCTIONS + 1))

        assertEquals(ServerResult.Err(ServerError.InstructionsTooLong), result)
        assertEquals(0, web.requestCount)
    }

    @Test
    fun `refreshing sends the waiting instructions before reading the list`() = runTest {
        paired()
        instructions.put(SessionInstructions("srv-1", "s1", "Sé breve.", pending = true))
        json(200, me)
        json(200, instructionsBody("s1", "Sé breve."))
        json(200, """{"sesiones":[${session("s1")}]}""")

        assertEquals(ServerStatus.ONLINE, directory.refresh("srv-1"))

        assertEquals(SessionInstructions("srv-1", "s1", "Sé breve."), instructions.get("srv-1", "s1"))
        assertEquals("Sé breve.", putBody(index = 1))
        assertEquals("GET", web.takeRequest().method)
    }

    @Test
    fun `waiting instructions the server refuses for good are dropped, ones it cannot take yet stay`() = runTest {
        paired()
        instructions.put(SessionInstructions("srv-1", "s1", "Sé breve.", pending = true))
        json(200, me)
        json(404, """{"error":"sesion_no_encontrada","detalle":"x"}""")
        json(200, """{"sesiones":[]}""")
        directory.refresh("srv-1")
        assertEquals(null, instructions.get("srv-1", "s1"))

        instructions.put(SessionInstructions("srv-1", "s1", "Otra vez.", pending = true))
        json(200, me)
        json(503, """{"error":"no_disponible","detalle":"x"}""")
        json(200, """{"sesiones":[]}""")
        directory.refresh("srv-1")
        assertEquals(SessionInstructions("srv-1", "s1", "Otra vez.", pending = true), instructions.get("srv-1", "s1"))
    }

    @Test
    fun `marking a session unread sends the state and caches the server's count`() = runTest {
        paired()
        cachedUnread(0)
        unreadAnswer(1)

        assertIs<ServerResult.Ok<Unit>>(directory.setUnread("srv-1", "s1", true))

        val put = web.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/v1/sessions/s1/unread", put.url.encodedPath)
        assertEquals("true", Json.parseToJsonElement(put.body!!.utf8()).jsonObject["no_leida"]!!.jsonPrimitive.content)
        assertEquals(1, cachedCount())
        assertEquals(emptyList(), unreads.of("srv-1"))
    }

    @Test
    fun `marking a session read sends false and clears its count`() = runTest {
        paired()
        cachedUnread(3)
        unreadAnswer(0)

        directory.setUnread("srv-1", "s1", false)

        assertEquals("false", Json.parseToJsonElement(web.takeRequest().body!!.utf8()).jsonObject["no_leida"]!!.jsonPrimitive.content)
        assertEquals(0, cachedCount())
    }

    @Test
    fun `marking unread without network keeps the state to send later and leaves the server's count`() = runTest {
        paired()
        cachedUnread(0)
        web.close()

        assertIs<ServerResult.Ok<Unit>>(directory.setUnread("srv-1", "s1", true))

        assertEquals(0, cachedCount())
        assertEquals(listOf(PendingUnread("srv-1", "s1", true)), directory.observePendingUnreads().first())
        assertEquals(listOf(PendingUnread("srv-1", "s1", true)), unreads.of("srv-1"))
    }

    @Test
    fun `marking read offline keeps the count and the last state given wins`() = runTest {
        paired()
        cachedUnread(4)
        web.close()

        directory.setUnread("srv-1", "s1", true)
        directory.setUnread("srv-1", "s1", false)

        assertEquals(4, cachedCount())
        assertEquals(listOf(PendingUnread("srv-1", "s1", false)), unreads.of("srv-1"))
    }

    @Test
    fun `a refused mark is reported and not kept`() = runTest {
        paired()
        cachedUnread(0)
        json(404, """{"error":"sesion_no_encontrada","detalle":"x"}""")

        assertIs<ServerResult.Err>(directory.setUnread("srv-1", "s1", true))

        assertEquals(0, cachedCount())
        assertEquals(emptyList(), unreads.of("srv-1"))
    }

    @Test
    fun `refreshing sends the waiting marks before reading the list`() = runTest {
        paired()
        unreads.put(PendingUnread("srv-1", "s1", true))
        json(200, me)
        unreadAnswer(1)
        json(200, """{"sesiones":[${sessionWith("s1", 1)}]}""")

        assertEquals(ServerStatus.ONLINE, directory.refresh("srv-1"))

        assertEquals(emptyList(), unreads.of("srv-1"))
        web.takeRequest()
        val put = web.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/v1/sessions/s1/unread", put.url.encodedPath)
        assertEquals("GET", web.takeRequest().method)
    }

    @Test
    fun `a waiting mark the server cannot take yet stays and the list keeps the server's counts`() = runTest {
        paired()
        unreads.put(PendingUnread("srv-1", "s1", true))
        unreads.put(PendingUnread("srv-1", "s2", false))
        json(200, me)
        json(503, """{"error":"no_disponible","detalle":"x"}""")
        json(503, """{"error":"no_disponible","detalle":"x"}""")
        json(200, """{"sesiones":[${sessionWith("s1", 0)},${sessionWith("s2", 5)}]}""")

        directory.refresh("srv-1")

        assertEquals(2, unreads.of("srv-1").size)
        val counts = directory.observe().first().associate { it.session.id to it.session.unread }
        assertEquals(mapOf("s1" to 0, "s2" to 5), counts)
    }

    @Test
    fun `a waiting mark the server refuses for good is dropped`() = runTest {
        paired()
        unreads.put(PendingUnread("srv-1", "s1", true))
        json(200, me)
        json(404, """{"error":"sesion_no_encontrada","detalle":"x"}""")
        json(200, """{"sesiones":[${sessionWith("s1", 0)}]}""")

        directory.refresh("srv-1")

        assertEquals(emptyList(), unreads.of("srv-1"))
        assertEquals(0, cachedCount())
    }

}

/** Keeps what it is given per (server, session), in arrival order. */
class FakeMessageCache : MessageCache {
    val kept = mutableMapOf<Pair<String, String>, MutableList<dev.inaki.core.api.Message>>()

    fun recent(serverId: String, sessionId: String) = kept[serverId to sessionId].orEmpty().toList()

    override fun observe(serverId: String, sessionId: String): Flow<KeptMessages> =
        kotlinx.coroutines.flow.flowOf(KeptMessages(recent(serverId, sessionId)))

    override suspend fun keep(serverId: String, sessionId: String, messages: List<dev.inaki.core.api.Message>) {
        kept.getOrPut(serverId to sessionId) { mutableListOf() } += messages
    }

    /** What [mark] says, and whether [sync] stores; false once for each rewind queued in [rewinds]. */
    var mark = SyncMark()
    var rewinds = 0
    val asked = mutableListOf<Long?>()
    val startedOver = mutableListOf<String>()

    override suspend fun keepSent(serverId: String, sessionId: String, message: dev.inaki.core.api.Message) =
        keep(serverId, sessionId, listOf(message))

    override suspend fun mark(serverId: String, sessionId: String) = mark

    override suspend fun sync(
        serverId: String,
        sessionId: String,
        from: SyncMark,
        after: Long?,
        page: dev.inaki.core.api.MessagePage,
        replace: Boolean,
    ): Boolean {
        asked += after
        if (rewinds > 0) return false.also { rewinds-- }
        keep(serverId, sessionId, page.messages)
        return true
    }

    override suspend fun keepOlder(serverId: String, sessionId: String, before: Long, page: dev.inaki.core.api.MessagePage) =
        keep(serverId, sessionId, page.messages)

    override suspend fun startOver(serverId: String) {
        startedOver += serverId
    }

    override suspend fun taken(serverId: String, sessionId: String, ids: Collection<Long>) {
        kept[serverId to sessionId]?.replaceAll { if (it.id in ids) it.copy(delivery = null) else it }
    }

    override suspend fun withdrawn(serverId: String, sessionId: String, ids: Collection<Long>) {
        kept[serverId to sessionId]?.removeAll { it.id in ids }
    }

    val dropped = mutableListOf<Triple<String, String, Long>>()

    override suspend fun dropFrom(serverId: String, sessionId: String, fromId: Long) {
        dropped += Triple(serverId, sessionId, fromId)
        kept[serverId to sessionId]?.removeAll { (it.id ?: Long.MIN_VALUE) >= fromId }
    }
}

class FakeSessionStore : SessionStore {
    private val all = MutableStateFlow<List<CachedSession>>(emptyList())

    override fun observe(): Flow<List<CachedSession>> = all

    override suspend fun replace(serverId: String, sessions: List<Session>) {
        all.value = all.value.filterNot { it.serverId == serverId } + sessions.map { CachedSession(serverId, it) }
    }

    override suspend fun upsert(serverId: String, session: Session) {
        all.value = all.value.filterNot { it.serverId == serverId && it.session.id == session.id } +
            CachedSession(serverId, session)
    }

    override suspend fun remove(serverId: String, sessionId: String) {
        all.value = all.value.filterNot { it.serverId == serverId && it.session.id == sessionId }
    }

    override suspend fun setUnread(serverId: String, sessionId: String, unread: Int) = edit(serverId, sessionId) {
        it.copy(unread = unread)
    }

    override suspend fun setWorking(serverId: String, sessionId: String, working: Boolean) = edit(serverId, sessionId) {
        it.copy(working = working)
    }

    private fun edit(serverId: String, sessionId: String, change: (Session) -> Session) {
        all.value = all.value.map {
            if (it.serverId == serverId && it.session.id == sessionId) it.copy(session = change(it.session)) else it
        }
    }
}

class FakePendingRenames : PendingRenames {
    private val all = mutableListOf<PendingRename>()

    override suspend fun put(rename: PendingRename) {
        all.removeAll { it.serverId == rename.serverId && it.sessionId == rename.sessionId }
        all += rename
    }

    override suspend fun of(serverId: String) = all.filter { it.serverId == serverId }

    override suspend fun remove(rename: PendingRename) {
        all.remove(rename)
    }

    override suspend fun clear(serverId: String, sessionId: String) {
        all.removeAll { it.serverId == serverId && it.sessionId == sessionId }
    }
}

class FakePendingUnreads : PendingUnreads {
    private val flow = MutableStateFlow<List<PendingUnread>>(emptyList())
    private var all: List<PendingUnread>
        get() = flow.value
        set(value) { flow.value = value }

    override fun observe(): Flow<List<PendingUnread>> = flow

    override suspend fun put(mark: PendingUnread) {
        all = all.filterNot { it.serverId == mark.serverId && it.sessionId == mark.sessionId } + mark
    }

    override suspend fun of(serverId: String) = all.filter { it.serverId == serverId }

    override suspend fun remove(mark: PendingUnread) {
        all = all - mark
    }

    override suspend fun clear(serverId: String, sessionId: String) {
        all = all.filterNot { it.serverId == serverId && it.sessionId == sessionId }
    }
}


class FakeSessionInstructionsStore : SessionInstructionsStore {
    private val all = mutableMapOf<Pair<String, String>, SessionInstructions>()

    override suspend fun get(serverId: String, sessionId: String) = all[serverId to sessionId]

    override suspend fun put(instructions: SessionInstructions) {
        all[instructions.serverId to instructions.sessionId] = instructions
    }

    override suspend fun pending(serverId: String) = all.values.filter { it.serverId == serverId && it.pending }

    override suspend fun settle(sent: SessionInstructions, confirmed: String?) {
        val key = sent.serverId to sent.sessionId
        if (all[key] != sent) return
        if (confirmed == null) all.remove(key) else all[key] = sent.copy(text = confirmed, pending = false)
    }
}
