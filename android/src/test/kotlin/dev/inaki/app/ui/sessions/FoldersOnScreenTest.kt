package dev.inaki.app.ui.sessions

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import dev.inaki.app.data.folders.FolderBook
import dev.inaki.app.data.folders.FolderItem
import dev.inaki.app.data.folders.SessionFolder
import dev.inaki.app.data.view.FolderStyle
import dev.inaki.app.data.view.ListStyle
import dev.inaki.app.data.view.SessionGrouping
import dev.inaki.app.ui.MainDispatcherRule
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.api.Agent
import dev.inaki.core.api.Session
import dev.inaki.core.api.User
import dev.inaki.core.ephemeral.Ephemeral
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
import kotlin.test.assertTrue
import dev.inaki.core.devicetools.ListenedSession
import dev.inaki.core.devicetools.SmsRenewal
import dev.inaki.core.devicetools.SmsSubscription
import java.time.Instant
import androidx.compose.ui.test.onAllNodesWithContentDescription

/** The folders drawn in the sessions list, and their menus (session-folders S2 to S7). */
@RunWith(RobolectricTestRunner::class)
// Narrow on purpose: with a wider screen, Robolectric never settles once a dialog focuses its text field.
@Config(sdk = [35], qualifiers = "w320dp-h891dp")
class FoldersOnScreenTest {
    @get:Rule(order = 0)
    val main = MainDispatcherRule()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private fun server(id: String, alias: String, vararg agents: String) = ServerView(
        Server(id, alias, "https://$id", null, ServerPairing("d", User("m", "M", "usuario"))),
        agents.map { Agent(it, it.replaceFirstChar(Char::uppercase), null) },
        ServerStatus.ONLINE,
    )

    private fun session(server: String, id: String, agent: String, title: String, day: Int, unread: Int = 0, kind: String = Session.KIND_PERSISTENT, working: Boolean = false) =
        CachedSession(server, Session(id, agent, kind, title, "2026-12-01T00:00:00+00:00", "2026-12-%02dT00:00:00+00:00".format(day), unread, working))

    private val store = FakeFolders(
        FolderBook(
            listOf(SessionFolder(1, "Trip"), SessionFolder(2, "Lab", folded = true)),
            mapOf(
                FolderItem("home", "a") to 1,
                FolderItem("home", "b") to 1,
                FolderItem("work", "c") to 1,
                FolderItem("home", "e", ephemeral = true) to 1,
                FolderItem("home", "f") to 2,
            ),
        ),
    )

    private var working = false
    private val readHidden = MutableStateFlow(false)
    private val subscriptions = MutableStateFlow<List<ListenedSession>>(emptyList())
    private val renewed = mutableListOf<String>()
    private var renewal: SmsRenewal = SmsRenewal.Until(Instant.parse("2027-01-05T12:00:00Z"))

    private fun listen(session: String, active: Boolean) = ListenedSession(
        SmsSubscription("home", session, "atlas", "Atlas", "600", "Isabelle", "x", 24, Instant.parse("2026-12-28T12:00:00Z")), active,
    )

    private fun vm(grouping: SessionGrouping) = SessionsViewModel(
        MutableStateFlow(listOf(server("home", "Home", "atlas", "sage"), server("work", "Work", "nova"))),
        MutableStateFlow(
            listOf(
                session("home", "i", "atlas", "Inbox", 10, kind = Session.KIND_INBOX),
                session("home", "a", "atlas", "Flights", 9, unread = if (working) 0 else 2),
                session("home", "b", "sage", "Hotels", 8, working = working),
                session("work", "c", "nova", "Budget", 7, unread = if (working) 0 else 3),
                session("home", "f", "sage", "Router", 6, unread = 1),
                session("home", "d", "atlas", "Groceries", 5),
            ),
        ),
        {},
        { _, _ -> error("not used") },
        MutableStateFlow(listOf(Ephemeral("home", "e", "atlas", "Lab results", null, 1, 1))),
        { _, _ -> error("not used") },
        { s, _, _ -> ServerResult.Ok(session(s, "a", "atlas", "x", 1)) },
        { _, _, _ -> ServerResult.Ok(Unit) },
        grouping = flowOf(grouping),
        folders = store,
        subscriptions = subscriptions,
        renewSms = { _, id -> renewed += id; renewal },
        readFoldersHidden = readHidden,
        saveReadFoldersHidden = { readHidden.value = it },
    )

    private val opened = mutableListOf<String>()

    private fun show(
        grouping: SessionGrouping = SessionGrouping.NONE,
        style: FolderStyle = FolderStyle.THREAD,
        list: ListStyle = ListStyle.CARDS,
    ) = vm(grouping).also { vm ->
        compose.setContent {
            SessionsScreen(vm, { _, id, _ -> opened += id }, { _, id -> opened += id }, onServers = {}, listStyle = list, folderStyle = style)
        }
        compose.waitForIdle()
    }

    private fun hold(text: String) {
        compose.onNodeWithText(text).performTouchInput { longClick() }
        compose.waitForIdle()
    }

