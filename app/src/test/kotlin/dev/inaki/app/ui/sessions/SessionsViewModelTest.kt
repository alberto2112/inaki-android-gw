package dev.inaki.app.ui.sessions

import dev.inaki.app.ui.MainDispatcherRule
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.api.Agent
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Session
import dev.inaki.core.api.User
import dev.inaki.core.servers.CachedSession
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerError
import dev.inaki.core.servers.ServerPairing
import dev.inaki.core.servers.ServerResult
import dev.inaki.core.servers.ServerStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionsViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val casa = ServerView(
        Server("srv-1", "Casa", "https://a", null, ServerPairing("d", User("m", "M", "usuario"))),
        listOf(Agent("inaki", "Iñaki", null)),
        ServerStatus.ONLINE,
    )
    private val nuevo = ServerView(Server("srv-2", "Nuevo", "https://b", null, null), emptyList(), ServerStatus.UNPAIRED)
    private val session = Session("s1", "inaki", Session.KIND_PERSISTENT, "Compras", "2026-12-01T00:00:00+00:00", "2026-12-01T00:00:00+00:00")

    private val servers = MutableStateFlow<List<ServerView>?>(listOf(casa, nuevo))
    private val sessions = MutableStateFlow(listOf(CachedSession("srv-1", session)))

    private fun vm(
        refreshAll: suspend () -> Unit = {},
        create: suspend (String, String) -> ServerResult<CachedSession> = { s, _ -> ServerResult.Ok(CachedSession(s, session)) },
    ) = SessionsViewModel(servers, sessions, refreshAll, create)

    @Test
    fun `the state follows the cache, the filter and the query`() {
        val vm = vm()

        assertEquals(listOf("s1"), vm.state.value.sections.persistent.map { it.sessionId })
        assertEquals(OverallStatus.CONNECTED, vm.state.value.overall)

        vm.setQuery("nada")
        assertEquals(emptyList(), vm.state.value.sections.persistent)
        vm.setQuery("")
        vm.setFilter(SessionFilter.EPHEMERAL)
        assertEquals(emptyList(), vm.state.value.sections.persistent)
        assertEquals(SessionFilter.EPHEMERAL, vm.state.value.filter)
    }

    @Test
    fun `only paired servers with agents are offered for a new session`() {
        assertEquals(listOf("srv-1"), vm().state.value.targets.map { it.server.id })
    }

    @Test
    fun `refreshing shows progress until every server answered`() {
        val gate = CompletableDeferred<Unit>()
        val vm = vm(refreshAll = { gate.await() })

        vm.refresh()
        assertTrue(vm.state.value.refreshing)
        gate.complete(Unit)
        assertFalse(vm.state.value.refreshing)
    }

    @Test
    fun `creating a session opens it, a failure says the server could not be reached`() {
        var answer: ServerResult<CachedSession> = ServerResult.Ok(CachedSession("srv-1", session))
        val vm = vm(create = { _, _ -> answer })

        vm.create("srv-1", "inaki")
        assertEquals(CachedSession("srv-1", session), vm.state.value.opened)
        vm.openedHandled()
        assertNull(vm.state.value.opened)

        answer = ServerResult.Err(ServerError.Api(ApiResult.NetworkError(IOException())))
        vm.create("srv-1", "inaki")
        assertNull(vm.state.value.opened)
        assertTrue(vm.state.value.createFailed)
    }
}
