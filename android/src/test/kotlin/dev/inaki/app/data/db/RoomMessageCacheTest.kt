package dev.inaki.app.data.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.inaki.core.api.Attachment
import dev.inaki.core.api.Message
import dev.inaki.core.api.MessagePage
import dev.inaki.core.api.Session
import dev.inaki.core.servers.KeptMessages
import dev.inaki.core.servers.MessageCache
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.SyncMark
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The kept messages of a session, oldest first. */
internal suspend fun MessageCache.recent(serverId: String, sessionId: String): List<Message> = observe(serverId, sessionId).first().messages

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomMessageCacheTest {
    private lateinit var db: InakiDatabase
    private lateinit var cache: RoomMessageCache
    private lateinit var sessions: RoomSessionStore
    private lateinit var servers: RoomServerRepository

    private fun message(id: Long?, content: String = "m$id") =
        Message(id, if (id != null && id % 2 == 0L) "user" else "assistant", content, "2026-12-11T10:00:00+00:00")

    private fun session(id: String) =
        Session(id, "inaki", Session.KIND_PERSISTENT, "T $id", "2026-12-02T09:00:00+00:00", "2026-12-02T10:00:00+00:00", 0, working = false)

    @Before
    fun setUp() = runTest {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), InakiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        cache = RoomMessageCache(db)
        sessions = RoomSessionStore(db)
        servers = RoomServerRepository(db)
        servers.insert(Server("srv-1", "Casa", "https://a", null, null))
        servers.insert(Server("srv-2", "Pi", "https://b", null, null))
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `kept messages come back whole and oldest first`() = runTest {
        val withFile = Message(
            7, "assistant", "mira", "2026-12-11T10:00:00+00:00",
            attachments = listOf(Attachment("f1", "foto.jpg", "image/jpeg", 10)),
        )
        cache.keep("srv-1", "s1", listOf(message(9), withFile, message(8)))

        assertEquals(listOf(withFile, message(8), message(9)), cache.recent("srv-1", "s1"))
    }

    /** chat-list-cards S7: the newest message a person would read, per session; tool rows are skipped. */
    @Test
    fun `observeLast gives each session its newest readable message`() = runTest {
        val tool = Message(5, "tool", "{}", "2026-12-11T10:00:00+00:00", toolCallId = "c1", toolOk = false)
        cache.keep("srv-1", "s1", listOf(message(3), message(4), tool))
        cache.keep("srv-2", "s1", listOf(message(1)))

        val last = cache.observeLast().first()

        assertEquals(mapOf(("srv-1" to "s1") to message(4), ("srv-2" to "s1") to message(1)), last)
    }

    @Test
    fun `messages without a server id are not kept`() = runTest {
        cache.keep("srv-1", "s1", listOf(message(null), message(3)))

        assertEquals(listOf(message(3)), cache.recent("srv-1", "s1"))
    }

    @Test
    fun `dropFrom forgets the messages from that id on, only in its session`() = runTest {
        cache.keep("srv-1", "s1", listOf(message(3), message(4), message(5)))
        cache.keep("srv-1", "s2", listOf(message(4)))
        cache.keep("srv-2", "s1", listOf(message(4)))

        cache.dropFrom("srv-1", "s1", 4)

        assertEquals(listOf(message(3)), cache.recent("srv-1", "s1"))
        assertEquals(listOf(message(4)), cache.recent("srv-1", "s2"))
        assertEquals(listOf(message(4)), cache.recent("srv-2", "s1"))
    }

    @Test
    fun `a message kept twice is replaced, not duplicated`() = runTest {
        cache.keep("srv-1", "s1", listOf(message(3, "antes")))
        cache.keep("srv-1", "s1", listOf(message(3, "después"), message(4)))

        assertEquals(listOf(message(3, "después"), message(4)), cache.recent("srv-1", "s1"))
    }

    @Test
    fun `a session keeps only its 256 newest messages`() = runTest {
        cache.keep("srv-1", "s1", (1L..200L).map { message(it) })
        cache.keep("srv-1", "s1", (201L..300L).map { message(it) })

        val kept = cache.recent("srv-1", "s1")
        assertEquals(MessageCache.LIMIT, kept.size)
        assertEquals((45L..300L).toList(), kept.map { it.id })
    }

    @Test
    fun `the bound is per session and per server`() = runTest {
        cache.keep("srv-1", "s1", (1L..256L).map { message(it) })
        cache.keep("srv-1", "s2", listOf(message(1)))
        cache.keep("srv-2", "s1", listOf(message(2)))

        cache.keep("srv-1", "s1", listOf(message(257)))

        assertEquals(256, cache.recent("srv-1", "s1").size)
        assertEquals(listOf(message(1)), cache.recent("srv-1", "s2"))
        assertEquals(listOf(message(2)), cache.recent("srv-2", "s1"))
    }

    @Test
    fun `a removed session loses its copy`() = runTest {
        sessions.replace("srv-1", listOf(session("s1"), session("s2")))
        cache.keep("srv-1", "s1", listOf(message(1)))
        cache.keep("srv-1", "s2", listOf(message(2)))

        sessions.remove("srv-1", "s1")

        assertEquals(emptyList(), cache.recent("srv-1", "s1"))
        assertEquals(listOf(message(2)), cache.recent("srv-1", "s2"))
    }

    @Test
    fun `a refreshed list keeps the copies of the sessions still in it and drops the rest`() = runTest {
        sessions.replace("srv-1", listOf(session("s1"), session("s2")))
        cache.keep("srv-1", "s1", listOf(message(1)))
        cache.keep("srv-1", "s2", listOf(message(2)))
        cache.keep("srv-2", "s2", listOf(message(3)))

        sessions.replace("srv-1", listOf(session("s1")))

        assertEquals(listOf(message(1)), cache.recent("srv-1", "s1"))
        assertEquals(emptyList(), cache.recent("srv-1", "s2"))
        assertEquals(listOf(message(3)), cache.recent("srv-2", "s2"))
    }

    @Test
    fun `an empty refreshed list drops every copy of that server`() = runTest {
        cache.keep("srv-1", "s1", listOf(message(1)))

        sessions.replace("srv-1", emptyList())

        assertEquals(emptyList(), cache.recent("srv-1", "s1"))
    }

    @Test
    fun `clearing the account data or removing the server drops its copies`() = runTest {
        cache.keep("srv-1", "s1", listOf(message(1)))
        cache.keep("srv-2", "s1", listOf(message(2)))

        servers.clearAccountData("srv-1")
        servers.delete("srv-2")

        assertEquals(emptyList(), cache.recent("srv-1", "s1"))
        assertEquals(emptyList(), cache.recent("srv-2", "s1"))
    }

    // --- catching up with the server (chat-sync) ---------------------------------------------

    private fun user(id: Long, content: String = "u$id") = Message(id, "user", content)
    private fun answer(id: Long) = Message(id, "assistant", "a$id")
    private fun call(id: Long) = Message(id, "assistant", "", toolCalls = listOf(kotlinx.serialization.json.JsonObject(emptyMap())))
    private fun result(id: Long) = Message(id, "tool", "ok", toolCallId = "c")

    private suspend fun after() = cache.mark("srv-1", "s1").after
    private suspend fun ids() = cache.recent("srv-1", "s1").map { it.id }

    /** Stores what the server holds the way a catch-up does: asked from where the copy stands. */
    private suspend fun catchUp(vararg oldestFirst: Message, next: Long? = null, newer: Long? = null): Boolean {
        val from = cache.mark("srv-1", "s1")
        return cache.sync("srv-1", "s1", from, from.after, MessagePage(oldestFirst.reversed(), next, newer))
    }

    @Test
    fun `the last number is the last finished answer, so a running turn is asked for again`() = runTest {
        assertEquals(null, after())
        catchUp(user(1), answer(2), user(3), call(4), result(5))
        assertEquals(2, after())

        catchUp(user(3), call(4), result(5), answer(6))

        assertEquals(6, after())
        assertEquals(listOf<Long?>(1, 2, 3, 4, 5, 6), ids())
    }

    @Test
    fun `a row the server edited during the turn is brought up to date`() = runTest {
        catchUp(user(1), answer(2), user(3, "@photo"))
        catchUp(user(3, "@photo @analysis: un perro"), answer(4))

        assertEquals("@photo @analysis: un perro", cache.recent("srv-1", "s1")[2].content)
    }

    /** The answer's event arrives before the app has the turn's tool rows: they are not skipped. */
    @Test
    fun `an answer that arrives live does not move the last number past the rows before it`() = runTest {
        catchUp(user(1), answer(2))
        cache.keep("srv-1", "s1", listOf(user(3), answer(6)))
        assertEquals(2, after())

        catchUp(user(3), call(4), result(5), answer(6))

        assertEquals(listOf<Long?>(1, 2, 3, 4, 5, 6), ids())
        assertEquals(6, after())
    }

    @Test
    fun `rows the server no longer has leave the copy, one that arrived meanwhile stays`() = runTest {
        catchUp(user(1), answer(2), user(3), user(4))
        val from = cache.mark("srv-1", "s1")
        cache.keep("srv-1", "s1", listOf(answer(9)))

        cache.sync("srv-1", "s1", from, from.after, MessagePage(listOf(user(3)), null))

        assertEquals(listOf<Long?>(1, 2, 3, 9), ids())
    }

    @Test
    fun `a page asked for before a rewind stores nothing`() = runTest {
        catchUp(user(1), answer(2), user(3), answer(4))
        val from = cache.mark("srv-1", "s1")
        cache.dropFrom("srv-1", "s1", 3)

        assertFalse(cache.sync("srv-1", "s1", from, from.after, MessagePage(listOf(user(5)), null)))

        assertEquals(listOf<Long?>(1, 2), ids())
        assertEquals(2, after())
    }

    @Test
    fun `a rewind that lands before the first catch-up is noticed too`() = runTest {
        val from = cache.mark("srv-1", "s1")
        cache.dropFrom("srv-1", "s1", 1)

        assertFalse(cache.sync("srv-1", "s1", from, null, MessagePage(listOf(user(1)), null)))
    }

    /** Copies kept by earlier versions may have holes: the first catch-up replaces them. */
    @Test
    fun `the first catch-up replaces what was kept before`() = runTest {
        cache.keep("srv-1", "s1", listOf(user(1), answer(2), user(50)))

        catchUp(answer(49), user(50), answer(51), next = 49)

        assertEquals(listOf<Long?>(49, 50, 51), ids())
        assertTrue(cache.mark("srv-1", "s1").hasOlder)
    }

    @Test
    fun `starting over keeps the older rows only when the newest page continues them`() = runTest {
        catchUp(user(1), answer(2), user(3), answer(4))
        cache.startOver("srv-1")
        assertEquals(null, after())

        catchUp(user(3), answer(4), user(5), answer(6), next = 3)
        assertEquals(listOf<Long?>(1, 2, 3, 4, 5, 6), ids())
        assertFalse(cache.mark("srv-1", "s1").hasOlder)
        assertEquals(6, after())

        // An answer that came live is not a row to continue from: there is a hole before it.
        cache.keep("srv-1", "s1", listOf(answer(40)))
        cache.startOver("srv-1")
        catchUp(answer(40), user(41), next = 40)
        assertEquals(listOf<Long?>(40, 41), ids())
        assertTrue(cache.mark("srv-1", "s1").hasOlder)
    }

    /** The server stamps an event with its own clock, and replays old ones: what the catch-up brought stands. */
    @Test
    fun `an old event replayed after a catch-up changes nothing`() = runTest {
        catchUp(answer(30), user(31), answer(32).copy(timestamp = "row"), next = 30)

        cache.keep("srv-1", "s1", listOf(answer(12), answer(32).copy(timestamp = "event")))

        assertEquals(listOf<Long?>(30, 31, 32), ids())
        assertEquals("row", cache.mark("srv-1", "s1").anchor?.timestamp)
    }

    /** A restored server may reuse a number: meeting the copy by id alone does not make it the same history. */
    @Test
    fun `a copy from another history is replaced whole`() = runTest {
        catchUp(user(1), answer(2), user(3), answer(4))
        val from = cache.mark("srv-1", "s1")

        cache.sync("srv-1", "s1", from, null, MessagePage(listOf(answer(4), user(3, "otro")), next = 3), replace = true)

        assertEquals(listOf<Long?>(3, 4), ids())
        assertTrue(cache.mark("srv-1", "s1").hasOlder)
    }

    @Test
    fun `starting over is only for its server`() = runTest {
        catchUp(user(1), answer(2))
        cache.startOver("srv-2")
        assertEquals(2, after())
    }

    @Test
    fun `an older page is kept only where it continues the copy`() = runTest {
        catchUp(user(5), answer(6), next = 5)

        cache.keepOlder("srv-1", "s1", 3, MessagePage(listOf(answer(2)), null))
        assertEquals(listOf<Long?>(5, 6), ids())

        cache.keepOlder("srv-1", "s1", 5, MessagePage(listOf(answer(4), user(3)), null))
        assertEquals(listOf<Long?>(3, 4, 5, 6), ids())
        assertFalse(cache.mark("srv-1", "s1").hasOlder)
        assertEquals(6, after())
    }

    @Test
    fun `a trimmed copy says there is older history on the server`() = runTest {
        catchUp(user(1), answer(2))
        assertFalse(cache.mark("srv-1", "s1").hasOlder)

        cache.keep("srv-1", "s1", (3L..300L).map { answer(it) })

        assertTrue(cache.mark("srv-1", "s1").hasOlder)
    }

    @Test
    fun `a session emptied on the server ends up empty here`() = runTest {
        catchUp(user(1), user(2))
        cache.startOver("srv-1")

        catchUp()

        assertEquals(emptyList(), ids())
    }

    @Test
    fun `a session, account or server that goes takes its last number with it`() = runTest {
        val never = SyncMark()
        catchUp(answer(2))
        sessions.replace("srv-1", emptyList())
        assertEquals(never, cache.mark("srv-1", "s1"))

        catchUp(answer(2))
        sessions.remove("srv-1", "s1")
        assertEquals(never, cache.mark("srv-1", "s1"))

        catchUp(answer(2))
        servers.clearAccountData("srv-1")
        assertEquals(never, cache.mark("srv-1", "s1"))
    }

    // --- shown by an open chat (chat-sync S12, S14) --------------------------------------------

    @Test
    fun `whoever observes the copy sees each change, with whether there is older history`() = runTest {
        catchUp(user(5), answer(6), next = 5)
        val opened = CompletableDeferred<Unit>()
        val seen = async {
            cache.observe("srv-1", "s1").onEach { opened.complete(Unit) }.takeWhile { 7L !in it }.toList()
        }
        opened.await()

        cache.keepOlder("srv-1", "s1", 5, MessagePage(listOf(answer(4)), null))
        val now = cache.observe("srv-1", "s1").first()
        cache.keep("srv-1", "s1", listOf(user(7)))

        assertEquals(KeptMessages(listOf(user(5), answer(6)), hasOlder = true), seen.await().first())
        assertEquals(KeptMessages(listOf(answer(4), user(5), answer(6)), hasOlder = false), now)
    }

    @Test
    fun `older pages stay while the chat is open and go when it is closed`() = runTest {
        val rows = (101L..356L).map { if (it % 2 == 0L) answer(it) else user(it) }
        catchUp(*rows.toTypedArray(), next = 101)
        val opened = CompletableDeferred<Unit>()
        val closing = CompletableDeferred<Unit>()
        val chat = async { cache.observe("srv-1", "s1").onEach { opened.complete(Unit) }.takeWhile { !closing.isCompleted }.toList() }
        opened.await()

        cache.keepOlder("srv-1", "s1", 101, MessagePage((1L..100L).map(::user).reversed(), null))
        cache.keep("srv-1", "s1", listOf(user(357)))
        assertEquals((1L..357L).toList(), ids())
        assertFalse(cache.mark("srv-1", "s1").hasOlder)

        closing.complete(Unit)
        cache.keep("srv-1", "s1", listOf(answer(358)))
        chat.await()

        assertEquals((103L..358L).toList(), ids())
        assertTrue(cache.mark("srv-1", "s1").hasOlder)
    }

    /** message-queue: the agent read one and another was taken back; a page asked for before that is stale. */
    @Test
    fun `read messages stop waiting, taken back ones go, and an older page does not undo it`() = runTest {
        fun queued(id: Long) = Message(id, "user", "m$id", clientMessageId = "c$id", delivery = Message.QUEUED)
        cache.keep("srv-1", "s1", listOf(queued(1), queued(2), queued(3)))
        val before = cache.mark("srv-1", "s1")

        cache.taken("srv-1", "s1", listOf(1, 99))
        cache.withdrawn("srv-1", "s1", listOf(2))

        val expected = listOf(queued(1).copy(delivery = null), queued(3))
        assertEquals(expected, cache.recent("srv-1", "s1"))
        assertFalse(cache.sync("srv-1", "s1", before, null, MessagePage(listOf(queued(3), queued(2), queued(1)), null)))
        assertEquals(expected, cache.recent("srv-1", "s1"))
    }
}
