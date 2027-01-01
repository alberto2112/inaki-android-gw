package dev.inaki.app.ui.servers

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.data.db.InakiDatabase
import dev.inaki.app.data.db.RoomServerRepository
import dev.inaki.core.api.Agent
import dev.inaki.core.api.User
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerPairing
import dev.inaki.core.servers.ServerStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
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
class ServerHubTest {
    private lateinit var db: InakiDatabase
    private lateinit var repo: RoomServerRepository
    private val pairing = ServerPairing("d", User("marta", "Marta", "usuario"))

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), InakiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = RoomServerRepository(db)
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun `servers show their agents, unpaired ones as such and paired ones unknown until asked`() = runTest {
        repo.insert(Server("srv-1", "Casa", "https://a", null, pairing))
        repo.insert(Server("srv-2", "Nuevo", "https://b", null, null))
        repo.replaceAgents("srv-1", listOf(Agent("inaki", "Iñaki", null)))
        val hub = ServerHub(repo, refreshServer = { ServerStatus.ONLINE }, backgroundScope)

        val views = hub.servers.filterNotNull().first { it.size == 2 }

        assertEquals(listOf("Casa", "Nuevo"), views.map { it.server.alias })
        assertEquals(listOf("inaki"), views[0].agents.map { it.id })
        assertNull(views[0].status)
        assertEquals(ServerStatus.UNPAIRED, views[1].status)
    }

    @Test
    fun `refreshing records each server's answer and picks up the agents it reloaded`() = runTest {
        repo.insert(Server("srv-1", "Casa", "https://a", null, pairing))
        repo.insert(Server("srv-2", "Pi", "https://b", null, pairing))
        val hub = ServerHub(
            repo,
            refreshServer = { id ->
                if (id == "srv-1") {
                    repo.replaceAgents(id, listOf(Agent("nuevo", "Nuevo", null)))
                    ServerStatus.ONLINE
                } else {
                    ServerStatus.KEY_CHANGED
                }
            },
            backgroundScope,
        )

        hub.refreshAll()

        val views = hub.servers.filterNotNull().first { list -> list.all { it.status != null } }
        assertEquals(listOf(ServerStatus.ONLINE, ServerStatus.KEY_CHANGED), views.map { it.status })
        assertEquals(listOf("nuevo"), views[0].agents.map { it.id })
    }

    @Test
    fun `a server just paired again shows as being checked, not as its old answer`() = runTest {
        repo.insert(Server("srv-1", "Casa", "https://a", null, pairing))
        val answer = CompletableDeferred<ServerStatus>()
        var asks = 0
        val hub = ServerHub(repo, refreshServer = { if (asks++ == 0) ServerStatus.KEY_CHANGED else answer.await() }, backgroundScope)
        hub.refresh("srv-1")
        hub.servers.filterNotNull().first { it.singleOrNull()?.status == ServerStatus.KEY_CHANGED }

        val repaired = async { hub.paired("srv-1") }

        hub.servers.filterNotNull().first { it.single().status == null }
        answer.complete(ServerStatus.ONLINE)
        assertEquals(ServerStatus.ONLINE, repaired.await())
        hub.servers.filterNotNull().first { it.single().status == ServerStatus.ONLINE }
    }

    @Test
    fun `before the database answers the list is unknown, not empty`() = runTest {
        val hub = ServerHub(repo, refreshServer = { ServerStatus.ONLINE }, backgroundScope)

        assertNull(hub.servers.value)
        assertEquals(emptyList(), hub.servers.filterNotNull().first())
    }


    @Test
    fun `a slow refresh that started before pairing again does not overwrite the fresh status`() = runTest {
        repo.insert(Server("srv-1", "Casa", "https://a", null, pairing))
        val stale = CompletableDeferred<ServerStatus>()
        var calls = 0
        val hub = ServerHub(repo, refreshServer = { if (calls++ == 0) stale.await() else ServerStatus.ONLINE }, backgroundScope)
        val old = async { hub.refresh("srv-1") }
        kotlinx.coroutines.yield()

        hub.paired("srv-1")
        stale.complete(ServerStatus.KEY_CHANGED)
        old.await()

        assertEquals(ServerStatus.ONLINE, hub.servers.filterNotNull().first { it.isNotEmpty() }.single().status)
    }

    @Test
    fun `what the live stream says replaces the last answer, and an older refresh cannot undo it`() = runTest {
        repo.insert(Server("srv-1", "Casa", "https://a", null, pairing))
        val slow = CompletableDeferred<ServerStatus>()
        val hub = ServerHub(repo, refreshServer = { slow.await() }, backgroundScope)
        val old = async { hub.refresh("srv-1") }
        kotlinx.coroutines.yield()

        hub.observed("srv-1", ServerStatus.ONLINE)
        slow.complete(ServerStatus.OFFLINE)
        old.await()

        assertEquals(ServerStatus.ONLINE, hub.servers.filterNotNull().first { it.isNotEmpty() }.single().status)
    }

    @Test
    fun `checking a server again shows it as being checked until it answers`() = runTest {
        repo.insert(Server("srv-1", "Casa", "https://a", null, pairing))
        val answer = CompletableDeferred<ServerStatus>()
        var asks = 0
        val hub = ServerHub(repo, refreshServer = { if (asks++ == 0) ServerStatus.ONLINE else answer.await() }, backgroundScope)
        hub.refresh("srv-1")
        hub.servers.filterNotNull().first { it.singleOrNull()?.status == ServerStatus.ONLINE }

        val checked = async { hub.recheck("srv-1") }

        hub.servers.filterNotNull().first { it.single().status == null }
        answer.complete(ServerStatus.OFFLINE)
        assertEquals(ServerStatus.OFFLINE, checked.await())
        hub.servers.filterNotNull().first { it.single().status == ServerStatus.OFFLINE }
    }

    @Test
    fun `each server carries the version it announced, also when it arrives on its own`() = runTest {
        repo.insert(Server("srv-1", "Casa", "https://a", null, pairing))
        val versions = MutableStateFlow<(Server) -> String?> { null }
        val hub = ServerHub(repo, refreshServer = { ServerStatus.ONLINE }, backgroundScope, versions)
        hub.servers.filterNotNull().first { it.size == 1 && it.single().version == null }

        versions.value = { "3.2.2" }

        hub.servers.filterNotNull().first { it.single().version == "3.2.2" }
    }

    @Test
    fun `only a paired server that says so lists the devices`() = runTest {
        repo.insert(Server("srv-1", "Casa", "https://a", null, pairing))
        repo.insert(Server("srv-2", "Nueva", "https://b", null, null))
        val lists = MutableStateFlow<(Server) -> Boolean> { false }
        val hub = ServerHub(repo, refreshServer = { ServerStatus.ONLINE }, backgroundScope, listsDevices = lists)
        hub.servers.filterNotNull().first { all -> all.size == 2 && all.none { it.listsDevices } }

        lists.value = { true }

        hub.servers.filterNotNull().first { all -> all.filter { it.listsDevices }.map { it.server.id } == listOf("srv-1") }
    }

    @Test
    fun `a server removed while it was being asked is no failure`() = runTest {
        repo.insert(Server("srv-1", "Casa", "https://a", null, pairing))
        val hub = ServerHub(
            repo,
            refreshServer = { id ->
                repo.delete(id)
                repo.replaceAgents(id, listOf(Agent("inaki", "Iñaki", null)))
                ServerStatus.ONLINE
            },
            backgroundScope,
        )

        assertEquals(ServerStatus.UNPAIRED, hub.refresh("srv-1"))
    }
}
