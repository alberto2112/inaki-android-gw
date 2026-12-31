package dev.inaki.app.ui.sessions

import dev.inaki.app.data.view.SessionGrouping
import dev.inaki.app.ui.MainDispatcherRule
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.api.Agent
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Session
import dev.inaki.core.api.User
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.ephemeral.Ephemeral
import dev.inaki.core.servers.CachedSession
import dev.inaki.core.servers.PendingUnread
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
        createEphemeral: suspend (String, String) -> Ephemeral = { s, a -> Ephemeral(s, "aaaaaaaa", a, null, null, 1, 1) },
        rename: suspend (String, String, String) -> ServerResult<CachedSession> = { s, _, t -> ServerResult.Ok(CachedSession(s, session.copy(title = t))) },
        setUnread: suspend (String, String, Boolean) -> ServerResult<Unit> = { _, _, _ -> ServerResult.Ok(Unit) },
    ) = SessionsViewModel(servers, sessions, refreshAll, create, ephemerals, createEphemeral, rename, setUnread, pendingUnreads)

    private val pendingUnreads = MutableStateFlow<List<PendingUnread>>(emptyList())

    private val ephemerals = MutableStateFlow(listOf(Ephemeral("srv-1", "bbbbbbbb", "inaki", "Analítica", null, 1, 1)))

    /** S9: an ephemeral is created on this device only and opened at once. */
    @Test
    fun `creating an ephemeral opens it`() {
        val made = mutableListOf<Pair<String, String>>()
        val vm = vm(createEphemeral = { s, a -> made += s to a; Ephemeral(s, "aaaaaaaa", a, null, null, 1, 1) })

        vm.createEphemeral("srv-1", "inaki")

        assertEquals(listOf("srv-1" to "inaki"), made)
        assertEquals("aaaaaaaa", vm.state.value.openedEphemeral?.ephId)
        vm.openedHandled()
        assertNull(vm.state.value.openedEphemeral)
    }

    /** S9: the screen lists this device's ephemerals. */
    @Test
    fun `the ephemerals of this device are listed`() {
        assertEquals(listOf("bbbbbbbb"), vm().state.value.sections.ephemeral.map { it.ephId })
    }

    @Test
    fun `the state follows the cache, the filter and the query`() {
        val vm = vm()

        assertEquals(listOf("s1"), vm.state.value.sections.persistent.map { it.sessionId })
        assertEquals(OverallStatus.CONNECTED, vm.state.value.overall)

        vm.setQuery("nada")
        assertEquals(emptyList(), vm.state.value.sections.persistent)
    }

    /** The filter applies with servers in tabs; without them the kind tabs replace it (chat-list-cards S3). */
    @Test
    fun `with servers in tabs the filter hides the other kinds`() {
        val vm = tabbed()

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

    /** The sheet starts a session with one tap: a second one before the answer must not start another. */
    @Test
    fun `only one session is created at a time`() {
        val gate = CompletableDeferred<ServerResult<CachedSession>>()
        var asked = 0
        val vm = vm(create = { _, _ -> asked++; gate.await() })

        vm.create("srv-1", "inaki")
        vm.create("srv-1", "inaki")
        vm.createEphemeral("srv-1", "inaki")
        assertEquals(1, asked)
        assertTrue(vm.state.value.creating)
        assertNull(vm.state.value.openedEphemeral)

        gate.complete(ServerResult.Err(ServerError.Api(ApiResult.NetworkError(IOException()))))
        assertFalse(vm.state.value.creating)
        vm.create("srv-1", "inaki")
        assertEquals(2, asked)
    }

    @Test
    fun `renaming a session asks for the title, sends it and closes the dialog`() {
        val renamed = mutableListOf<Triple<String, String, String>>()
        val vm = vm(rename = { s, id, t -> renamed += Triple(s, id, t); ServerResult.Ok(CachedSession(s, session.copy(title = t))) })
        val row = vm.state.value.sections.persistent.single()

        vm.askRename(row)
        assertEquals(row, vm.state.value.renaming)

        vm.confirmRename("Viaje")

        assertEquals(listOf(Triple("srv-1", "s1", "Viaje")), renamed)
        assertNull(vm.state.value.renaming)
        assertFalse(vm.state.value.renameFailed)
    }

    @Test
    fun `a rename that fails closes the dialog and says so`() {
        val vm = vm(rename = { _, _, _ -> ServerResult.Err(ServerError.Api(ApiResult.NetworkError(IOException()))) })

        vm.askRename(vm.state.value.sections.persistent.single())
        vm.confirmRename("Viaje")

        assertNull(vm.state.value.renaming)
        assertTrue(vm.state.value.renameFailed)
    }

    @Test
    fun `dismissing the rename sends nothing`() {
        var asked = false
        val vm = vm(rename = { s, _, _ -> asked = true; ServerResult.Ok(CachedSession(s, session)) })

        vm.askRename(vm.state.value.sections.persistent.single())
        vm.dismissRename()

        assertNull(vm.state.value.renaming)
        assertFalse(asked)
    }

    @Test
    fun `swiping a read session marks it unread and an unread one read`() {
        val sent = mutableListOf<Triple<String, String, Boolean>>()
        val vm = vm(setUnread = { s, id, u -> sent += Triple(s, id, u); ServerResult.Ok(Unit) })

        vm.toggleUnread(vm.state.value.sections.persistent.single())
        sessions.value = listOf(CachedSession("srv-1", session.copy(unread = 2)))
        vm.toggleUnread(vm.state.value.sections.persistent.single())

        assertEquals(listOf(Triple("srv-1", "s1", true), Triple("srv-1", "s1", false)), sent)
        assertFalse(vm.state.value.unreadFailed)
    }

    @Test
    fun `a refused mark says so`() {
        val vm = vm(setUnread = { _, _, _ -> ServerResult.Err(ServerError.NotFound) })

        vm.toggleUnread(vm.state.value.sections.persistent.single())

        assertTrue(vm.state.value.unreadFailed)
    }

    @Test
    fun `while the server has not answered the row is marked in progress and a second swipe is ignored`() {
        val answer = CompletableDeferred<ServerResult<Unit>>()
        var asked = 0
        val vm = vm(setUnread = { _, _, _ -> asked++; answer.await() })
        val row = vm.state.value.sections.persistent.single()

        vm.toggleUnread(row)
        val sending = vm.state.value.sections.persistent.single()
        assertTrue(sending.shownUnread)
        assertTrue(sending.confirming)
        assertTrue(sending.sending)
        assertEquals(0, sending.unread)
        vm.toggleUnread(sending)
        assertEquals(1, asked)

        answer.complete(ServerResult.Ok(Unit))
        assertFalse(vm.state.value.sections.persistent.single().confirming)
    }

    @Test
    fun `a mark waiting for network shows bold and a spinner over the server's count, and can be undone`() {
        val sent = mutableListOf<Boolean>()
        val vm = vm(setUnread = { _, _, u -> sent += u; ServerResult.Ok(Unit) })
        pendingUnreads.value = listOf(PendingUnread("srv-1", "s1", true))

        val row = vm.state.value.sections.persistent.single()
        assertTrue(row.shownUnread)
        assertTrue(row.confirming)
        assertFalse(row.sending)
        assertEquals(0, row.unread)

        vm.toggleUnread(row)
        assertEquals(listOf(false), sent)
    }

    // server-tabs

    private val oficina = ServerView(
        Server("srv-3", "Oficina", "https://c", null, ServerPairing("d", User("m", "M", "usuario"))),
        listOf(Agent("inaki", "Iñaki", null)),
        ServerStatus.OFFLINE,
    )
    private val work = Session("s3", "inaki", Session.KIND_PERSISTENT, "Informe", "2026-12-01T00:00:00+00:00", "2026-12-01T00:00:00+00:00", unread = 2)

    private val serverOrder = MutableStateFlow<List<String>>(emptyList())

    /** While there is one, the orders wait for it to be saved. */
    private var saving: CompletableDeferred<Unit>? = null

    private fun tabbed(inTabs: Boolean = true): SessionsViewModel {
        servers.value = listOf(casa, oficina)
        sessions.value = listOf(CachedSession("srv-1", session), CachedSession("srv-3", work))
        return SessionsViewModel(
            servers, sessions, {}, { s, _ -> ServerResult.Ok(CachedSession(s, session)) }, ephemerals,
            { s, a -> Ephemeral(s, "aaaaaaaa", a, null, null, 1, 1) },
            { s, _, t -> ServerResult.Ok(CachedSession(s, session.copy(title = t))) },
            { _, _, _ -> ServerResult.Ok(Unit) }, pendingUnreads, MutableStateFlow(if (inTabs) SessionGrouping.SERVER else SessionGrouping.NONE),
            serverOrder, { saving?.await(); serverOrder.value = it },
        )
    }

    private val playa = ServerView(
        Server("srv-5", "Playa", "https://d", null, ServerPairing("d", User("m", "M", "usuario"))),
        listOf(Agent("inaki", "Iñaki", null)),
        ServerStatus.ONLINE,
    )

    /** Tab order: the saved order wins, and the first tab is the one chosen by default. */
    @Test
    fun `tabs follow the saved server order`() {
        serverOrder.value = listOf("srv-3", "srv-1")
        val vm = tabbed()

        assertEquals(listOf("Oficina", "Casa"), vm.state.value.tabs.map { it.alias })
        assertEquals("srv-3", vm.state.value.selectedServer)
    }

    /** Tab order: a server the saved order does not know yet goes last, until the user moves it. */
    @Test
    fun `a new server goes after the ordered ones`() {
        serverOrder.value = listOf("srv-3", "srv-1")
        val vm = tabbed()

        servers.value = listOf(playa, casa, oficina)

        assertEquals(listOf("Oficina", "Casa", "Playa"), vm.state.value.tabs.map { it.alias })
    }

    /** Tab order: dropping a tab saves the whole order, new servers included. */
    @Test
    fun `moving a tab saves the new order`() {
        serverOrder.value = listOf("srv-3")
        val vm = tabbed()
        servers.value = listOf(casa, oficina, playa)

        vm.moveServer("srv-5", 0)

        assertEquals(listOf("srv-5", "srv-3", "srv-1"), serverOrder.value)
        assertEquals(listOf("Playa", "Oficina", "Casa"), vm.state.value.tabs.map { it.alias })
    }

    /** Tab order: keeping it may take a moment, and the next tab is moved from what the person sees. */
    @Test
    fun `a tab moved while the last order is being saved starts from that one`() {
        val vm = tabbed()
        servers.value = listOf(casa, oficina, playa)
        saving = CompletableDeferred()

        vm.moveServer("srv-1", 2)
        vm.moveServer("srv-5", 0)
        saving!!.complete(Unit)

        assertEquals(listOf("srv-5", "srv-3", "srv-1"), serverOrder.value)
    }

    /** Tab order: with the switch off the list does not depend on it, and nothing moves. */
    @Test
    fun `without tabs moving does nothing`() {
        val vm = tabbed(inTabs = false)

        vm.moveServer("srv-3", 0)

        assertEquals(emptyList(), serverOrder.value)
    }

    /** S1: with the switch off the list is today's one, every server mixed. */
    @Test
    fun `with the switch off there are no tabs and every server is listed`() {
        val state = tabbed(inTabs = false).state.value

        assertEquals(emptyList(), state.tabs)
        assertNull(state.selectedServer)
        assertTrue(state.serverAvatars)
        assertEquals(listOf("s1", "s3"), state.sections.persistent.map { it.sessionId })
        assertEquals(listOf("Casa", "Oficina"), state.sections.persistent.map { it.serverAlias })
    }

    /** S2: one tab per server, the first one chosen, its rows only and without the alias. */
    @Test
    fun `with the switch on each server gets a tab showing only its sessions`() {
        val vm = tabbed()

        val state = vm.state.value
        assertEquals(listOf("Casa", "Oficina"), state.tabs.map { it.alias })
        assertEquals(listOf(ServerStatus.ONLINE, ServerStatus.OFFLINE), state.tabs.map { it.status })
        assertEquals(listOf(false, true), state.tabs.map { it.unread })
        assertEquals("srv-1", state.selectedServer)
        assertEquals(listOf("s1"), state.sections.persistent.map { it.sessionId })
        // Inside a server's tab rows keep their agent's avatar, as in the ungrouped list.
        assertTrue(state.serverAvatars)
        assertTrue(state.showAgent)
        assertEquals(emptyList(), state.agentTabs)
        assertEquals(listOf<String?>(null), state.sections.persistent.map { it.serverAlias })
        assertEquals(listOf("bbbbbbbb"), state.sections.ephemeral.map { it.ephId })

        vm.selectServer("srv-3")
        assertEquals(listOf("s3"), vm.state.value.sections.persistent.map { it.sessionId })
        assertEquals(listOf("s1", "s3"), vm.state.value.all.persistent.map { it.sessionId })
        assertEquals(listOf("bbbbbbbb"), vm.state.value.all.ephemeral.map { it.ephId })
        assertEquals(emptyList(), vm.state.value.sections.ephemeral)
        assertEquals("srv-3", vm.state.value.targets.first().server.id)
        assertEquals(listOf<String?>("Oficina", "Casa"), vm.state.value.newSession.sections.map { it.title })
    }

    /** chat-list-cards S5: each server tab counts its unread messages. */
    @Test
    fun `server tabs count their unread messages`() {
        val state = tabbed().state.value

        assertEquals(listOf(0, 2), state.tabs.map { it.count })
        assertFalse(state.byKind)
    }

    /** chat-list-cards S3, S4: without server tabs, two tabs by kind with their unread counts; the filter steps aside. */
    @Test
    fun `with the switch off the list splits by kind, counts unread and folds the inbox`() {
        val vm = tabbed(inTabs = false)
        vm.setFilter(SessionFilter.EPHEMERAL)

        val state = vm.state.value
        assertTrue(state.byKind)
        assertEquals(SessionKind.PERSISTENT, state.kind)
        assertEquals(2, state.persistentUnread)
        assertEquals(listOf("s1", "s3"), state.sections.persistent.map { it.sessionId })
        assertEquals(listOf("bbbbbbbb"), state.sections.ephemeral.map { it.ephId })

        vm.selectKind(SessionKind.EPHEMERAL)
        assertEquals(SessionKind.EPHEMERAL, vm.state.value.kind)

        assertFalse(vm.state.value.inboxFolded)
        vm.toggleInbox()
        assertTrue(vm.state.value.inboxFolded)
    }

    /** chat-list-cards S7: with the switch on, rows carry their last message; off, they do not. */
    @Test
    fun `the last message preview follows its switch`() {
        val preview = MutableStateFlow(false)
        val last = MutableStateFlow(mapOf(("srv-1" to "s1") to dev.inaki.core.api.Message(4, "assistant", "lista hecha", null)))
        val lastEphemeral = MutableStateFlow(mapOf(("srv-1" to "bbbbbbbb") to dev.inaki.core.api.Message(null, "user", "una duda", null)))
        val vm = SessionsViewModel(
            servers, sessions, {}, { s, _ -> ServerResult.Ok(CachedSession(s, session)) }, ephemerals,
            { s, a -> Ephemeral(s, "aaaaaaaa", a, null, null, 1, 1) },
            { s, _, t -> ServerResult.Ok(CachedSession(s, session.copy(title = t))) },
            { _, _, _ -> ServerResult.Ok(Unit) },
            lastMessagePreview = preview, lastMessages = last, lastEphemeralMessages = lastEphemeral,
        )

        assertNull(vm.state.value.sections.persistent.single().lastMessage)
        assertNull(vm.state.value.sections.ephemeral.single().lastMessage)

        preview.value = true
        assertEquals("lista hecha", vm.state.value.sections.persistent.single().lastMessage?.content)
        assertEquals("una duda", vm.state.value.sections.ephemeral.single().lastMessage?.content)
    }

    /** S2: a chosen server that goes away falls back to the first tab. */
    @Test
    fun `a removed server's tab falls back to the first one`() {
        val vm = tabbed()
        vm.selectServer("srv-3")

        servers.value = listOf(casa, oficina.copy(server = oficina.server.copy(id = "srv-4")))

        assertEquals("srv-1", vm.state.value.selectedServer)
    }

    /** S2: a single server needs no tab bar. */
    @Test
    fun `a single server shows no tabs`() {
        val vm = tabbed()
        servers.value = listOf(casa)

        assertEquals(emptyList(), vm.state.value.tabs)
        assertNull(vm.state.value.selectedServer)
    }

    /** S3, S4: the search spans every server, and folding it away forgets the query and the filter. */
    @Test
    fun `searching hides the tabs and spans every server, closing it resets query and filter`() {
        val vm = tabbed()

        vm.openSearch()
        vm.setQuery("inf")
        vm.setFilter(SessionFilter.PERSISTENT)
        assertTrue(vm.state.value.searching)
        assertEquals(emptyList(), vm.state.value.tabs)
        assertEquals(listOf("s3"), vm.state.value.sections.persistent.map { it.sessionId })
        assertEquals(listOf<String?>("Oficina"), vm.state.value.sections.persistent.map { it.serverAlias })

        vm.closeSearch()
        val state = vm.state.value
        assertFalse(state.searching)
        assertEquals("", state.query)
        assertEquals(SessionFilter.ALL, state.filter)
        assertEquals(listOf("Casa", "Oficina"), state.tabs.map { it.alias })
        assertEquals(listOf("s1"), state.sections.persistent.map { it.sessionId })
    }

    // media-library S5: the library icon opens the selected tab's server, else the last one used.

    private val lastLibraryServer = MutableStateFlow<String?>(null)

    private fun withLibrary(inTabs: Boolean): SessionsViewModel {
        servers.value = listOf(casa, oficina)
        sessions.value = listOf(CachedSession("srv-1", session), CachedSession("srv-3", work))
        return SessionsViewModel(
            servers, sessions, {}, { s, _ -> ServerResult.Ok(CachedSession(s, session)) }, ephemerals,
            { s, a -> Ephemeral(s, "aaaaaaaa", a, null, null, 1, 1) },
            { s, _, t -> ServerResult.Ok(CachedSession(s, session.copy(title = t))) },
            { _, _, _ -> ServerResult.Ok(Unit) }, pendingUnreads, MutableStateFlow(if (inTabs) SessionGrouping.SERVER else SessionGrouping.NONE),
            serverOrder, { saving?.await(); serverOrder.value = it },
            libraryServer = lastLibraryServer,
        )
    }

    @Test
    fun `with server tabs the library opens the server of the selected tab`() {
        lastLibraryServer.value = "srv-1"
        val vm = withLibrary(inTabs = true)

        vm.selectServer("srv-3")

        assertEquals("srv-3", vm.state.value.libraryServer)
    }

    @Test
    fun `without server tabs the library opens the last server used`() {
        lastLibraryServer.value = "srv-3"

        assertEquals("srv-3", withLibrary(inTabs = false).state.value.libraryServer)
    }

    @Test
    fun `the first time the library opens the first paired server`() {
        lastLibraryServer.value = null

        assertEquals("srv-1", withLibrary(inTabs = false).state.value.libraryServer)
    }

    @Test
    fun `a last server that is gone falls back to the first paired one`() {
        lastLibraryServer.value = "removed"

        assertEquals("srv-1", withLibrary(inTabs = false).state.value.libraryServer)
    }

    @Test
    fun `without a paired server there is no library to open`() {
        servers.value = listOf(nuevo)

        assertNull(vm().state.value.libraryServer)
    }

    private val agentOrder = MutableStateFlow<List<AgentKey>>(emptyList())

    /** Casa with Iñaki and Nora, Oficina with another Iñaki: three agent tabs. */
    private fun byAgent(): SessionsViewModel {
        val nora = Session("s4", "nora", Session.KIND_PERSISTENT, "Viaje", "2026-12-02T00:00:00+00:00", "2026-12-02T00:00:00+00:00", unread = 1)
        servers.value = listOf(casa.copy(agents = casa.agents + Agent("nora", "Nora", null)), oficina)
        sessions.value = listOf(CachedSession("srv-1", session), CachedSession("srv-1", nora), CachedSession("srv-3", work))
        return SessionsViewModel(
            servers, sessions, {}, { s, _ -> ServerResult.Ok(CachedSession(s, session)) }, ephemerals,
            { s, a -> Ephemeral(s, "aaaaaaaa", a, null, null, 1, 1) },
            { s, _, t -> ServerResult.Ok(CachedSession(s, session.copy(title = t))) },
            { _, _, _ -> ServerResult.Ok(Unit) }, pendingUnreads, MutableStateFlow(SessionGrouping.AGENT),
            serverOrder, { saving?.await(); serverOrder.value = it },
            agentOrder, { saving?.await(); agentOrder.value = it },
        )
    }

    /** By agent: one tab per agent of every server, with its server's status and unread count. */
    @Test
    fun `by agent each agent gets a tab with its status and count`() {
        val state = byAgent().state.value

        assertEquals(listOf("Iñaki · Casa", "Nora", "Iñaki · Oficina"), state.agentTabs.map { it.label })
        assertEquals(listOf(ServerStatus.ONLINE, ServerStatus.ONLINE, ServerStatus.OFFLINE), state.agentTabs.map { it.status })
        assertEquals(listOf(0, 1, 2), state.agentTabs.map { it.count })
        assertEquals(listOf(false, true, true), state.agentTabs.map { it.unread })
        assertEquals(emptyList(), state.tabs)
        assertFalse(state.byKind)
    }

    /** By agent: the tab shows only that agent's rows, without avatars or the agent's name. */
    @Test
    fun `an agent tab lists only its agent's sessions without avatars`() {
        val vm = byAgent()

        val first = vm.state.value
        assertEquals(AgentKey("srv-1", "inaki"), first.selectedAgent)
        assertEquals(listOf("s1"), first.sections.persistent.map { it.sessionId })
        assertEquals(listOf("bbbbbbbb"), first.sections.ephemeral.map { it.ephId })
        assertFalse(first.serverAvatars)
        assertFalse(first.showAgent)

        vm.selectAgent(AgentKey("srv-3", "inaki"))
        val other = vm.state.value
        assertEquals(listOf("s3"), other.sections.persistent.map { it.sessionId })
        assertEquals(emptyList(), other.sections.ephemeral)
        assertEquals("srv-3", other.targets.first().server.id)
        assertEquals("srv-3", other.libraryServer)
        assertEquals(AgentKey("srv-3", "inaki"), other.newSession.featured?.key)

        // The tab's own agent, not the first one of its server.
        vm.selectAgent(AgentKey("srv-1", "nora"))
        assertEquals(AgentKey("srv-1", "nora"), vm.state.value.newSession.featured?.key)
    }

    /** By agent: a search spans every agent, so the tabs step aside and rows show who answers. */
    @Test
    fun `searching by agent drops the agent tabs`() {
        val vm = byAgent()
        vm.openSearch()

        val state = vm.state.value
        assertEquals(emptyList(), state.agentTabs)
        assertTrue(state.serverAvatars)
        assertTrue(state.showAgent)
        assertEquals(listOf("s1", "s4", "s3"), state.sections.persistent.map { it.sessionId })
    }

    /** By agent: the saved order wins and dropping a tab saves the whole order. */
    @Test
    fun `agent tabs follow and save their own order`() {
        agentOrder.value = listOf(AgentKey("srv-3", "inaki"))
        val vm = byAgent()
        assertEquals(listOf("Iñaki · Oficina", "Iñaki · Casa", "Nora"), vm.state.value.agentTabs.map { it.label })

        vm.moveAgent(AgentKey("srv-1", "nora"), 0)

        assertEquals(listOf(AgentKey("srv-1", "nora"), AgentKey("srv-3", "inaki"), AgentKey("srv-1", "inaki")), agentOrder.value)
        assertEquals(emptyList(), serverOrder.value)
    }

    /** By agent: the same as with the servers, while the last order is being saved. */
    @Test
    fun `an agent tab moved while the last order is being saved starts from that one`() {
        val (home, nora, office) = listOf(AgentKey("srv-1", "inaki"), AgentKey("srv-1", "nora"), AgentKey("srv-3", "inaki"))
        agentOrder.value = listOf(home, nora, office)
        val vm = byAgent()
        saving = CompletableDeferred()

        vm.moveAgent(home, 2)
        vm.moveAgent(office, 0)
        saving!!.complete(Unit)

        assertEquals(listOf(office, nora, home), agentOrder.value)

        // Once saved, what counts is what is kept, also if it was changed somewhere else.
        agentOrder.value = listOf(home, nora, office)
        vm.moveAgent(office, 1)
        assertEquals(listOf(home, office, nora), agentOrder.value)
    }
}
