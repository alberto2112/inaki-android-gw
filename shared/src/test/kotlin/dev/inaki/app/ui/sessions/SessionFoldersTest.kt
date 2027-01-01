package dev.inaki.app.ui.sessions

import dev.inaki.app.data.folders.FolderBook
import dev.inaki.app.data.folders.FolderItem
import dev.inaki.app.data.folders.SessionFolder
import dev.inaki.app.data.view.SessionGrouping
import dev.inaki.app.ui.MainDispatcherRule
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.api.Agent
import dev.inaki.core.api.Session
import dev.inaki.core.api.User
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.ephemeral.Ephemeral
import dev.inaki.core.servers.CachedSession
import dev.inaki.core.servers.PendingUnread
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerPairing
import dev.inaki.core.servers.ServerResult
import dev.inaki.core.servers.ServerStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The folders of the sessions list (session-folders S2 to S6). */
class SessionFoldersTest {
    @get:Rule
    val main = MainDispatcherRule()

    private fun server(id: String, alias: String, vararg agents: String) = ServerView(
        Server(id, alias, "https://$id", null, ServerPairing("d", User("m", "M", "usuario"))),
        agents.map { Agent(it, it.replaceFirstChar(Char::uppercase), null) },
        ServerStatus.ONLINE,
    )

    private fun session(server: String, id: String, agent: String, day: Int, unread: Int = 0, kind: String = Session.KIND_PERSISTENT) =
        CachedSession(server, Session(id, agent, kind, "T-$id", "2026-12-01T00:00:00+00:00", "2026-12-%02dT00:00:00+00:00".format(day), unread))

    private val home = "home"
    private val work = "work"
    private val sessions = MutableStateFlow(
        listOf(
            session(home, "a", "atlas", 9, unread = 2),
            session(home, "b", "sage", 8, unread = 1),
            session(work, "c", "nova", 7, unread = 3),
            session(home, "d", "atlas", 6, unread = 4),
        ),
    )
    private val ephemerals = MutableStateFlow(listOf(Ephemeral(home, "e", "atlas", "T-e", null, 1, 1)))
    private val store = FakeFolders(
        FolderBook(
            listOf(SessionFolder(1, "Trip"), SessionFolder(2, "Lab", folded = true)),
            mapOf(
                FolderItem(home, "a") to 1,
                FolderItem(home, "b") to 1,
                FolderItem(work, "c") to 1,
                FolderItem(home, "e", ephemeral = true) to 1,
            ),
        ),
    )

    private val readHidden = MutableStateFlow(false)

    private fun vm(grouping: SessionGrouping = SessionGrouping.NONE, pending: List<PendingUnread> = emptyList()) = SessionsViewModel(
        MutableStateFlow(listOf(server(home, "Home", "atlas", "sage"), server(work, "Work", "nova"))),
        sessions,
        {},
        { _, _ -> error("not used") },
        ephemerals,
        { _, _ -> error("not used") },
        { _, _, _ -> error("not used") },
        { _, _, _ -> ServerResult.Ok(Unit) },
        flowOf(pending),
        grouping = flowOf(grouping),
        folders = store,
        readFoldersHidden = readHidden,
        saveReadFoldersHidden = { readHidden.value = it },
    )

    private fun ids(group: FolderGroup) = group.entries.map {
        when (it) {
            is ListEntry.Persistent -> it.row.sessionId
            is ListEntry.Temporary -> it.row.ephId
        }
    }

    @Test
    fun `ungrouped, a folder sums its persistent sessions and the rest stay outside`() {
        val state = vm().state.value

        val trip = state.folders.first()
        assertEquals(listOf("a", "b", "c"), ids(trip))
        assertEquals(6, trip.unread)
        assertEquals(4, trip.total)
        assertEquals(listOf("d"), state.sections.persistent.map { it.sessionId })
        // The tab still counts what is inside the folders.
        assertEquals(10, state.persistentUnread)
    }

