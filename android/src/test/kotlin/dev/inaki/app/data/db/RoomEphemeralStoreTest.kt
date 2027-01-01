package dev.inaki.app.data.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.inaki.core.api.Message
import dev.inaki.core.api.TurnState
import dev.inaki.core.ephemeral.Ephemeral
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
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomEphemeralStoreTest {
    private lateinit var db: InakiDatabase
    private lateinit var store: RoomEphemeralStore
    private lateinit var servers: RoomServerRepository

    private fun eph(id: String, server: String = "srv-1", updated: Long = 100) =
        Ephemeral(server, id, "inaki", null, null, createdAt = 50, updatedAt = updated)

    private fun msg(role: String, text: String) = Message(role = role, content = text, timestamp = "2026-12-03T10:00:00+00:00")

    @Before
    fun setUp() = runTest {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), InakiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        store = RoomEphemeralStore(db)
        servers = RoomServerRepository(db)
        servers.insert(Server("srv-1", "Casa", "https://a", null, null))
        servers.insert(Server("srv-2", "Pi", "https://b", null, null))
    }

    @After
    fun tearDown() = db.close()

    /** S9: a new ephemeral is listed, most recently used first, and has no history yet. */
    @Test
    fun `created ephemerals are listed newest first with an empty history`() = runTest {
        store.create(eph("aaaaaaaa", updated = 100))
        store.create(eph("bbbbbbbb", server = "srv-2", updated = 200))

        assertEquals(listOf("bbbbbbbb", "aaaaaaaa"), store.observe().first().map { it.ephId })
        assertEquals(emptyList(), store.history("srv-1", "aaaaaaaa"))
    }

    /** S6/S9: each `final` appends its new messages in order and replaces state and title. */
    @Test
    fun `a turn appends its messages and keeps its state and title`() = runTest {
        store.create(eph("aaaaaaaa"))
        val state = TurnState(stickySkills = mapOf("cocina" to 2))

        store.appendTurn("srv-1", "aaaaaaaa", listOf(msg("user", "hola"), msg("assistant", "buenas")), state, "Saludo", now = 300)
        store.appendTurn("srv-1", "aaaaaaaa", listOf(msg("user", "otra"), msg("assistant", "vale")), TurnState(), null, now = 400)

        assertEquals(listOf("hola", "buenas", "otra", "vale"), store.history("srv-1", "aaaaaaaa").map { it.content })
        val saved = store.get("srv-1", "aaaaaaaa")!!
        assertEquals(TurnState(), saved.state)
        assertEquals("Saludo", saved.title)
        assertEquals(400, saved.updatedAt)
    }

    /** client-declared-tools S5: the choice is kept with the chat, and a turn does not touch it. */
    @Test
    fun `an ephemeral keeps the devices chosen in it`() = runTest {
        store.create(eph("aaaaaaaa"))
        store.create(eph("bbbbbbbb").copy(deviceIds = listOf("studio")))
        assertEquals(emptyList(), store.get("srv-1", "aaaaaaaa")!!.deviceIds)

        store.chooseDevices("srv-1", "aaaaaaaa", listOf("phone", "studio"))
        store.appendTurn("srv-1", "aaaaaaaa", listOf(msg("user", "x")), TurnState(), null, now = 300)
        assertEquals(listOf("phone", "studio"), store.get("srv-1", "aaaaaaaa")!!.deviceIds)
        assertEquals(listOf("studio"), store.get("srv-1", "bbbbbbbb")!!.deviceIds)

        store.chooseDevices("srv-1", "aaaaaaaa", emptyList())
        assertEquals(emptyList(), store.get("srv-1", "aaaaaaaa")!!.deviceIds)
    }

    /** S9: closing deletes the ephemeral and its history; others stay. */
    /** chat-list-cards S7: each ephemeral's newest readable message. */
    @Test
    fun `observeLast gives each ephemeral its newest readable message`() = runTest {
        store.create(eph("e1"))
        store.create(eph("e2"))
        store.appendTurn("srv-1", "e1", listOf(msg("user", "hola"), msg("assistant", "buenas"), msg("tool", "{}")), TurnState(), null, 200)

        assertEquals(mapOf(("srv-1" to "e1") to msg("assistant", "buenas")), store.observeLast().first())
    }

    @Test
    fun `deleting an ephemeral removes its history only`() = runTest {
        store.create(eph("aaaaaaaa"))
        store.create(eph("bbbbbbbb"))
        store.appendTurn("srv-1", "aaaaaaaa", listOf(msg("user", "x")), TurnState(), null, now = 1)
        store.appendTurn("srv-1", "bbbbbbbb", listOf(msg("user", "y")), TurnState(), null, now = 1)

        store.delete("srv-1", "aaaaaaaa")

        assertNull(store.get("srv-1", "aaaaaaaa"))
        assertEquals(emptyList(), store.history("srv-1", "aaaaaaaa"))
        assertEquals(listOf("y"), store.history("srv-1", "bbbbbbbb").map { it.content })
    }

    /** S7: removing a server, or pairing it as another user, drops its ephemerals. */
    @Test
    fun `removing a server or clearing its account data drops its ephemerals`() = runTest {
        store.create(eph("aaaaaaaa"))
        store.create(eph("bbbbbbbb", server = "srv-2"))
        store.appendTurn("srv-1", "aaaaaaaa", listOf(msg("user", "x")), TurnState(), null, now = 1)

        servers.delete("srv-1")
        assertEquals(listOf("bbbbbbbb"), store.observe().first().map { it.ephId })
        assertEquals(emptyList(), store.history("srv-1", "aaaaaaaa"))

        servers.clearAccountData("srv-2")
        assertEquals(emptyList(), store.observe().first())
    }
}
