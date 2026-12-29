package dev.inaki.app.data.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.inaki.core.api.Session
import dev.inaki.core.servers.CachedSession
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
class RoomSessionStoreTest {
    private lateinit var db: InakiDatabase
    private lateinit var store: RoomSessionStore

    private fun session(id: String, updated: String = "2026-12-02T10:00:00+00:00", unread: Int = 0) =
        Session(id, "inaki", Session.KIND_PERSISTENT, "T $id", "2026-12-02T09:00:00+00:00", updated, unread, working = false)

    @Before
    fun setUp() = runTest {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), InakiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        store = RoomSessionStore(db)
        val servers = RoomServerRepository(db)
        servers.insert(Server("srv-1", "Casa", "https://a", null, null))
        servers.insert(Server("srv-2", "Pi", "https://b", null, null))
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `replace makes the list exactly the server's and leaves other servers alone`() = runTest {
        store.replace("srv-1", listOf(session("old")))
        store.replace("srv-2", listOf(session("s1")))

        store.replace("srv-1", listOf(session("a"), session("b")))

        assertEquals(
            setOf("srv-1" to "a", "srv-1" to "b", "srv-2" to "s1"),
            store.observe().first().map { it.serverId to it.session.id }.toSet(),
        )
    }

    @Test
    fun `sessions come back whole and newest first`() = runTest {
        val newer = session("n", updated = "2026-12-03T08:00:00+00:00", unread = 3).copy(working = true)
        store.replace("srv-1", listOf(session("o"), newer))

        val listed = store.observe().first()

        assertEquals(listOf("n", "o"), listed.map { it.session.id })
        assertEquals(CachedSession("srv-1", newer), listed.first())
    }

    @Test
    fun `upsert adds or updates one session`() = runTest {
        store.upsert("srv-1", session("a"))
        store.upsert("srv-1", session("a", unread = 2))

        assertEquals(2, store.observe().first().single().session.unread)
    }

    @Test
    fun `one session can be removed, marked unread or working, on its own server only`() = runTest {
        store.replace("srv-1", listOf(session("a"), session("b")))
        store.replace("srv-2", listOf(session("a")))

        store.remove("srv-1", "b")
        store.setUnread("srv-1", "a", 5)
        store.setWorking("srv-1", "a", true)

        val listed = store.observe().first().associate { (it.serverId to it.session.id) to it.session }
        assertEquals(setOf("srv-1" to "a", "srv-2" to "a"), listed.keys)
        assertEquals(5 to true, listed.getValue("srv-1" to "a").let { it.unread to it.working })
        assertEquals(0 to false, listed.getValue("srv-2" to "a").let { it.unread to it.working })
    }
}
