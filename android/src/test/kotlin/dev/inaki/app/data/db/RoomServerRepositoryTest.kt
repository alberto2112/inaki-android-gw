package dev.inaki.app.data.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.inaki.core.api.Agent
import dev.inaki.core.api.User
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerPairing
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
class RoomServerRepositoryTest {
    private lateinit var db: InakiDatabase
    private lateinit var repo: RoomServerRepository

    private val casa = Server("srv-1", "Casa", "https://inaki.example.com", null, null)
    private val pairing = ServerPairing("dev1", User("marta", "Marta", "usuario"))

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), InakiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = RoomServerRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `inserts, reads and observes servers ordered by alias`() = runTest {
        repo.insert(casa)
        repo.insert(Server("srv-2", "algo", "http://192.168.x.x", 6498, pairing))

        assertEquals(casa, repo.get("srv-1"))
        assertEquals(listOf("algo", "Casa"), repo.all().map { it.alias })
        assertEquals(listOf("algo", "Casa"), repo.observe().first().map { it.alias })
        assertEquals(pairing, repo.get("srv-2")!!.pairing)
        assertNull(repo.get("nope"))
    }

    @Test
    fun `update keeps the event cursor and can store the pairing`() = runTest {
        repo.insert(casa)
        repo.setLastEventId("srv-1", 42)

        repo.update(casa.copy(alias = "Casa (túnel)", port = 443, pairing = pairing))

        assertEquals(casa.copy(alias = "Casa (túnel)", port = 443, pairing = pairing), repo.get("srv-1"))
        assertEquals(42L, repo.lastEventId("srv-1"))
        repo.setLastEventId("srv-1", null)
        assertNull(repo.lastEventId("srv-1"))
    }

    @Test
    fun `agents are replaced as a whole and keep the server order`() = runTest {
        repo.insert(casa)
        repo.replaceAgents("srv-1", listOf(Agent("b", "B", null), Agent("a", "A", "desc")))

        assertEquals(listOf("b", "a"), repo.agents("srv-1").map { it.id })
        assertEquals("desc", repo.agents("srv-1")[1].description)

        repo.replaceAgents("srv-1", listOf(Agent("c", "C", "")))
        assertEquals(listOf("c"), repo.agents("srv-1").map { it.id })
    }

    @Test
    fun `deleting a server cascades to its agents and cached sessions only`() = runTest {
        repo.insert(casa)
        repo.insert(casa.copy(id = "srv-2", alias = "Trabajo"))
        repo.replaceAgents("srv-1", listOf(Agent("a", "A", null)))
        repo.replaceAgents("srv-2", listOf(Agent("a", "A", null)))
        db.sessionDao().upsert(listOf(session("srv-1", "s1"), session("srv-2", "s1")))

        repo.delete("srv-1")

        assertNull(repo.get("srv-1"))
        assertEquals(emptyList(), repo.agents("srv-1"))
        assertEquals(emptyList(), db.sessionDao().forServer("srv-1"))
        assertEquals(listOf("a"), repo.agents("srv-2").map { it.id })
        assertEquals(listOf("s1"), db.sessionDao().forServer("srv-2").map { it.sessionId })
    }

    @Test
    fun `clearing account data drops the cached sessions of that server only`() = runTest {
        repo.insert(casa.copy(pairing = pairing))
        repo.insert(casa.copy(id = "srv-2", alias = "Trabajo"))
        repo.replaceAgents("srv-1", listOf(Agent("a", "A", null)))
        db.sessionDao().upsert(listOf(session("srv-1", "s1"), session("srv-2", "s1")))

        repo.clearAccountData("srv-1")

        assertEquals(emptyList(), db.sessionDao().forServer("srv-1"))
        assertEquals(listOf("s1"), db.sessionDao().forServer("srv-2").map { it.sessionId })
        assertEquals(pairing, repo.get("srv-1")!!.pairing)
    }

    @Test
    fun `a pinned pairing keeps its certificate pin across updates`() = runTest {
        val pinned = pairing.copy(certPin = "pin-of-the-harness-key")
        repo.insert(casa.copy(pairing = pinned))

        assertEquals(pinned, repo.get("srv-1")!!.pairing)
        repo.update(casa.copy(alias = "Pi", url = "https://10.0.0.7", pairing = pinned))
        assertEquals("pin-of-the-harness-key", repo.get("srv-1")!!.pairing!!.certPin)
    }

    private fun session(serverId: String, sessionId: String) = SessionEntity(
        serverId = serverId,
        sessionId = sessionId,
        agentId = "a",
        kind = "persistente",
        title = null,
        createdAt = "2026-12-02T10:00:00+00:00",
        updatedAt = "2026-12-02T10:00:00+00:00",
        unread = 0,
        working = false,
    )
}
