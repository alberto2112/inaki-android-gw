package dev.inaki.app.ui.chat

import kotlin.test.assertNull
import dev.inaki.core.servers.CachedSession
import dev.inaki.core.servers.ServerError
import dev.inaki.core.servers.ServerResult
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.data.db.InakiDatabase
import dev.inaki.app.data.db.RoomOutbox
import dev.inaki.app.data.db.RoomServerRepository
import dev.inaki.app.data.db.RoomSessionStore
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Session
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.servers.LiveUpdate
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.TokenVault
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertIs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LiveChatSourceTest {
    private lateinit var db: InakiDatabase
    private lateinit var repo: RoomServerRepository
    private lateinit var store: RoomSessionStore
    private val updates = MutableSharedFlow<LiveUpdate>(extraBufferCapacity = 16)

    private object NoTokens : TokenVault {
        override suspend fun get(serverId: String): String? = null
        override suspend fun put(serverId: String, token: String) = Unit
        override suspend fun remove(serverId: String) = Unit
    }

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), InakiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = RoomServerRepository(db)
        store = RoomSessionStore(db)
    }

    @After
    fun tearDown() = db.close()

    private val vault = dev.inaki.app.data.outbox.AttachmentVault(java.io.File(ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir, "vault"))
    private val outbox by lazy { RoomOutbox(db, vault) }
    private val messages by lazy { dev.inaki.app.data.db.RoomMessageCache(db, confirm = outbox::confirm, delivered = outbox::delivered) }
    private var manager: ServerManager? = null
    private val sender by lazy {
        val manager = manager ?: ServerManager(repo, NoTokens, OkHttpClient()) { "x" }
        val sync = dev.inaki.core.servers.SessionSync(messages) { repo.get(it)?.let(manager::api) }
        dev.inaki.app.data.outbox.outboxSender(repo, manager, outbox, messages, sync)
    }

    /** A paired server that answers what the test puts in [canned]. */
    private suspend fun pairedWithCanned() {
        val pairing = dev.inaki.core.servers.ServerPairing("dev1", dev.inaki.core.api.User("marta", "Marta", "usuario"))
        repo.insert(Server("srv-1", "Casa", "https://a", null, pairing))
        val tokens = object : TokenVault by NoTokens {
            override suspend fun get(serverId: String) = "tok"
        }
        manager = ServerManager(repo, tokens, canned.client) { "x" }
        api = canned.api
    }

    private fun source(
        sender: dev.inaki.core.outbox.OutboxSender = this.sender,
        scope: kotlinx.coroutines.CoroutineScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
    ) = LiveChatSource(
        serverId = "srv-1",
        sessionId = "s1",
        servers = repo,
        manager = ServerManager(repo, NoTokens, OkHttpClient()) { "x" },
        cached = store.observe(),
        updates = updates,
        outbox = RoomOutbox(db, dev.inaki.app.data.outbox.AttachmentVault(java.io.File(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir, "vault"))),
        copy = messages,
        sync = dev.inaki.core.servers.SessionSync(messages) { api },
        scheduleOutbox = { scheduled++ },
        renameSession = { serverId, sessionId, title -> renamed += Triple(serverId, sessionId, title); renameAnswer },
        setUnread = { serverId, sessionId, unread -> unreadSent += Triple(serverId, sessionId, unread); unreadAnswer },
        pendingUnreads = pendingUnreads,
        sender = sender,
        editor = dev.inaki.core.outbox.QueueEditor(outbox, sender, messages, scope, { scheduled++ }) { _, session, ids ->
            canned.api.withdraw(session, ids)
        },
        clock = { 5 },
    )

    private val renamed = mutableListOf<Triple<String, String, String>>()
    private val unreadSent = mutableListOf<Triple<String, String, Boolean>>()
    private val pendingUnreads = kotlinx.coroutines.flow.MutableStateFlow<List<dev.inaki.core.servers.PendingUnread>>(emptyList())
    private var unreadAnswer: ServerResult<Unit> = ServerResult.Ok(Unit)
    private var renameAnswer: ServerResult<CachedSession> = ServerResult.Err(ServerError.NotPaired)

    @Test
    fun `renaming goes to its own session and gives back the session the server kept`() = runTest {
        val kept = Session("s1", "inaki", Session.KIND_PERSISTENT, "Viaje", "2026-12-01T00:00:00+00:00", "2026-12-01T00:00:00+00:00")
        renameAnswer = ServerResult.Ok(CachedSession("srv-1", kept))

        assertEquals(kept, source().rename("Viaje"))
        assertEquals(listOf(Triple("srv-1", "s1", "Viaje")), renamed)

        renameAnswer = ServerResult.Err(ServerError.NotPaired)
        assertNull(source().rename("Otro"))
    }

    private var scheduled = 0
    private var api: dev.inaki.core.api.InakiApi? = null
    private val canned = CannedServer()

    /** S10: a message queued from the chat is kept encrypted and its sending is scheduled. */
    @Test
    fun `queueing keeps the message and schedules sending`() = runTest {
        repo.insert(Server("srv-1", "Casa", "https://a", null, null))

        source().queue("sin red")

        assertEquals(listOf("sin red"), RoomOutbox(db, dev.inaki.app.data.outbox.AttachmentVault(java.io.File(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir, "vault"))).waiting().map { it.text })
        assertEquals(listOf("sin red"), source().queued.first().map { it.text })
        assertEquals(1, scheduled)
    }

    @Test
    fun `only the events of its own server reach the chat`() = runTest {
        val seen = mutableListOf<ServerEvent>()
        backgroundScope.launch { source().events.toList(seen) }
        runCurrent()

        updates.emit(LiveUpdate("srv-2", StreamUpdate.Event(ServerEvent.TurnStarted("s1"))))
        updates.emit(LiveUpdate("srv-1", StreamUpdate.Connected))
        updates.emit(LiveUpdate("srv-1", StreamUpdate.Event(ServerEvent.TurnStarted("s1"))))
        runCurrent()

        assertEquals(listOf<ServerEvent>(ServerEvent.TurnStarted("s1")), seen)
    }

    /** Offline history S5: only its own server's (re)connects tell the chat to catch up. */
    @Test
    fun `only its own server's connects reach the chat as reconnects`() = runTest {
        var reconnects = 0
        backgroundScope.launch { source().reconnected.collect { reconnects++ } }
        runCurrent()

        updates.emit(LiveUpdate("srv-2", StreamUpdate.Connected))
        updates.emit(LiveUpdate("srv-1", StreamUpdate.Event(ServerEvent.TurnStarted("s1"))))
        updates.emit(LiveUpdate("srv-1", StreamUpdate.Connected))
        runCurrent()

        assertEquals(1, reconnects)
    }

    /** Offline history S4: the source reads its session's copy, not another's. */
    @Test
    fun `it reads its own session's copy`() = runTest {
        repo.insert(Server("srv-1", "Casa", "https://a", null, null))
        val hola = dev.inaki.core.api.Message(3, "user", "hola")

        dev.inaki.app.data.db.RoomMessageCache(db).keep("srv-1", "s1", listOf(hola))
        dev.inaki.app.data.db.RoomMessageCache(db).keep("srv-1", "otra", listOf(hola.copy(content = "ajena")))

        assertEquals(listOf(hola), source().messages.first().messages)
    }

    private val meNew = 200 to """{"usuario":{"id":"marta","nombre":"Marta","rol":"usuario"},"agentes":[],"capacidades":["client_message_id"]}"""
    private val meOld = 200 to """{"usuario":{"id":"marta","nombre":"Marta","rol":"usuario"},"agentes":[]}"""

    /** chat-sync S6: leaving right after sending finds the message on the device, even before its event arrives. */
    @Test
    fun `a sent message is in the copy as soon as the server has it`() = runTest {
        pairedWithCanned()
        canned.answers += meNew
        canned.answers += 202 to """{"estado":"iniciado","mensaje_id":9,"client_message_id":"c-1"}"""

        assertIs<ApiResult.Ok<*>>(source().send("hola", clientMessageId = "c-1"))

        assertEquals(listOf("""{"texto":"hola","client_message_id":"c-1"}"""), canned.posted())
        assertEquals(listOf<Triple<Long?, String, String?>>(Triple(9, "hola", "c-1")), source().messages.first().messages.map { Triple(it.id, it.content, it.clientMessageId) })
        assertEquals(emptyList(), source().queued.first())
        assertEquals(1, scheduled)
    }

    /** chat-sync S6, S8: the network was cut after the server took it. Coming back receives first, so it is not sent again. */
    @Test
    fun `a message whose answer was lost is confirmed by the server's copy, not sent again`() = runTest {
        pairedWithCanned()
        canned.answers += meNew
        val source = source()

        assertIs<ApiResult.NetworkError>(source.send("hola", clientMessageId = "c-1"))
        assertEquals(listOf("hola"), source.queued.first().map { it.text })
        assertEquals(emptyList(), source.messages.first().messages)

        canned.answers += 200 to """{"mensajes":[{"id":9,"role":"user","content":"hola","client_message_id":"c-1"}],"siguiente":null}"""
        assertEquals(dev.inaki.core.outbox.OutboxSender.Outcome.DONE, sender.drain("srv-1"))

        assertEquals(1, canned.posted().size)
        assertEquals(emptyList(), source.queued.first())
        assertEquals(listOf("hola"), source.messages.first().messages.map { it.content })
    }

    /** chat-sync S1: the server was restored from a backup and its numbers went back; what it says now shows. */
    @Test
    fun `a restored server's messages replace the copy`() = runTest {
        pairedWithCanned()
        fun row(id: Int, text: String, day: Int) = """{"id":$id,"role":"assistant","content":"$text","timestamp":"2026-12-0${day}T10:00:00Z"}"""
        canned.answers += 200 to """{"mensajes":[${row(3, "c", 3)},${row(2, "b", 2)},${row(1, "a", 1)}],"siguiente":null}"""
        source().catchUp()

        canned.answers += 200 to """{"mensajes":[],"siguiente":null}"""
        canned.answers += 200 to """{"mensajes":[${row(2, "nuevo", 9)},${row(1, "a", 1)}],"siguiente":null}"""
        source().catchUp()

        assertEquals(listOf("a", "nuevo"), source().messages.first().messages.map { it.content })
    }

    /** chat-sync S9: an old server refuses the field with a 422, so it does not get it. */
    @Test
    fun `an old server is not sent the client id`() = runTest {
        pairedWithCanned()
        canned.answers += meOld
        canned.answers += 202 to """{"estado":"iniciado"}"""
        canned.answers += 202 to """{"estado":"encolado"}"""

        source().send("uno", clientMessageId = "c-1")
        source().send("dos", clientMessageId = "c-2")

        assertEquals(listOf("""{"texto":"uno"}""", """{"texto":"dos"}"""), canned.posted())
        assertEquals(listOf("GET /v1/me", "POST /v1/sessions/s1/messages", "POST /v1/sessions/s1/messages"), canned.asked(), "what it can do is asked once")
        assertEquals(emptyList(), outbox.waiting())
    }

    private val meQueue = 200 to """{"usuario":{"id":"marta","nombre":"Marta","rol":"usuario"},"agentes":[],"capacidades":["client_message_id","message_queue"]}"""

    /** message-queue: A and B wait for the agent; A is taken back, corrected and sent again before B. */
    @Test
    fun `editing a queued message sends the new text in its place`() = runTest {
        pairedWithCanned()
        canned.answers += meQueue
        canned.answers += 202 to """{"estado":"encolado","mensaje_id":9,"client_message_id":"c-1"}"""
        canned.answers += 202 to """{"estado":"encolado","mensaje_id":10,"client_message_id":"c-2"}"""
        val source = source(scope = backgroundScope)
        source.send("uno", clientMessageId = "c-1")
        source.send("dos", clientMessageId = "c-2")
        assertEquals(listOf("uno" to true, "dos" to true), source.queued.first().map { it.text to it.onServer })
        assertEquals(listOf<String?>("encolado", "encolado"), source.messages.first().messages.map { it.delivery })

        canned.answers += 200 to """{"retirados":["c-1","c-2"]}"""
        assertEquals(dev.inaki.core.outbox.QueueEditor.Edit.Open("uno"), source.beginEdit("c-1"))
        assertEquals(listOf("uno" to false, "dos" to false), source.queued.first().map { it.text to it.onServer })
        assertEquals(emptyList(), source.messages.first().messages)

        canned.answers += 200 to """{"mensajes":[],"siguiente":null}"""
        canned.answers += 200 to """{"retirados":["c-1"]}"""
        canned.answers += 202 to """{"estado":"encolado","mensaje_id":11}"""
        canned.answers += 202 to """{"estado":"encolado","mensaje_id":12}"""
        assertEquals(true, source.saveEdit("c-1", "uno bien"))
        val there = source.messages.first { it.messages.size == 2 }.messages

        assertEquals(listOf<Pair<Long?, String>>(11L to "uno bien", 12L to "dos"), there.map { it.id to it.content })
        assertEquals("""{"client_message_ids":["c-1"]}""", canned.posted()[3], "the original is not on the server when it goes")
        assertEquals("c-2", there.last().clientMessageId)
    }

    /** message-queue: an older server never says when the agent reads a message, so nothing waits for that. */
    @Test
    fun `a server without the queue leaves nothing waiting`() = runTest {
        pairedWithCanned()
        canned.answers += meNew
        canned.answers += 202 to """{"estado":"encolado","mensaje_id":9,"client_message_id":"c-1"}"""

        source().send("uno", clientMessageId = "c-1")

        assertEquals(emptyList(), source().queued.first())
        assertEquals(listOf<String?>(null), source().messages.first().messages.map { it.delivery })
    }

    /** chat-sync S7: on its way it shows as a sent bubble, not as waiting; another screen sees it waiting. */
    @Test
    fun `a message on its way does not show as waiting where it was written`() = runTest {
        pairedWithCanned()
        val source = source()
        outbox.add("srv-1", "s1", "antes", 1)

        val seen = mutableListOf<List<String>>()
        backgroundScope.launch { source.queued.collect { rows -> seen += rows.map { it.text } } }
        canned.answers += meNew
        canned.answers += 202 to """{"estado":"iniciado","mensaje_id":8}"""
        canned.answers += 422 to """{"error":"solicitud_invalida","detalle":"x"}"""
        assertIs<ApiResult.HttpError>(source.send("hola", clientMessageId = "c-1"))
        runCurrent()

        assertEquals(true, seen.none { "hola" in it }, seen.toString())
        assertEquals(emptyList(), outbox.waiting())
    }

    /** chat-sync S7: back in the chat while the message is on its way, it does not claim to wait for the network. */
    @Test
    fun `a message on its way shows as being sent to whoever opens the chat`() = runTest {
        repo.insert(Server("srv-1", "Casa", "https://a", null, null))
        val gate = kotlinx.coroutines.CompletableDeferred<ApiResult<dev.inaki.core.api.SendResult>>()
        val slow = dev.inaki.core.outbox.OutboxSender(outbox) { gate.await() }
        val send = launch { source(slow).send("hola", clientMessageId = "c-1") }
        slow.sending.first { it.isNotEmpty() }

        assertEquals(listOf("hola" to true), source(slow).queued.first().map { it.text to it.sending })
        gate.complete(ApiResult.NetworkError(java.io.IOException("cut")))
        send.join()

        assertEquals(listOf("hola" to false), source(slow).queued.first().map { it.text to it.sending })
    }

    /** chat-sync S1: what the running turn wrote is on the device, so coming back mid-turn shows it at once. */
    @Test
    fun `leaving and coming back during a turn finds the message and its tools on the device`() = runTest {
        repo.insert(Server("srv-1", "Casa", "https://a", null, null))
        api = canned.api
        val turn = """{"id":5,"role":"assistant","content":"","tool_calls":[{"id":"c"}]},{"id":4,"role":"user","content":"busca"}"""
        canned.answers += 200 to """{"mensajes":[$turn,{"id":3,"role":"assistant","content":"hola"}],"siguiente":null}"""
        canned.answers += 200 to """{"mensajes":[$turn,{"id":3,"role":"assistant","content":"hola"}],"siguiente":null}"""

        assertIs<ApiResult.Ok<*>>(source().catchUp())
        val back = source()

        assertEquals(listOf<Long?>(3, 4, 5), back.messages.first().messages.map { it.id })
        assertIs<ApiResult.Ok<*>>(back.catchUp())
        assertEquals(listOf(null, "2"), canned.requests.map { it.url.queryParameter("after") })
    }

    @Test
    fun `it reads the cached session and the server's last event`() = runTest {
        repo.insert(Server("srv-1", "Casa", "https://a", null, null))
        repo.setLastEventId("srv-1", 42)
        val session = Session("s1", "inaki", Session.KIND_PERSISTENT, "T", "a", "a", unread = 2)
        store.upsert("srv-1", session)

        assertEquals(session, source().session())
        assertEquals(42L, source().lastSeq())
    }

    @Test
    fun `an unpaired or removed server answers that there is no device token, sending nothing`() = runTest {
        repo.insert(Server("srv-1", "Casa", "https://a", null, null))

        val error = assertIs<ApiResult.HttpError>(source().send("hola", clientMessageId = "c-1"))
        assertEquals(ApiResult.NOT_AUTHENTICATED, error.error)
        val note = dev.inaki.core.api.Upload("voz.m4a", "audio/mp4", ByteArray(1).toRequestBody())
        assertIs<ApiResult.HttpError>(source().send("", voice = note, clientMessageId = "c-2"))
        repo.delete("srv-1")
        assertIs<ApiResult.HttpError>(source().catchUp())
    }

    @Test
    fun `marking unread asks the directory for this session and reports a refusal`() = runTest {
        assertEquals(true, source().markUnread())
        assertEquals(listOf(Triple("srv-1", "s1", true)), unreadSent)

        unreadAnswer = ServerResult.Err(ServerError.NotFound)
        assertEquals(false, source().markUnread())
    }

    private suspend fun cachedWith(unread: Int) {
        repo.insert(Server("srv-1", "Casa", "https://a", null, null))
        store.upsert("srv-1", Session("s1", "inaki", Session.KIND_PERSISTENT, "T", "a", "a", unread = unread))
    }

    @Test
    fun `opening a session with unread messages marks it read, to send later without network`() = runTest {
        cachedWith(unread = 3)

        source().markOpened()

        assertEquals(listOf(Triple("srv-1", "s1", false)), unreadSent)
    }

    @Test
    fun `opening a session already read sends nothing`() = runTest {
        cachedWith(unread = 0)

        source().markOpened()

        assertEquals(emptyList(), unreadSent)
    }

    @Test
    fun `opening a session marked unread while offline replaces that mark with read`() = runTest {
        cachedWith(unread = 0)
        pendingUnreads.value = listOf(dev.inaki.core.servers.PendingUnread("srv-1", "s1", true))

        source().markOpened()

        assertEquals(listOf(Triple("srv-1", "s1", false)), unreadSent)
    }

    @Test
    fun `opening a session already waiting to be marked read sends nothing more`() = runTest {
        cachedWith(unread = 3)
        pendingUnreads.value = listOf(dev.inaki.core.servers.PendingUnread("srv-1", "s1", false))

        source().markOpened()

        assertEquals(emptyList(), unreadSent)
    }

    @Test
    fun `a session reads as unread by its cached count, and a mark waiting for network decides over it`() = runTest {
        cachedWith(unread = 3)
        assertEquals(true, source().readsUnread())

        pendingUnreads.value = listOf(dev.inaki.core.servers.PendingUnread("srv-1", "s1", false))
        assertEquals(false, source().readsUnread())

        store.upsert("srv-1", Session("s1", "inaki", Session.KIND_PERSISTENT, "T", "a", "a", unread = 0))
        pendingUnreads.value = listOf(dev.inaki.core.servers.PendingUnread("srv-1", "s1", true))
        assertEquals(true, source().readsUnread())

        pendingUnreads.value = emptyList()
        assertEquals(false, source().readsUnread())
        assertEquals(emptyList(), unreadSent)
    }
}