    private fun tap(text: String) {
        compose.onNodeWithText(text).performClick()
        compose.waitForIdle()
    }

    private fun top(text: String) = compose.onNodeWithText(text).getUnclippedBoundsInRoot().top.value

    private fun foldsAndCounts(style: FolderStyle, list: ListStyle) {
        show(style = style, list = list)
        compose.onNodeWithText("3 of 4 sessions", substring = true).assertExists()
        compose.onNodeWithContentDescription("5 unread messages").assertExists()
        compose.onNodeWithText("Flights").assertExists()
        // Folded, a thread still names the session.
        if (style != FolderStyle.THREAD) compose.onNodeWithText("Router").assertDoesNotExist()
        assertTrue(top("Inbox") < top("Trip") && top("Trip") < top("Lab") && top("Lab") < top("Groceries"))

        tap("Trip")
        compose.onNodeWithText("Flights").assertDoesNotExist()
        compose.onNodeWithContentDescription("5 unread messages").assertExists()
        assertEquals(true, store.book.value.folders.first().folded)
        tap("Trip")
        tap("Flights")
        assertEquals(listOf("a"), opened)
    }

    @Test fun `a card folder folds and keeps its count`() = foldsAndCounts(FolderStyle.CARD, ListStyle.CARDS)

    @Test fun `a card folder works with airy rows`() = foldsAndCounts(FolderStyle.CARD, ListStyle.AIR)

    @Test fun `a header folder folds and keeps its count`() = foldsAndCounts(FolderStyle.HEADER, ListStyle.CARDS)

    @Test fun `a header folder works with airy rows`() = foldsAndCounts(FolderStyle.HEADER, ListStyle.AIR)

    @Test fun `a thread folder folds and keeps its count`() = foldsAndCounts(FolderStyle.THREAD, ListStyle.CARDS)

    @Test fun `a thread folder works with airy rows`() = foldsAndCounts(FolderStyle.THREAD, ListStyle.AIR)

    @Test
    fun `a folded thread names its newest unread session`() {
        show()
        tap("Trip")
        compose.onNodeWithText("Flights · 3 of 4").assertExists()
    }

    private fun hidesTheRead(style: FolderStyle, list: ListStyle) {
        // Folded, so that the line under the folders is within the screen.
        val folders = listOf(SessionFolder(1, "Trip", folded = true), SessionFolder(2, "Lab", folded = true), SessionFolder(3, "Chores"))
        store.book.value = FolderBook(folders, store.book.value.filed + (FolderItem("home", "d") to 3))
        show(style = style, list = list)
        assertTrue(top("Chores") < top("Hide read folders"))

        tap("Hide read folders")
        compose.onNodeWithText("Chores").assertDoesNotExist()
        compose.onNodeWithText("Groceries").assertDoesNotExist()
        compose.onNodeWithContentDescription("5 unread messages").assertExists()
        assertTrue(top("Trip") < top("Lab") && top("Lab") < top("1 more folder"))

        tap("1 more folder")
        compose.onNodeWithText("Chores").assertExists()
    }

    @Test fun `the read folders hide with cards`() = hidesTheRead(FolderStyle.THREAD, ListStyle.CARDS)

    @Test fun `the read folders hide with airy rows`() = hidesTheRead(FolderStyle.HEADER, ListStyle.AIR)

    @Test
    fun `with every folder unread there is nothing to hide, and with none the line says how many there are`() {
        show()
        compose.onNodeWithText("Hide read folders").assertDoesNotExist()

        readHidden.value = true
        store.book.value = FolderBook(listOf(SessionFolder(1, "Chores"), SessionFolder(2, "Empty")), mapOf(FolderItem("home", "d") to 1))
        compose.waitForIdle()
        compose.onNodeWithText("2 folders").assertExists()
    }

    private fun saysWorking(style: FolderStyle) {
        working = true
        show(style = style)
        tap("Trip")
        compose.onNodeWithText("3 of 4 sessions · Working…", substring = true).assertExists()
    }

    @Test fun `a folded card says its count and that it is working`() = saysWorking(FolderStyle.CARD)

    @Test fun `a folded header says its count and that it is working`() = saysWorking(FolderStyle.HEADER)

    @Test fun `a folded thread says its count and that it is working`() = saysWorking(FolderStyle.THREAD)

    @Test
    fun `under a server tab the folder mixes that server's sessions and ephemerals`() {
        show(SessionGrouping.SERVER)
        compose.onNodeWithText("3 of 4 sessions").assertExists()
        compose.onNodeWithText("Lab results").assertExists()
        compose.onNodeWithText("Budget").assertDoesNotExist()
        compose.onNodeWithContentDescription("2 unread messages").assertExists()
    }

