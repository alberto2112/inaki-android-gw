package dev.inaki.app.data.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.inaki.core.api.Attachment
import dev.inaki.core.api.Message
import dev.inaki.core.api.Session
import dev.inaki.core.servers.MessageCache
import dev.inaki.core.servers.Server
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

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
        val tool = Message(5, "tool", "{}", "2026-12-11T10:00:00+00:00", toolCallId = "c1")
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
}
