package dev.inaki.core.servers

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.User
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServerManagerTest {
    private val web = MockWebServer()
    private val repo = FakeServerRepository()
    private val vault = FakeTokenVault()
    private var nextId = 0
    private lateinit var manager: ServerManager

    @Before
    fun setUp() {
        web.start()
        manager = ServerManager(repo, vault, OkHttpClient()) { "srv-${++nextId}" }
    }

    @After
    fun tearDown() {
        web.close()
    }

    private fun webUrl() = web.url("/").toString().removeSuffix("/")

    private fun <T> ServerResult<T>.ok(): T {
        assertIs<ServerResult.Ok<T>>(this, "expected Ok, got $this")
        return value
    }

    private fun pairOk(user: String = "marta") = web.enqueue(
        MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body(
            """{"token_dispositivo":"device-tok","device_id":"dev1",
               "usuario":{"id":"$user","nombre":"Marta","rol":"usuario"},
               "agentes":[{"id":"inaki","nombre":"Iñaki","descripcion":""}]}""",
        ).build(),
    )

    // --- add / edit -------------------------------------------------------------------

    @Test
    fun `adding a server stores alias, url and port, unpaired`() = runTest {
        val server = manager.add(alias = " Casa ", url = " https://inaki.example.com ", port = null).ok()

        assertEquals(Server("srv-1", "Casa", "https://inaki.example.com", null, null), server)
        assertEquals(listOf(server), repo.all())
    }

    @Test
    fun `invalid alias or address is refused and nothing is stored`() = runTest {
        assertEquals(ServerError.BlankAlias, assertIs<ServerResult.Err>(manager.add("  ", "https://h", null)).error)
        assertEquals(ServerError.InvalidAddress, assertIs<ServerResult.Err>(manager.add("Casa", "ftp://h", null)).error)
        assertEquals(ServerError.InvalidAddress, assertIs<ServerResult.Err>(manager.add("Casa", "https://h", 70000)).error)
        assertEquals(emptyList(), repo.all())
    }

    @Test
    fun `editing the address keeps the pairing and the token (D-24)`() = runTest {
        val added = manager.add("Casa", webUrl(), null).ok()
        pairOk()
        manager.pair(added.id, "reg-1", "Pixel").ok()

        val edited = manager.edit(added.id, "Casa (túnel)", "https://inaki.example.com", 443).ok()

        assertEquals("Casa (túnel)", edited.alias)
        assertEquals("https://inaki.example.com", edited.url)
        assertEquals(443, edited.port)
        assertEquals("dev1", edited.pairing!!.deviceId)
        assertEquals("device-tok", vault.get(added.id))
    }

    @Test
    fun `editing an unknown server is not found`() = runTest {
        assertEquals(ServerError.NotFound, assertIs<ServerResult.Err>(manager.edit("nope", "A", "https://h", null)).error)
    }

    // --- pairing --------------------------------------------------------------------------

    @Test
    fun `pairing redeems the token and stores the device token apart from the server row`() = runTest {
        val added = manager.add("Casa", webUrl(), null).ok()
        pairOk()

        val paired = manager.pair(added.id, "  reg-123\n", "Pixel 8").ok()

        val request = web.takeRequest()
        assertEquals("/v1/pair", request.url.encodedPath)
        val body = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
        assertEquals("reg-123", body["token_registro"]!!.jsonPrimitive.content)
        assertEquals("Pixel 8", body["nombre_dispositivo"]!!.jsonPrimitive.content)
        assertEquals(ServerPairing("dev1", User("marta", "Marta", "usuario")), paired.pairing)
        assertEquals(paired, repo.get(added.id))
        assertEquals("device-tok", vault.get(added.id))
        assertEquals(listOf("inaki"), repo.agents(added.id).map { it.id })
    }

    @Test
    fun `a rejected registration token stores nothing`() = runTest {
        val added = manager.add("Casa", webUrl(), null).ok()
        web.enqueue(
            MockResponse.Builder().code(401).addHeader("Content-Type", "application/json")
                .body("""{"error":"token_invalido","detalle":"El token de registro no existe, venció o ya se usó."}""").build(),
        )

        val error = assertIs<ServerError.Api>(assertIs<ServerResult.Err>(manager.pair(added.id, "used", "Pixel")).error)

        assertEquals("token_invalido", assertIs<ApiResult.HttpError>(error.cause).error)
        assertNull(repo.get(added.id)!!.pairing)
        assertNull(vault.get(added.id))
    }

    @Test
    fun `a blank registration token is refused without a request`() = runTest {
        val added = manager.add("Casa", webUrl(), null).ok()

        assertEquals(ServerError.BlankToken, assertIs<ServerResult.Err>(manager.pair(added.id, " \n", "Pixel")).error)
        assertEquals(0, web.requestCount)
    }

    @Test
    fun `re-pairing replaces the previous device token`() = runTest {
        val added = manager.add("Casa", webUrl(), null).ok()
        vault.put(added.id, "old-token")
        pairOk()

        manager.pair(added.id, "reg-2", "Pixel").ok()

        assertEquals("device-tok", vault.get(added.id))
    }

    @Test
    fun `the api of a paired server sends its own token`() = runTest {
        val added = manager.add("Casa", webUrl(), null).ok()
        pairOk()
        manager.pair(added.id, "reg-1", "Pixel").ok()
        web.takeRequest()
        web.enqueue(
            MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
                .body("""{"usuario":{"id":"marta","nombre":"Marta","rol":"usuario"},"agentes":[]}""").build(),
        )

        manager.api(repo.get(added.id)!!)!!.me()

        assertEquals("Bearer device-tok", web.takeRequest().headers["Authorization"])
    }

    @Test
    fun `re-pairing as another user drops what the previous user had cached`() = runTest {
        val added = manager.add("Casa", webUrl(), null).ok()
        pairOk("marta")
        manager.pair(added.id, "reg-1", "Pixel").ok()
        pairOk("marta")
        manager.pair(added.id, "reg-2", "Pixel").ok()
        assertEquals(emptyList(), repo.accountDataCleared)

        pairOk("juan")
        manager.pair(added.id, "reg-3", "Pixel").ok()

        assertEquals(listOf(added.id), repo.accountDataCleared)
    }

    @Test
    fun `pairing a server removed during the call stores nothing`() = runTest {
        val added = manager.add("Casa", webUrl(), null).ok()
        pairOk()
        val racing = ServerManager(RaceOnSecondGet(repo) { repo.delete(added.id) }, vault, OkHttpClient()) { "x" }

        assertEquals(ServerError.NotFound, assertIs<ServerResult.Err>(racing.pair(added.id, "reg-1", "Pixel")).error)

        assertNull(vault.get(added.id))
        assertEquals(emptyList(), repo.agents(added.id))
    }

    @Test
    fun `an edit made during the pairing call is kept`() = runTest {
        val added = manager.add("Casa", webUrl(), null).ok()
        pairOk()
        val racing = ServerManager(
            RaceOnSecondGet(repo) { repo.update(repo.get(added.id)!!.copy(alias = "Casa (túnel)")) },
            vault,
            OkHttpClient(),
        ) { "x" }

        racing.pair(added.id, "reg-1", "Pixel").ok()

        assertEquals("Casa (túnel)", repo.get(added.id)!!.alias)
        assertEquals("dev1", repo.get(added.id)!!.pairing!!.deviceId)
    }

    // --- agents and removal -----------------------------------------------------------------

    @Test
    fun `refreshing agents replaces the cached list from me`() = runTest {
        val added = manager.add("Casa", webUrl(), null).ok()
        pairOk()
        manager.pair(added.id, "reg-1", "Pixel").ok()
        web.enqueue(
            MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body(
                """{"usuario":{"id":"marta","nombre":"Marta","rol":"usuario"},
                   "agentes":[{"id":"a","nombre":"A","descripcion":""},{"id":"b","nombre":"B","descripcion":""}]}""",
            ).build(),
        )

        manager.refreshAgents(added.id).ok()

        assertEquals(listOf("a", "b"), repo.agents(added.id).map { it.id })
    }

    @Test
    fun `removing a server deletes its local data and its token`() = runTest {
        val added = manager.add("Casa", webUrl(), null).ok()
        vault.put(added.id, "tok")

        manager.remove(added.id)

        assertNull(repo.get(added.id))
        assertNull(vault.get(added.id))
        assertTrue(added.id in repo.deletedWithLocalData)
    }
}

