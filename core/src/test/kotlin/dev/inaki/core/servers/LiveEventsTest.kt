package dev.inaki.core.servers

import dev.inaki.core.api.Message
import dev.inaki.core.api.Session
import dev.inaki.core.api.User
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.outbox.FakeOutbox
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LiveEventsTest {
    private val repo = FakeServerRepository()
    private val store = FakeSessionStore()
    private val resynced = mutableListOf<String>()
    private val marta = ServerPairing("dev1", User("marta", "Marta", "usuario"))

    /** One open stream per server, fed by the test; `opened` records each (server, Last-Event-ID). */
    private val streams = mutableMapOf<String, Channel<StreamUpdate>>()
    private val opened = mutableListOf<Pair<String, Long?>>()

    private val messages = FakeMessageCache()
    private val outbox = FakeOutbox()
    private var resent = 0
    private val foldersAsked = mutableListOf<String>()
    private val live = LiveEvents(repo, store, messages, resync = { resynced += it }, outbox = outbox, resend = { resent++ }, folders = { foldersAsked += it }) { server, lastEventId ->
        opened += server.id to lastEventId
        Channel<StreamUpdate>(Channel.UNLIMITED).also { streams[server.id] = it }.receiveAsFlow()
    }

    private fun session(id: String, unread: Int = 0, working: Boolean = false) =
        Session(id, "inaki", "persistente", "T $id", "2026-12-03T10:00:00+00:00", "2026-12-03T10:00:00+00:00", unread, working)

    private suspend fun paired(id: String = "srv-1") =
        Server(id, "Casa", "https://$id", null, marta).also { repo.insert(it) }

    private fun TestScope.running() = backgroundScope.launch { live.run() }.also { runCurrent() }

    private fun TestScope.send(serverId: String, vararg events: ServerEvent) {
        events.forEach { streams.getValue(serverId).trySend(StreamUpdate.Event(it)) }
        runCurrent()
    }

    private suspend fun cached(serverId: String, sessionId: String) =
        store.observe().first().firstOrNull { it.serverId == serverId && it.session.id == sessionId }?.session

    @Test
    fun `each paired server gets one stream, resumed from its stored Last-Event-ID`() = runTest {
        paired("srv-1")
        paired("srv-2")
        repo.insert(Server("srv-3", "Nuevo", "https://c", null, null))
        repo.setLastEventId("srv-1", 41)

        running()

        assertEquals(listOf("srv-1" to 41L, "srv-2" to null), opened)
    }

    @Test
    fun `durable events advance the Last-Event-ID, transient ones do not`() = runTest {
        paired()
        running()

        send("srv-1", ServerEvent.TurnFinished("s1", 7), ServerEvent.TurnStarted("s1"), ServerEvent.UnreadChanged("s1", 2, 9))

        assertEquals(9L, repo.lastEventId("srv-1"))
    }

    @Test
    fun `a change in the folders has them read again`() = runTest {
        paired()
        running()

        send("srv-1", ServerEvent.FoldersChanged(7))

        assertEquals(listOf("srv-1"), foldersAsked)
        assertEquals(7L, repo.lastEventId("srv-1"))
    }

    /** Offline history S4, S5: created messages are kept for their session, whether a chat shows it or not. */
    @Test
    fun `created messages are kept for their session`() = runTest {
        paired()
        running()
        val hola = Message(5, "assistant", "hola")
        val otra = Message(6, "assistant", "otra")

        send("srv-1", ServerEvent.MessageCreated("s1", hola, 10), ServerEvent.MessageCreated("s2", otra, 11))

        assertEquals<List<Message>?>(listOf(hola), messages.kept["srv-1" to "s1"])
        assertEquals<List<Message>?>(listOf(otra), messages.kept["srv-1" to "s2"])
        assertEquals(11L, repo.lastEventId("srv-1"))
    }

    /** [text] queued on the server: in the copy as unread, and in the outbox as delivered. */
    private suspend fun onServer(id: Long, text: String) {
        outbox.add("srv-1", "s1", text, id, clientMessageId = "c$id")
        outbox.delivered("srv-1", "s1", listOf("c$id"))
        messages.keep("srv-1", "s1", listOf(Message(id, "user", text, clientMessageId = "c$id", delivery = Message.QUEUED)))
    }

    @Test
    fun `messages the agent read are marked so and leave the outbox`() = runTest {
        paired()
        onServer(4, "uno")
        onServer(5, "dos")
        running()

        send("srv-1", ServerEvent.MessagesTaken("s1", listOf(4), listOf("c4"), 9))

        assertEquals(listOf(null, Message.QUEUED), messages.recent("srv-1", "s1").map { it.delivery })
        assertEquals(listOf("dos"), outbox.texts())
        assertEquals(9L, repo.lastEventId("srv-1"))
    }

    /** Taken back by an edit whose answer was lost: this device sends them again. */
    @Test
    fun `messages taken back leave the copy and wait here again`() = runTest {
        paired()
        onServer(4, "uno")
        onServer(5, "dos")
        running()

        send("srv-1", ServerEvent.MessagesWithdrawn("s1", listOf(4), listOf("c4"), 9))

        assertEquals(listOf(5L), messages.recent("srv-1", "s1").map { it.id })
        assertEquals(listOf("uno"), outbox.waiting().map { it.text })
        assertEquals(1, resent)
    }

    @Test
    fun `messages another device took back have nothing to send from here`() = runTest {
        paired()
        running()

        send("srv-1", ServerEvent.MessagesWithdrawn("s1", listOf(4), listOf("other"), 9))

        assertEquals(0, resent)
    }

    /** The notice that they were read may be among the lost events: the server says so when they are sent again. */
    @Test
    fun `after lost events what was on the server is sent again`() = runTest {
        paired()
        onServer(4, "uno")
        running()

        send("srv-1", ServerEvent.Resync)

        assertEquals(listOf("uno"), outbox.waiting().map { it.text })
        assertEquals(1, resent)
    }

    @Test
    fun `a deleted session takes its messages on the server with it`() = runTest {
        paired()
        onServer(4, "uno")
        running()

        send("srv-1", ServerEvent.SessionDeleted("s1", 9))

        assertEquals(emptyList(), outbox.texts())
    }

    @Test
    fun `a truncation drops the kept messages from its id on, for its session only`() = runTest {
        paired()
        running()
        send(
            "srv-1",
            ServerEvent.MessageCreated("s1", Message(4, "user", "a"), 1),
            ServerEvent.MessageCreated("s1", Message(5, "assistant", "b"), 2),
            ServerEvent.MessageCreated("s1", Message(6, "user", "c"), 3),
            ServerEvent.MessageCreated("s2", Message(6, "user", "otra"), 4),
        )

        send("srv-1", ServerEvent.MessagesTruncated("s1", 5, 5))

        assertEquals(listOf(Triple("srv-1", "s1", 5L)), messages.dropped)
        assertEquals(listOf(4L), messages.recent("srv-1", "s1").map { it.id })
        assertEquals(listOf(6L), messages.recent("srv-1", "s2").map { it.id })
        assertEquals(5L, repo.lastEventId("srv-1"))
    }

    /** What a rewind erased does not come back when the server asks to start over. */
    @Test
    fun `a rewind forgets what waited on the server`() = runTest {
        paired()
        outbox.add("srv-1", "s1", "a", 1, clientMessageId = "c1")
        outbox.delivered("srv-1", "s1", listOf("c1"))
        running()

        send("srv-1", ServerEvent.MessagesTruncated("s1", 5, 5), ServerEvent.Resync)

        assertEquals(emptyList(), outbox.rows.value)
    }

    @Test
    fun `session events keep the cached list current`() = runTest {
        paired()
        store.replace("srv-1", listOf(session("s1"), session("gone")))
        running()

        send(
            "srv-1",
            ServerEvent.SessionCreated(session("s2"), 1),
            ServerEvent.SessionUpdated(session("s1").copy(title = "Asturias"), 2),
            ServerEvent.SessionDeleted("gone", 3),
            ServerEvent.UnreadChanged("s2", 4, 4),
        )

        assertEquals("Asturias", cached("srv-1", "s1")!!.title)
        assertNull(cached("srv-1", "gone"))
        assertEquals(4, cached("srv-1", "s2")!!.unread)
    }

    @Test
    fun `a turn marks its session working until it finishes or fails`() = runTest {
        paired()
        store.replace("srv-1", listOf(session("s1"), session("s2")))
        running()

        send("srv-1", ServerEvent.TurnStarted("s1"), ServerEvent.TurnStarted("s2"))
        assertTrue(cached("srv-1", "s1")!!.working)

        send("srv-1", ServerEvent.TurnFinished("s1", 5), ServerEvent.TurnFailed("s2", "x", 6))
        assertFalse(cached("srv-1", "s1")!!.working)
        assertFalse(cached("srv-1", "s2")!!.working)
    }

    @Test
    fun `a resync reloads that server's sessions`() = runTest {
        paired("srv-1")
        paired("srv-2")
        running()

        send("srv-2", ServerEvent.Resync)

        assertEquals(listOf("srv-2"), resynced)
        // chat-sync S3: events were lost, so its copies start over too.
        assertEquals(listOf("srv-2"), messages.startedOver)
    }

    @Test
    fun `a stream that connects again reloads that server's sessions, the first connection does not`() = runTest {
        paired("srv-1")
        paired("srv-2")
        running()

        streams.getValue("srv-1").trySend(StreamUpdate.Connected)
        streams.getValue("srv-2").trySend(StreamUpdate.Connected)
        runCurrent()
        assertEquals(emptyList(), resynced)

        streams.getValue("srv-1").trySend(StreamUpdate.Disconnected(1_000, null))
        streams.getValue("srv-1").trySend(StreamUpdate.Connected)
        runCurrent()

        assertEquals(listOf("srv-1"), resynced)
    }

    @Test
    fun `streams started again after a stop reload the sessions once connected`() = runTest {
        paired()
        val first = running()
        streams.getValue("srv-1").trySend(StreamUpdate.Connected)
        runCurrent()
        first.cancel()

        running()
        streams.getValue("srv-1").trySend(StreamUpdate.Connected)
        runCurrent()

        assertEquals(listOf("srv-1"), resynced)
    }

    @Test
    fun `every update is passed on with its server`() = runTest {
        paired()
        running()
        val seen = mutableListOf<LiveUpdate>()
        backgroundScope.launch { live.updates.collect { seen += it } }
        runCurrent()
        val message = Message(12, "assistant", "hola", null)

        streams.getValue("srv-1").trySend(StreamUpdate.Connected)
        send("srv-1", ServerEvent.MessageCreated("s1", message, 10))

        assertEquals(
            listOf(
                LiveUpdate("srv-1", StreamUpdate.Connected),
                LiveUpdate("srv-1", StreamUpdate.Event(ServerEvent.MessageCreated("s1", message, 10))),
            ),
            seen,
        )
    }

    @Test
    fun `pairing again or moving a server restarts its stream, renaming it does not`() = runTest {
        val server = paired()
        running()

        repo.update(server.copy(alias = "Casa (túnel)"))
        runCurrent()
        assertEquals(1, opened.size)

        repo.update(server.copy(url = "https://10.0.0.7"))
        runCurrent()
        repo.update(server.copy(url = "https://10.0.0.7", pairing = marta.copy(deviceId = "dev2")))
        runCurrent()

        assertEquals(3, opened.size)
    }

    @Test
    fun `a removed server stops being followed`() = runTest {
        paired()
        running()
        val first = streams.getValue("srv-1")

        repo.delete("srv-1")
        runCurrent()
        first.trySend(StreamUpdate.Event(ServerEvent.UnreadChanged("s1", 1, 99)))
        runCurrent()

        assertNull(repo.lastEventId("srv-1"))
    }
}