    @Test
    fun `the ephemeral tab shows only the ephemerals of a folder, and no empty folder`() {
        val vm = vm()
        assertEquals(listOf("Trip", "Lab"), vm.state.value.folders.map { it.name })

        vm.selectKind(SessionKind.EPHEMERAL)
        assertEquals(listOf("Trip"), vm.state.value.folders.map { it.name })
        assertEquals(listOf("e"), ids(vm.state.value.folders.single()))
        assertEquals(emptyList(), vm.state.value.sections.ephemeral)
    }

    @Test
    fun `under a server tab a folder shows and sums only that server's sessions`() {
        val vm = vm(SessionGrouping.SERVER)
        val home = vm.state.value.folders.single()
        assertEquals(listOf("a", "b", "e"), ids(home))
        assertEquals(3 to 4, home.unread to home.total)

        vm.selectServer(work)
        val work = vm.state.value.folders.single()
        assertEquals(listOf("c"), ids(work))
        assertEquals(3, work.unread)
    }

    @Test
    fun `under an agent tab a folder with nothing of that agent is not there`() {
        val vm = vm(SessionGrouping.AGENT)
        assertEquals(listOf("a", "e"), ids(vm.state.value.folders.single()))

        store.book.update { it.copy(filed = it.filed - FolderItem(work, "c")) }
        vm.selectAgent(AgentKey(work, "nova"))
        assertEquals(emptyList(), vm.state.value.folders)
        assertEquals(listOf("c"), vm.state.value.sections.persistent.map { it.sessionId })
    }

    @Test
    fun `the inbox is never in a folder`() {
        sessions.update { it + session(home, "i", "atlas", 5, kind = Session.KIND_INBOX) }
        store.book.update { it.copy(filed = it.filed + (FolderItem(home, "i") to 1L)) }

        val state = vm().state.value
        assertEquals(listOf("i"), state.sections.inbox.map { it.sessionId })
        assertEquals(listOf("a", "b", "c"), ids(state.folders.first()))
        assertEquals(4, state.folders.first().total)
    }

    @Test
    fun `searching lists every session outside the folders`() {
        val vm = vm()
        vm.openSearch()

        assertEquals(emptyList(), vm.state.value.folders)
        assertEquals(listOf("a", "b", "c", "d"), vm.state.value.sections.persistent.map { it.sessionId })
        assertEquals("Trip", vm.state.value.book.folderOf(FolderItem(home, "a"))?.name)
    }

    @Test
    fun `a session filed but gone from the server does not count`() {
        sessions.update { all -> all.filterNot { it.session.id == "c" } }
        assertEquals(3, vm().state.value.folders.first().total)
    }

    @Test
    fun `a folder names its newest unread session and follows the marks`() {
        sessions.update { all -> all.map { if (it.session.id == "b") it else it.copy(session = it.session.copy(unread = 0)) } }
        assertEquals("b", (vm().state.value.folders.first().headline as ListEntry.Persistent).row.sessionId)

        // Marked read without network: the count is still the server's, the row is no longer bold.
        val marked = vm(pending = listOf(PendingUnread(home, "b", false))).state.value.folders.first()
        assertEquals(1, marked.unread)
        assertEquals(false, marked.shownUnread)
        assertEquals("a", (marked.headline as ListEntry.Persistent).row.sessionId)
    }

    @Test
    fun `the menus change the folders and close`() {
        val vm = vm()
        val d = FolderItem(home, "d")
        vm.openMenu(ListMenu.NewFolder(d))
        vm.createFolder(" Garden ", d)
        assertNull(vm.state.value.menu)
        assertEquals(listOf("Garden", "Trip", "Lab"), vm.state.value.folders.map { it.name })
        assertEquals(emptyList(), vm.state.value.sections.persistent)

        val garden = vm.state.value.folders.first()
        vm.toggleFolder(garden)
        assertTrue(vm.state.value.folders.first().folded)
        vm.moveTo(d, 2)
        assertEquals(listOf("d"), ids(vm.state.value.folders.last()))
        vm.renameFolder(2, "Homelab ")
        vm.moveFolderUp(2)
        assertEquals(listOf("Garden", "Homelab", "Trip"), vm.state.value.folders.map { it.name })
        vm.deleteFolder(2)
        assertEquals(listOf("d"), vm.state.value.sections.persistent.map { it.sessionId })
        vm.moveTo(FolderItem(home, "a"), null)
        assertEquals(listOf("a", "d"), vm.state.value.sections.persistent.map { it.sessionId })
    }