/** In-memory [ServerRepository] for the use-case tests. */
class FakeServerRepository : ServerRepository {
    private val servers = MutableStateFlow<List<Server>>(emptyList())
    private val agentsByServer = mutableMapOf<String, List<dev.inaki.core.api.Agent>>()
    private val lastEvents = mutableMapOf<String, Long>()
    val deletedWithLocalData = mutableListOf<String>()
    val accountDataCleared = mutableListOf<String>()

    override fun observe(): Flow<List<Server>> = servers
    override suspend fun all(): List<Server> = servers.value
    override suspend fun get(id: String): Server? = servers.value.firstOrNull { it.id == id }
    override suspend fun insert(server: Server) {
        servers.value = servers.value + server
    }
    override suspend fun update(server: Server) {
        servers.value = servers.value.map { if (it.id == server.id) server else it }
    }
    override suspend fun delete(id: String) {
        servers.value = servers.value.filterNot { it.id == id }
        agentsByServer.remove(id)
        lastEvents.remove(id)
        deletedWithLocalData += id
    }
    override suspend fun clearAccountData(serverId: String) {
        accountDataCleared += serverId
    }
    override suspend fun agents(serverId: String) = agentsByServer[serverId].orEmpty()
    override suspend fun replaceAgents(serverId: String, agents: List<dev.inaki.core.api.Agent>) {
        agentsByServer[serverId] = agents
    }
    override suspend fun lastEventId(serverId: String): Long? = lastEvents[serverId]
    override suspend fun setLastEventId(serverId: String, seq: Long?) {
        if (seq == null) lastEvents.remove(serverId) else lastEvents[serverId] = seq
    }
}

/** Runs [race] right before the second read, i.e. while a pairing call is on the wire. */
private class RaceOnSecondGet(
    private val inner: ServerRepository,
    private val race: suspend () -> Unit,
) : ServerRepository by inner {
    private var gets = 0
    override suspend fun get(id: String): Server? {
        if (++gets == 2) race()
        return inner.get(id)
    }
}

class FakeTokenVault : TokenVault {
    private val tokens = mutableMapOf<String, String>()
    override suspend fun get(serverId: String): String? = tokens[serverId]
    override suspend fun put(serverId: String, token: String) {
        tokens[serverId] = token
    }
    override suspend fun remove(serverId: String) {
        tokens.remove(serverId)
    }
}
