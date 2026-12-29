package dev.inaki.app.ui.sessions

import android.content.Context
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertCountEquals
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.R
import dev.inaki.app.data.view.SessionGrouping
import dev.inaki.app.ui.MainDispatcherRule
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.api.Agent
import dev.inaki.core.api.Session
import dev.inaki.core.api.User
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.servers.CachedSession
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerPairing
import dev.inaki.core.servers.ServerResult
import dev.inaki.core.servers.ServerStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** The session list's top bar: search, the library (media-library S5), the servers and the settings. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SessionsScreenTest {
    @get:Rule(order = 0)
    val main = MainDispatcherRule()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val casa = ServerView(
        Server("srv-1", "Casa", "https://a", null, ServerPairing("d", User("m", "M", "usuario"))),
        listOf(Agent("inaki", "Iñaki", null)),
        ServerStatus.ONLINE,
    )
    private val session = Session("s1", "inaki", Session.KIND_PERSISTENT, "Compras", "2026-12-01T00:00:00+00:00", "2026-12-01T00:00:00+00:00")

    private fun vm(last: String? = null) = SessionsViewModel(
        MutableStateFlow(listOf(casa)),
        MutableStateFlow(listOf(CachedSession("srv-1", session))),
        {},
        { s, _ -> ServerResult.Ok(CachedSession(s, session)) },
        MutableStateFlow(emptyList()),
        { _, _ -> error("not used") },
        { s, _, _ -> ServerResult.Ok(CachedSession(s, session)) },
        { _, _, _ -> ServerResult.Ok(Unit) },
        libraryServer = flowOf(last),
    )

    private fun str(id: Int) = context.getString(id)

    @Test
    fun `the top bar keeps search, servers and settings, with the library between search and servers`() {
        var servers = 0
        var settings = 0
        val opened = mutableListOf<String>()
        compose.setContent {
            SessionsScreen(vm(), { _, _, _ -> }, { _, _ -> }, onServers = { servers++ }, onSettings = { settings++ }, onLibrary = { opened += it })
        }
        compose.waitForIdle()

        compose.onNodeWithContentDescription(str(R.string.search_open)).assertExists()
        compose.onNodeWithContentDescription(str(R.string.library_title)).performClick()
        assertEquals(listOf("srv-1"), opened)
        compose.onNodeWithContentDescription(str(R.string.settings_title)).performClick()
        assertEquals(1, settings)
        compose.onNode(hasContentDescription(str(R.string.open_servers), substring = true)).performClick()
        assertEquals(1, servers)

        // Search still folds out and in.
        compose.onNodeWithContentDescription(str(R.string.search_open)).performClick()
        compose.onNodeWithContentDescription(str(R.string.search_close)).assertExists()
    }

    @Test
    fun `without a library handler there is no library icon`() {
        compose.setContent { SessionsScreen(vm(), { _, _, _ -> }, { _, _ -> }, onServers = {}) }
        compose.waitForIdle()

        compose.onAllNodesWithContentDescription(str(R.string.library_title)).assertCountEquals(0)
    }

    /** By agent: one tab per agent; inside it, only that agent's sessions, without its name repeated. */
    @Test
    fun `grouped by agent each agent has a tab and its rows drop the agent name`() {
        val oficina = ServerView(
            Server("srv-3", "Oficina", "https://c", null, ServerPairing("d", User("m", "M", "usuario"))),
            listOf(Agent("max", "Max", null)),
            ServerStatus.OFFLINE,
        )
        val trip = Session("s4", "nora", Session.KIND_PERSISTENT, "Viaje", "2026-12-02T00:00:00+00:00", "2026-12-02T00:00:00+00:00")
        val vm = SessionsViewModel(
            MutableStateFlow(listOf(casa.copy(agents = casa.agents + Agent("nora", "Nora", null)), oficina)),
            MutableStateFlow(listOf(CachedSession("srv-1", session), CachedSession("srv-1", trip))),
            {},
            { s, _ -> ServerResult.Ok(CachedSession(s, session)) },
            MutableStateFlow(emptyList()),
            { _, _ -> error("not used") },
            { s, _, _ -> ServerResult.Ok(CachedSession(s, session)) },
            { _, _, _ -> ServerResult.Ok(Unit) },
            grouping = flowOf(SessionGrouping.AGENT),
        )
        val opened = mutableListOf<AgentKey>()
        compose.setContent { SessionsScreen(vm, { _, _, _ -> }, { _, _ -> }, onServers = {}, onOpenAgent = { opened += it }) }
        compose.waitForIdle()

        compose.onNodeWithText("Compras").assertExists()
        compose.onNodeWithContentDescription("Max").assertExists()
        // A tap on another tab only selects it; a tap on the tab on screen opens its agent's page.
        compose.onNodeWithContentDescription("Nora").performClick()
        compose.waitForIdle()
        assertEquals(emptyList(), opened)
        compose.onNodeWithContentDescription("Nora").performClick()
        assertEquals(listOf(AgentKey("srv-1", "nora")), opened)

        compose.onNodeWithText("Viaje").assertExists()
        compose.onNodeWithText("Compras").assertDoesNotExist()
        compose.onNodeWithText("Casa").assertExists()
        compose.onNodeWithText("Nora · Casa").assertDoesNotExist()
    }

    /** Server tabs: a tap on another tab selects it; a tap on the tab on screen opens the server's page. */
    @Test
    fun `a tap on the server tab on screen opens the server page`() {
        val oficina = ServerView(
            Server("srv-3", "Oficina", "https://c", null, ServerPairing("d", User("m", "M", "usuario"))),
            listOf(Agent("max", "Max", null)),
            ServerStatus.OFFLINE,
        )
        val vm = SessionsViewModel(
            MutableStateFlow(listOf(casa, oficina)),
            MutableStateFlow(listOf(CachedSession("srv-1", session))),
            {},
            { s, _ -> ServerResult.Ok(CachedSession(s, session)) },
            MutableStateFlow(emptyList()),
            { _, _ -> error("not used") },
            { s, _, _ -> ServerResult.Ok(CachedSession(s, session)) },
            { _, _, _ -> ServerResult.Ok(Unit) },
            grouping = flowOf(SessionGrouping.SERVER),
        )
        val opened = mutableListOf<String>()
        compose.setContent { SessionsScreen(vm, { _, _, _ -> }, { _, _ -> }, onServers = {}, onOpenServer = { opened += it }) }
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Oficina").performClick()
        compose.waitForIdle()
        assertEquals(emptyList(), opened)
        assertEquals("srv-3", vm.state.value.selectedServer)

        compose.onNodeWithContentDescription("Oficina").performClick()
        assertEquals(listOf("srv-3"), opened)
    }
}