    /** A folder with nothing in the tab is not on screen, so moving up goes past it. */
    @Test
    fun `moving up under a tab skips the folders hidden there`() {
        store.book.value = FolderBook(
            listOf(SessionFolder(1, "Trip"), SessionFolder(2, "Hidden"), SessionFolder(3, "Lab")),
            mapOf(FolderItem(home, "a") to 1, FolderItem(work, "c") to 2, FolderItem(home, "d") to 3),
        )
        val vm = vm(SessionGrouping.SERVER)
        assertEquals(listOf("Trip", "Lab"), vm.state.value.folders.map { it.name })

        vm.moveFolderUp(3)
        assertEquals(listOf("Lab", "Trip"), vm.state.value.folders.map { it.name })
        assertEquals(listOf("Lab", "Trip", "Hidden"), store.book.value.folders.map { it.name })

        vm.moveFolderUp(3)
        assertEquals(listOf("Lab", "Trip"), vm.state.value.folders.map { it.name })
    }

    @Test
    fun `the first folder on screen has none above, even with a hidden one before it`() {
        store.book.value = FolderBook(
            listOf(SessionFolder(1, "Hidden"), SessionFolder(2, "Lab")),
            mapOf(FolderItem(work, "c") to 1, FolderItem(home, "d") to 2),
        )
        assertNull(vm(SessionGrouping.SERVER).state.value.folderAbove(2))
        assertEquals("Hidden", vm().state.value.folderAbove(2)?.name)
    }

    private fun SessionsViewModel.shown() = state.value.shownFolders.map { it.name }

    @Test
    fun `with the read folders hidden only those with something unread are shown, until they come back`() {
        val vm = vm()
        assertEquals(listOf("Trip", "Lab"), vm.shown())

        vm.toggleReadFolders()
        assertEquals(listOf("Trip"), vm.shown())
        assertEquals(1, vm.state.value.readFolders)
        assertTrue(readHidden.value)

        // What arrives brings its folder back, and reading it all takes it away.
        vm.moveTo(FolderItem(home, "d"), 2)
        assertEquals(listOf("Trip", "Lab"), vm.shown())
        sessions.update { all -> all.map { it.copy(session = it.session.copy(unread = 0)) } }
        assertEquals(emptyList(), vm.shown())
        assertEquals(2, vm.state.value.readFolders)

        vm.toggleReadFolders()
        assertEquals(listOf("Trip", "Lab"), vm.shown())
    }

    @Test
    fun `a folder marked unread without a count is shown with the read ones hidden`() {
        readHidden.value = true
        sessions.update { all -> all.map { it.copy(session = it.session.copy(unread = 0)) } }
        assertEquals(listOf("Trip"), vm(pending = listOf(PendingUnread(home, "b", true))).shown())
    }

    @Test
    fun `moving up goes past the read folders that are hidden`() {
        store.book.value = FolderBook(
            listOf(SessionFolder(1, "Trip"), SessionFolder(2, "Read"), SessionFolder(3, "Lab")),
            mapOf(FolderItem(home, "a") to 1, FolderItem(home, "d") to 3),
        )
        readHidden.value = true
        val vm = vm()

        vm.moveFolderUp(3)
        assertEquals(listOf("Lab", "Trip", "Read"), store.book.value.folders.map { it.name })
        assertNull(vm.state.value.folderAbove(3))
    }
}