    @Test
    fun `the session menu moves, marks and renames`() {
        val vm = show()
        hold("Groceries")
        compose.onNodeWithText("Mark as unread").assertExists()
        tap("Rename session")
        assertEquals("d", vm.state.value.renaming?.sessionId)
        vm.dismissRename()

        hold("Groceries")
        tap("Move to folder")
        compose.onNodeWithText("Take out of the folder").assertDoesNotExist()
        // The list behind has a "Lab" too: the option is the last one.
        compose.onAllNodesWithText("Lab").let { it[it.fetchSemanticsNodes().lastIndex] }.performClick()
        compose.waitForIdle()
        assertEquals(2L, store.book.value.filed[FolderItem("home", "d")])
    }

    @Test
    fun `a new folder is named, gets the session and goes on top`() {
        show()
        hold("Groceries")
        tap("Move to folder")
        tap("New folder")
        compose.onNodeWithText("Create and move").assertIsNotEnabled()
        compose.onNode(hasText("Name")).performTextInput("Garden")
        tap("Create and move")
        assertEquals(listOf("Garden", "Trip", "Lab"), store.book.value.folders.map { it.name })
        assertTrue(top("Garden") < top("Trip"))
    }

    /** folder-sync S3. */
    @Test
    fun `a new folder with the name of another is that one, and a renamed one cannot take it`() {
        show()
        hold("Groceries")
        tap("Move to folder")
        tap("New folder")
        compose.onNode(hasText("Name")).performTextInput("Trip")
        compose.onNodeWithText("There is already a folder with this name: it goes into that one.").assertExists()
        tap("Create and move")
        assertEquals(listOf("Trip", "Lab"), store.book.value.folders.map { it.name })

        hold("Lab")
        tap("Rename folder")
        compose.onNode(hasText("Lab") and hasSetTextAction()).performTextReplacement("Trip")
        compose.onNodeWithText("There is already a folder with this name.").assertExists()
        compose.onNodeWithText("Save").assertIsNotEnabled()
    }

    @Test
    fun `an ephemeral only offers the move, and can leave its folder`() {
        show(SessionGrouping.SERVER)
        hold("Lab results")
        compose.onNodeWithText("Rename session").assertDoesNotExist()
        compose.onNodeWithText("Mark as unread").assertDoesNotExist()
        tap("Move to folder")
        compose.onNodeWithText("Current").assertExists()
        tap("Take out of the folder")
        assertEquals(null, store.book.value.filed[FolderItem("home", "e", ephemeral = true)])
    }

    @Test
    fun `the inbox has no menu`() {
        val vm = show(SessionGrouping.SERVER)
        hold("Inbox")
        assertEquals(null, vm.state.value.menu)
    }

    @Test
    fun `the folder menu renames, moves up and deletes after asking`() {
        show()
        hold("Trip")
        compose.onNodeWithText("4 sessions in total, across every server.").assertExists()
        compose.onNodeWithText("Move up").assertDoesNotExist()
        tap("Delete folder")
        compose.onNodeWithText("Delete “Trip”?").assertExists()
        assertEquals(2, store.book.value.folders.size)
        tap("Cancel")

        hold("Lab")
        tap("Move up")
        assertEquals(listOf("Lab", "Trip"), store.book.value.folders.map { it.name })

        hold("Trip")
        tap("Delete folder")
        tap("Delete folder")
        assertEquals(listOf("Lab"), store.book.value.folders.map { it.name })
        compose.onNodeWithText("Flights").assertExists()
    }

    @Test
    fun `search lists sessions flat and says their folder`() {
        val vm = show()
        vm.openSearch()
        vm.setQuery("rout")
        compose.waitForIdle()
        compose.onNodeWithText("Router").assertExists()
        compose.onNodeWithText("In Lab", substring = true).assertExists()
        compose.onAllNodesWithText("Trip").assertCountEquals(0)
    }

    @Test
    fun `only a session listening now wears the SMS mark`() {
        subscriptions.value = listOf(listen("d", active = true), listen("a", active = false))
        show()
        compose.onAllNodesWithContentDescription("Listening to SMS", useUnmergedTree = true).assertCountEquals(1)
        subscriptions.value = listOf(listen("d", active = false))
        compose.waitForIdle()
        compose.onAllNodesWithContentDescription("Listening to SMS", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `an ended subscription is renewed from the menu, which says until when`() {
        subscriptions.value = listOf(listen("d", active = false))
        show()
        hold("Groceries")
        compose.onNodeWithText("Ended").assertExists()
        tap("Renew subscription")
        assertEquals(listOf("d"), renewed)
        compose.onNodeWithText("Listening to Isabelle until Jan 5, 2027", substring = true).assertExists()
    }

    @Test
    fun `a number another agent listens to is not renewed, and says so`() {
        renewal = SmsRenewal.AlreadyListening
        subscriptions.value = listOf(listen("d", active = false))
        show()
        hold("Groceries")
        tap("Renew subscription")
        compose.onNodeWithText("Another agent already listens to Isabelle").assertExists()
    }

    @Test
    fun `a session without a subscription has nothing to renew`() {
        show()
        hold("Groceries")
        compose.onNodeWithText("Renew subscription").assertDoesNotExist()
    }
}
