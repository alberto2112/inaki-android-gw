package dev.inaki.core.servers

import java.time.Duration
import java.util.concurrent.TimeUnit
import dev.inaki.core.api.SendResult
import dev.inaki.core.api.SendState
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.User
import dev.inaki.core.ephemeral.EphemeralEvent
import dev.inaki.core.ephemeral.EphemeralIds
import dev.inaki.core.ephemeral.EphemeralTurn
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.tls.Fingerprint
import dev.inaki.core.tls.TlsFixtures
import dev.inaki.core.tls.TlsFixtures.serve
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.QueueDispatcher
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlinx.coroutines.flow.first
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class ServerManagerTest {
    private val web = MockWebServer()
    private val repo = FakeServerRepository()
    private val vault = FakeTokenVault()
    private var nextId = 0
    private lateinit var manager: ServerManager

    private val client = TlsFixtures.baseClient()

    @Before
    fun setUp() {
        web.serve(TlsFixtures.caSigned)
        web.dispatcher = ProbeAnswering()
        web.start()
        manager = ServerManager(repo, vault, client) { "srv-${++nextId}" }
    }

    @After
    fun tearDown() {
        web.close()
    }

    private fun webUrl() = web.url("/").toString().removeSuffix("/")

    /** The TLS probe's `HEAD` is answered apart, so the queue only holds API answers. */
    private class ProbeAnswering : QueueDispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse =
            if (request.method == "HEAD") MockResponse.Builder().code(401).build() else super.dispatch(request)
    }

    private fun MockWebServer.takeApiRequest(): RecordedRequest {
        while (true) {
            val request = takeRequest(5, TimeUnit.SECONDS) ?: fail("No request came")
            if (request.method != "HEAD") return request
        }
    }

    private fun selfSignedServer(): MockWebServer = MockWebServer().apply {
        serve(TlsFixtures.selfSigned)
        dispatcher = ProbeAnswering()
        start()
    }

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
    fun `plain http is refused, so a token never travels in clear`() = runTest {
        assertEquals(
            ServerError.InvalidAddress,
            assertIs<ServerResult.Err>(manager.add("Pi", "http://192.168.x.x", 6498)).error,
        )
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

        val request = web.takeApiRequest()
        assertEquals("/v1/pair", request.url.encodedPath)
        val body = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
        assertEquals("reg-123", body["token_registro"]!!.jsonPrimitive.content)
        assertEquals("Pixel 8", body["nombre_dispositivo"]!!.jsonPrimitive.content)
        assertEquals(ServerPairing("dev1", User("marta", "Marta", "usuario"), certPin = null), paired.pairing)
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
        web.takeApiRequest()
        web.enqueue(
            MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
                .body("""{"usuario":{"id":"marta","nombre":"Marta","rol":"usuario"},"agentes":[]}""").build(),
        )

        manager.api(repo.get(added.id)!!)!!.me()

        assertEquals("Bearer device-tok", web.takeApiRequest().headers["Authorization"])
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
        val racing = ServerManager(RaceOnSecondGet(repo) { repo.delete(added.id) }, vault, client) { "x" }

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
            client,
        ) { "x" }

        racing.pair(added.id, "reg-1", "Pixel").ok()

        assertEquals("Casa (túnel)", repo.get(added.id)!!.alias)
        assertEquals("dev1", repo.get(added.id)!!.pairing!!.deviceId)
    }

    // --- self-signed servers (S15) -------------------------------------------------------

    private val selfPin = Fingerprint.of(TlsFixtures.selfSigned.certificate)

    private fun MockWebServer.pairOkHere() = enqueue(
        MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body(
            """{"token_dispositivo":"device-tok","device_id":"dev1",
               "usuario":{"id":"marta","nombre":"Marta","rol":"usuario"},"agentes":[]}""",
        ).build(),
    )

    @Test
    fun `a self-signed server pairs with the pin from the QR and its api stays pinned`() = runTest {
        selfSignedServer().use { self ->
            val added = manager.add("Pi", self.url("/").toString(), null).ok()
            self.pairOkHere()

            val paired = manager.pair(added.id, "inaki://pair?token=ABCD-EFGH&pin=${selfPin.pin}", "Pixel").ok()

            assertEquals(selfPin.pin, paired.pairing!!.certPin)
            val body = Json.parseToJsonElement(self.takeApiRequest().body!!.utf8()).jsonObject
            assertEquals("ABCD-EFGH", body["token_registro"]!!.jsonPrimitive.content)
            self.enqueue(
                MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
                    .body("""{"usuario":{"id":"marta","nombre":"Marta","rol":"usuario"},"agentes":[]}""").build(),
            )
            assertIs<ApiResult.Ok<*>>(manager.api(repo.get(added.id)!!)!!.me())
        }
    }

    @Test
    fun `a QR pin that does not match the server key refuses pairing before sending anything`() = runTest {
        selfSignedServer().use { self ->
            val added = manager.add("Pi", self.url("/").toString(), null).ok()
            val otherPin = Fingerprint.of(TlsFixtures.caSigned.certificate).pin

            val error = assertIs<ServerResult.Err>(manager.pair(added.id, "inaki://pair?token=ABCD-EFGH&pin=$otherPin", "Pixel")).error

            assertEquals(ServerError.CertificateMismatch, error)
            assertEquals(0, self.requestCount)
            assertNull(vault.get(added.id))
        }
    }

    @Test
    fun `a pasted token for a self-signed server waits for the fingerprint to be confirmed`() = runTest {
        selfSignedServer().use { self ->
            val added = manager.add("Pi", self.url("/").toString(), null).ok()

            val asked = assertIs<ServerError.ConfirmFingerprint>(
                assertIs<ServerResult.Err>(manager.pair(added.id, "ABCD-EFGH", "Pixel")).error,
            )
            assertEquals(selfPin, asked.fingerprint)
            assertEquals(0, self.requestCount)

            self.pairOkHere()
            val paired = manager.pair(added.id, "ABCD-EFGH", "Pixel", confirmed = asked.fingerprint).ok()
            assertEquals(selfPin.pin, paired.pairing!!.certPin)
        }
    }

    @Test
    fun `a confirmed fingerprint that is not the server's is refused`() = runTest {
        selfSignedServer().use { self ->
            val added = manager.add("Pi", self.url("/").toString(), null).ok()
            val other = Fingerprint.of(TlsFixtures.caSigned.certificate)

            val error = assertIs<ServerResult.Err>(manager.pair(added.id, "ABCD-EFGH", "Pixel", confirmed = other)).error

            assertEquals(ServerError.CertificateMismatch, error)
            assertEquals(0, self.requestCount)
        }
    }

    @Test
    fun `a CA-valid server ignores a QR pin, as behind a tunnel`() = runTest {
        val added = manager.add("Casa", webUrl(), null).ok()
        pairOk()

        val paired = manager.pair(added.id, "inaki://pair?token=ABCD-EFGH&pin=${selfPin.pin}", "Pixel").ok()

        assertNull(paired.pairing!!.certPin)
        val body = Json.parseToJsonElement(web.takeApiRequest().body!!.utf8()).jsonObject
        assertEquals("ABCD-EFGH", body["token_registro"]!!.jsonPrimitive.content)
    }

    @Test
    fun `the registration token is never replayed to plain http by a redirect`() = runTest {
        MockWebServer().use { plain ->
            plain.start()
            val added = manager.add("Casa", webUrl(), null).ok()
            web.enqueue(MockResponse.Builder().code(308).addHeader("Location", plain.url("/v1/pair")).build())

            assertIs<ServerResult.Err>(manager.pair(added.id, "ABCD-EFGH", "Pixel"))

            assertEquals(0, plain.requestCount)
            assertNull(vault.get(added.id))
        }
    }

    @Test
    fun `editing a pinned server keeps its pin`() = runTest {
        selfSignedServer().use { self ->
            val added = manager.add("Pi", self.url("/").toString(), null).ok()
            self.pairOkHere()
            manager.pair(added.id, "inaki://pair?token=ABCD-EFGH&pin=${selfPin.pin}", "Pixel").ok()

            manager.edit(added.id, "Pi (nueva IP)", "https://10.0.0.7", 6498).ok()

            assertEquals(selfPin.pin, repo.get(added.id)!!.pairing!!.certPin)
        }
    }

    @Test
    fun `a corrupt stored pin trusts nothing, not even a CA-valid server`() = runTest {
        val added = manager.add("Casa", webUrl(), null).ok()
        val corrupt = added.copy(pairing = ServerPairing("dev1", User("marta", "Marta", "usuario"), "not-a-pin!!"))
        repo.update(corrupt)
        vault.put(added.id, "device-tok")

        val failed = assertIs<ApiResult.NetworkError>(manager.api(corrupt)!!.me())
        assertEquals(0, web.requestCount)
        assertTrue(dev.inaki.core.tls.Tls.isKeyMismatch(failed.cause))
    }

    @Test
    fun `a broken QR is refused without a request`() = runTest {
        val added = manager.add("Casa", webUrl(), null).ok()

        val error = assertIs<ServerResult.Err>(manager.pair(added.id, "inaki://pair?token=ABCD-EFGH&pin=short", "Pixel")).error

        assertEquals(ServerError.InvalidCode, error)
        assertEquals(0, web.requestCount)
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
    fun `the server version is what me last said at this address, unknown on a server that sends none`() = runTest {
        val added = manager.add("Casa", webUrl(), null).ok()
        pairOk()
        manager.pair(added.id, "reg-1", "Pixel").ok()
        val server = repo.get(added.id)!!
        fun me(extra: String) = web.enqueue(
            MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
                .body("""{"usuario":{"id":"marta","nombre":"Marta","rol":"usuario"},"agentes":[]$extra}""").build(),
        )

        me(""","version":"3.2.2"""")
        manager.refreshAgents(added.id).ok()
        assertEquals("3.2.2", manager.versions().first()(server))
        assertNull(manager.versions().first()(server.copy(url = "https://elsewhere")))

        me("")
        manager.refreshAgents(added.id).ok()
        assertNull(manager.versions().first()(server))
    }

    @Test
    fun `what a server can do is known once it says it, at this address`() = runTest {
        val added = manager.add("Casa", webUrl(), null).ok()
        pairOk()
        manager.pair(added.id, "reg-1", "Pixel").ok()
        val server = repo.get(added.id)!!
        assertEquals(false, manager.having("device_removal").first()(server))

        web.enqueue(
            MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
                .body("""{"usuario":{"id":"marta","nombre":"Marta","rol":"usuario"},"agentes":[],"capacidades":["device_removal"]}""").build(),
        )
        manager.refreshAgents(added.id).ok()

        assertEquals(true, manager.having("device_removal").first()(server))
        assertEquals(false, manager.having("other").first()(server))
        assertEquals(false, manager.having("device_removal").first()(server.copy(url = "https://elsewhere")))
    }

    // --- avatars follow the version me() announces (agent-avatar S9) ------------------------

    private val avatarRoot = java.nio.file.Files.createTempDirectory("avatars").toFile().apply { deleteOnExit() }

    private fun meWith(vararg agents: Pair<String, String?>) = web.enqueue(
        MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body(
            """{"usuario":{"id":"marta","nombre":"Marta","rol":"usuario"},"agentes":[""" +
                agents.joinToString(",") { (id, v) -> """{"id":"$id","nombre":"$id","avatar":${v?.let { "\"$it\"" }}}""" } + "]}",
        ).build(),
    )

    private fun avatarBody(version: String, body: String = "WEBP") = web.enqueue(
        MockResponse.Builder().code(200).addHeader("ETag", "\"$version\"").body(body).build(),
    )

    private suspend fun pairedWithAvatars(): Pair<String, AgentAvatarStore> {
        val store = AgentAvatarStore(avatarRoot)
        val withAvatars = ServerManager(repo, vault, client, store) { "srv-${++nextId}" }
        manager = withAvatars
        val added = manager.add("Casa", webUrl(), null).ok()
        pairOk()
        manager.pair(added.id, "reg-1", "Pixel").ok()
        return added.id to store
    }

    @Test
    fun `refresh downloads a new avatar version, skips a same one and deletes it when none`() = runTest {
        val (id, store) = pairedWithAvatars()
        val key = dev.inaki.core.devicetools.AgentKey(id, "a")

        meWith("a" to "aaaaaaaaaaaa"); avatarBody("aaaaaaaaaaaa", "ONE")
        manager.refreshAgents(id).ok()
        assertEquals("aaaaaaaaaaaa", store.version(key))
        assertEquals("ONE", store.file(key)!!.readText())

        val before = web.requestCount
        meWith("a" to "aaaaaaaaaaaa")
        manager.refreshAgents(id).ok()
        assertEquals(before + 1, web.requestCount) // only me(): no download

        meWith("a" to "bbbbbbbbbbbb"); avatarBody("bbbbbbbbbbbb", "TWO")
        manager.refreshAgents(id).ok()
        assertEquals("TWO", store.file(key)!!.readText())
        assertEquals(1, store.file(key)!!.parentFile.listFiles()!!.size)

        meWith("a" to null)
        manager.refreshAgents(id).ok()
        assertNull(store.file(key))
        assertEquals(emptyList(), store.file(key)?.parentFile?.list()?.toList().orEmpty())
    }

    @Test
    fun `a failed download keeps the old file and does not fail the refresh`() = runTest {
        val (id, store) = pairedWithAvatars()
        val key = dev.inaki.core.devicetools.AgentKey(id, "a")
        meWith("a" to "aaaaaaaaaaaa"); avatarBody("aaaaaaaaaaaa", "ONE")
        manager.refreshAgents(id).ok()

        meWith("a" to "bbbbbbbbbbbb")
        web.enqueue(MockResponse.Builder().code(500).body("""{"error":"interno","detalle":"x"}""").build())
        assertEquals(1, manager.refreshAgents(id).ok().size)

        assertEquals("aaaaaaaaaaaa", store.version(key))
        assertEquals("ONE", store.file(key)!!.readText())
    }

    @Test
    fun `agents that left me lose their avatar and removing the server drops them all`() = runTest {
        val (id, store) = pairedWithAvatars()
        meWith("a" to "aaaaaaaaaaaa", "b" to "bbbbbbbbbbbb"); avatarBody("aaaaaaaaaaaa"); avatarBody("bbbbbbbbbbbb")
        manager.refreshAgents(id).ok()
        assertEquals(2, store.files.value.size)

        meWith("a" to "aaaaaaaaaaaa")
        manager.refreshAgents(id).ok()
        assertEquals(setOf("a"), store.files.value.keys.map { it.agentId }.toSet())

        web.enqueue(MockResponse.Builder().code(204).build())
        manager.remove(id)
        assertTrue(store.files.value.isEmpty())
    }

    @Test
    fun `changing the avatar uploads the bytes, then re-syncs so the new version lands in the store`() = runTest {
        val (id, store) = pairedWithAvatars()
        val key = dev.inaki.core.devicetools.AgentKey(id, "a")
        web.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body("""{"avatar":"cccccccccccc"}""").build())
        meWith("a" to "cccccccccccc"); avatarBody("cccccccccccc", "NEW")

        manager.changeAgentAvatar(id, "a", byteArrayOf(1, 2, 3)).ok()

        val put = generateSequence { web.takeApiRequest() }.take(web.requestCount).first { it.method == "PUT" }
        assertEquals("/v1/agents/a/avatar", put.url.encodedPath)
        assertEquals(listOf<Byte>(1, 2, 3), put.body!!.toByteArray().toList())
        assertEquals("image/jpeg", put.headers["Content-Type"])
        assertEquals("NEW", store.file(key)!!.readText())
    }

    @Test
    fun `removing the avatar calls delete, then re-syncs and the file goes`() = runTest {
        val (id, store) = pairedWithAvatars()
        val key = dev.inaki.core.devicetools.AgentKey(id, "a")
        meWith("a" to "aaaaaaaaaaaa"); avatarBody("aaaaaaaaaaaa")
        manager.refreshAgents(id).ok()
        web.enqueue(MockResponse.Builder().code(204).build())
        meWith("a" to null)

        manager.changeAgentAvatar(id, "a", null).ok()

        assertNull(store.file(key))
        val methods = generateSequence { web.takeRequest() }.take(web.requestCount).map { it.method }.toList()
        assertTrue("DELETE" in methods, methods.toString())
    }

    @Test
    fun `a refused avatar change comes back as the server's error and leaves the store alone`() = runTest {
        val (id, store) = pairedWithAvatars()
        val key = dev.inaki.core.devicetools.AgentKey(id, "a")
        meWith("a" to "aaaaaaaaaaaa"); avatarBody("aaaaaaaaaaaa", "ONE")
        manager.refreshAgents(id).ok()
        web.enqueue(MockResponse.Builder().code(403).addHeader("Content-Type", "application/json").body("""{"error":"solo_operadores","detalle":"x"}""").build())

        val err = assertIs<ServerResult.Err>(manager.changeAgentAvatar(id, "a", byteArrayOf(1)))

        val http = assertIs<ApiResult.HttpError>(assertIs<ServerError.Api>(err.error).cause)
        assertEquals(dev.inaki.core.api.AvatarProblem.NOT_OPERATOR, dev.inaki.core.api.AvatarProblem.of(http))
        assertEquals("ONE", store.file(key)!!.readText())
    }

    @Test
    fun `a refresh keeps the stored role of the same user current, and ignores a different user`() = runTest {
        val (id, _) = pairedWithAvatars()
        assertEquals("usuario", repo.get(id)!!.pairing!!.user.role)

        web.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
            .body("""{"usuario":{"id":"marta","nombre":"Marta","rol":"operator"},"agentes":[]}""").build())
        manager.refreshAgents(id).ok()
        assertEquals("operator", repo.get(id)!!.pairing!!.user.role)

        web.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
            .body("""{"usuario":{"id":"otro","nombre":"Otro","rol":"usuario"},"agentes":[]}""").build())
        manager.refreshAgents(id).ok()
        assertEquals("marta", repo.get(id)!!.pairing!!.user.id)
    }

    // --- every connection goes through the server's own client (W2) --------------------

    private fun MockWebServer.streamHere() = enqueue(
        MockResponse.Builder().code(200).addHeader("Content-Type", "text/event-stream")
            .body("event: turn.started\ndata: {\"session_id\":\"s1\"}\n\n").build(),
    )

    @Test
    fun `the event stream of a pinned server reaches it with the device token`() = runTest {
        selfSignedServer().use { self ->
            val added = manager.add("Pi", self.url("/").toString(), null).ok()
            self.pairOkHere()
            val paired = manager.pair(added.id, "inaki://pair?token=ABCD-EFGH&pin=${selfPin.pin}", "Pixel").ok()
            self.takeApiRequest()
            self.streamHere()

            val updates = manager.events(paired)!!.updates(null).take(2).toList()

            assertEquals(StreamUpdate.Connected, updates[0])
            assertEquals(ServerEvent.TurnStarted("s1"), assertIs<StreamUpdate.Event>(updates[1]).event)
            val request = self.takeApiRequest()
            assertEquals("/v1/events", request.url.encodedPath)
            assertEquals("Bearer device-tok", request.headers["Authorization"])
        }
    }

    @Test
    fun `the event stream and ephemeral turns of a server with a corrupt pin reach nothing`() = runTest {
        val added = manager.add("Casa", webUrl(), null).ok()
        val corrupt = added.copy(pairing = ServerPairing("dev1", User("marta", "Marta", "usuario"), "not-a-pin!!"))
        repo.update(corrupt)
        vault.put(added.id, "device-tok")

        val dropped = assertIs<StreamUpdate.Disconnected>(manager.events(corrupt)!!.updates(null).first())
        val failed = assertIs<ApiResult.NetworkError>(dropped.reason)
        assertTrue(dev.inaki.core.tls.Tls.isKeyMismatch(failed.cause))
        val turn = EphemeralTurn("inaki", EphemeralIds.newId(), emptyList(), null, "hola")
        val outcome = manager.ephemeral(corrupt)!!.send(turn).toList().last()
        val error = when (outcome) {
            is EphemeralEvent.Rejected -> outcome.error
            is EphemeralEvent.Interrupted -> outcome.error
            else -> null
        }
        assertTrue(dev.inaki.core.tls.Tls.isKeyMismatch(assertIs<ApiResult.NetworkError>(error).cause))
        assertEquals(0, web.requestCount)
    }

    @Test
    fun `an unpaired server has no event stream, no ephemeral turns and no command client`() = runTest {
        val added = manager.add("Casa", webUrl(), null).ok()

        assertNull(manager.events(added))
        assertNull(manager.ephemeral(added))
        assertNull(manager.commands(added))
    }

    @Test
    fun `slow commands go to a pinned server with the device token and wait minutes for the answer`() = runTest {
        selfSignedServer().use { self ->
            val added = manager.add("Pi", self.url("/").toString(), null).ok()
            self.pairOkHere()
            val paired = manager.pair(added.id, "inaki://pair?token=ABCD-EFGH&pin=${selfPin.pin}", "Pixel").ok()
            self.takeApiRequest()
            self.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body("""{"estado":"comando"}""").build())

            val sent = manager.commands(paired)!!.sendText("s1", "/backup export")

            assertEquals(SendState.COMMAND, assertIs<ApiResult.Ok<SendResult>>(sent).value.state)
            assertEquals("Bearer device-tok", self.takeApiRequest().headers["Authorization"])
            assertEquals(Duration.ofMinutes(3).toMillis().toInt(), manager.commandClient(paired).readTimeoutMillis)
        }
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

    private suspend fun paired(): Server {
        val added = manager.add("Casa", webUrl(), null).ok()
        pairOk()
        return manager.pair(added.id, "reg-1", "Pixel").ok()
    }

    @Test
    fun `removing a server unlinks this device there`() = runTest {
        val server = paired()
        val token = vault.get(server.id)
        web.takeApiRequest()
        web.enqueue(MockResponse.Builder().code(204).build())

        manager.remove(server.id)

        val request = web.takeApiRequest()
        assertEquals("DELETE" to "/v1/devices/${server.pairing!!.deviceId}", request.method to request.url.encodedPath)
        assertEquals("Bearer $token", request.headers["Authorization"])
        assertNull(repo.get(server.id))
        assertNull(vault.get(server.id))
    }

    private fun pairOkAs(device: String, user: String = "marta") = web.enqueue(
        MockResponse.Builder().addHeader("Content-Type", "application/json").body(
            """{"token_dispositivo":"tok-$device","device_id":"$device","usuario":{"id":"$user","nombre":"$user","rol":"operador"},"agentes":[]}""",
        ).build(),
    )

    @Test
    fun `pairing again unlinks the device this app was before, as the user it was`() = runTest {
        val added = manager.add("Casa", webUrl(), null).ok()
        pairOkAs("first", "marta")
        manager.pair(added.id, "reg-1", "Pixel").ok()
        pairOkAs("second", "luis")
        web.enqueue(MockResponse.Builder().code(204).build())

        val again = manager.pair(added.id, "reg-2", "Pixel").ok()

        val requests = List(3) { web.takeApiRequest() }
        assertEquals(listOf("/v1/pair", "/v1/pair", "/v1/devices/first"), requests.map { it.url.encodedPath })
        assertEquals("DELETE" to "Bearer tok-first", requests.last().let { it.method to it.headers["Authorization"] })
        assertEquals("second" to "luis", again.pairing!!.let { it.deviceId to it.user.id })
        assertEquals("tok-second", vault.get(added.id))
    }

    @Test
    fun `pairing again works though the previous device cannot be unlinked`() = runTest {
        val added = manager.add("Casa", webUrl(), null).ok()
        pairOkAs("first")
        manager.pair(added.id, "reg-1", "Pixel").ok()
        pairOkAs("second")
        // Revoked before: it is the usual reason to pair again.
        web.enqueue(MockResponse.Builder().code(401).build())

        assertEquals("second", manager.pair(added.id, "reg-2", "Pixel").ok().pairing!!.deviceId)
        assertEquals("tok-second", vault.get(added.id))
    }

    @Test
    fun `a refused token leaves the device this app was linked`() = runTest {
        val added = manager.add("Casa", webUrl(), null).ok()
        pairOkAs("first")
        manager.pair(added.id, "reg-1", "Pixel").ok()
        web.enqueue(MockResponse.Builder().code(401).build())

        assertIs<ServerResult.Err>(manager.pair(added.id, "reg-2", "Pixel"))

        assertEquals("first", repo.get(added.id)!!.pairing!!.deviceId)
        assertEquals("tok-first", vault.get(added.id))
        assertEquals(listOf("/v1/pair", "/v1/pair"), List(2) { web.takeApiRequest().url.encodedPath })
    }

    @Test
    fun `a server that cannot be told is removed all the same`() = runTest {
        val old = paired()
        web.enqueue(MockResponse.Builder().code(405).build())
        manager.remove(old.id)
        assertNull(repo.get(old.id))

        val unreachable = paired()
        web.close()
        manager.remove(unreachable.id)
        assertNull(repo.get(unreachable.id))
        assertNull(vault.get(unreachable.id))
        assertEquals(Duration.ofSeconds(5).toMillis().toInt(), manager.farewellClient(unreachable).callTimeoutMillis)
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
