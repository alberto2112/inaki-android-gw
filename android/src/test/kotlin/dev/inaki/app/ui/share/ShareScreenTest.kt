package dev.inaki.app.ui.share

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.api.Agent
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Session
import dev.inaki.core.api.User
import dev.inaki.core.ephemeral.Ephemeral
import dev.inaki.core.servers.CachedSession
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerError
import dev.inaki.core.servers.ServerPairing
import dev.inaki.core.servers.ServerResult
import dev.inaki.core.servers.ServerStatus
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import kotlin.test.assertEquals

/** The share screen: choose an agent or a conversation, and send from the bar at the bottom. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp")
class ShareScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val opened = mutableListOf<ShareTarget>()
    private var closed = 0
    private var servers = 0

    private fun server(id: String, alias: String, vararg agents: String) = ServerView(
        Server(id, alias, "https://$id", null, ServerPairing("d", User("m", "M", "usuario"))),
        agents.map { Agent(it.lowercase(), it, null) },
        ServerStatus.ONLINE,
    )

    private fun session(server: String, id: String, agent: String, title: String?, day: Int, kind: String = Session.KIND_PERSISTENT): CachedSession {
        val date = "2026-12-%02dT10:00:00+00:00".format(day)
        return CachedSession(server, Session(id, agent, kind, title, date, date))
    }

    private fun screen(
        vararg views: ServerView,
        sessions: List<CachedSession> = emptyList(),
        ephemerals: List<Ephemeral> = emptyList(),
        content: SharedContent = SharedContent("https://www.example.com/lemon?a=1", emptyList()),
        fails: Boolean = false,
    ) {
        val viewModel = ShareViewModel(
            content,
            flowOf(views.toList()),
            flowOf(sessions),
            flowOf(ephemerals),
            { s, a ->
                if (fails) ServerResult.Err(ServerError.Api(ApiResult.NetworkError(IOException("x")))) else ServerResult.Ok(session(s, "new", a, null, 1))
            },
            { s, a -> Ephemeral(s, "eph-new", a, null, null, 1, 1) },
            ShareHandoffs(),
        )
        compose.setContent { ShareScreen(viewModel, onClose = { closed++ }, onServers = { servers++ }, onOpened = { opened += it }) }
    }

    private fun reach(text: String) = compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text))
    private fun tap(text: String) = compose.onNode(hasText(text) and hasClickAction()).performClick()
    private fun send() = compose.onNodeWithContentDescription("Send")

    @Test fun `a new conversation takes a tap on the agent and send`() {
        screen(server("s1", "Casa", "Atlas", "Nova"))
        compose.onNodeWithText("example.com").assertExists()
        compose.onNodeWithText("/lemon?a=1").assertExists()
        compose.onNodeWithText("Choose who to send it to").assertExists()
        send().assertIsNotEnabled()

        tap("Nova")
        compose.onNodeWithText("To Nova · new conversation").assertExists()
        assertEquals(emptyList(), opened)
        send().performClick()

        compose.runOnIdle { assertEquals(listOf<ShareTarget>(ShareTarget.Session("s1", "new", null)), opened) }
    }

    @Test fun `a single agent only needs send, and the chip makes it ephemeral`() {
        screen(server("s1", "Casa", "Atlas"))
        send().assertIsEnabled()
        tap("Ephemeral")
        compose.onNodeWithText("To Atlas · new ephemeral").assertExists()
        send().performClick()
        compose.runOnIdle { assertEquals(listOf<ShareTarget>(ShareTarget.Ephemeral("s1", "eph-new")), opened) }
    }

    @Test fun `more than eight agents fold behind More`() {
        screen(server("s1", "Casa", *Array(10) { "Agent$it" }))
        compose.onNodeWithText("Agent6").assertExists()
        compose.onNodeWithText("Agent7").assertDoesNotExist()
        compose.onNodeWithText("3 agents").assertExists()
        tap("More")
        compose.onNodeWithText("Agent9").assertExists()
        compose.onNodeWithText("More").assertDoesNotExist()
    }

    @Test fun `the newest five conversations come first, ephemerals among them`() {
        val sessions = (1..6).map { session("s1", "c$it", "atlas", "Chat $it", 10 - it) }
        val newest = java.time.Instant.parse("2026-12-20T10:00:00Z").toEpochMilli()
        screen(server("s1", "Casa", "Atlas", "Nova"), sessions = sessions, ephemerals = listOf(Ephemeral("s1", "e1", "nova", "Quick one", null, 1, newest)))
        reach("Chat 4")
        compose.onNodeWithText("Quick one").assertExists()
        compose.onNodeWithText("Chat 5").assertDoesNotExist()
        reach("See all 7")
        tap("See all 7")
        reach("Chat 6")
        tap("Chat 6")
        compose.onNodeWithText("To Chat 6 · Atlas").assertExists()
    }

    @Test fun `the search looks in every conversation and back closes it`() {
        val sessions = (1..7).map { session("s1", "c$it", "atlas", "Chat $it", 10 - it) }
        screen(server("s1", "Casa", "Atlas", "Nova"), sessions = sessions)
        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithText("New conversation with").assertDoesNotExist()
        compose.onNodeWithText("example.com").assertDoesNotExist()
        compose.onNode(hasSetTextAction() and hasText("Search sessions")).performTextInput("chat 7")
        compose.onNodeWithText("Chat 7").assertExists()
        compose.onNodeWithText("Chat 1").assertDoesNotExist()

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("New conversation with").assertExists()
        assertEquals(0, closed)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertEquals(1, closed)
    }

    @Test fun `inboxes are folded and go by their agent, with the server when names repeat`() {
        screen(
            server("s1", "Casa", "Atlas", "Nova"),
            server("s2", "Oficina", "Atlas"),
            sessions = listOf(
                session("s1", "i1", "atlas", null, 1, Session.KIND_INBOX),
                session("s1", "i2", "nova", null, 1, Session.KIND_INBOX),
                session("s2", "i3", "atlas", null, 1, Session.KIND_INBOX),
            ),
        )
        reach("Inboxes")
        compose.onNodeWithText("Nova’s inbox").assertDoesNotExist()
        tap("Inboxes")
        reach("Atlas · Oficina’s inbox")
        reach("Nova’s inbox")
        tap("Nova’s inbox")
        compose.onNode(hasText("Nova’s inbox") and hasClickAction()).assertIsSelected()
        send().performClick()
        compose.runOnIdle { assertEquals(listOf<ShareTarget>(ShareTarget.Session("s1", "i2", null)), opened) }
    }

    @Test fun `a file over the limit says so and cannot be sent`() {
        screen(server("s1", "Casa", "Atlas"), content = SharedContent(null, listOf(SharedFile("content://v/1", "party.mp4", "video/mp4", 60L * 1024 * 1024))))
        compose.onNodeWithText("party.mp4").assertExists()
        compose.onNodeWithText("60.0 MB. The maximum is 50 MB: share a smaller file.").assertExists()
        send().assertIsNotEnabled()
    }

    @Test fun `several files are summed up`() {
        val files = List(2) { SharedFile("content://f/$it", "f$it.pdf", "application/pdf", 1024L * 1024) }
        screen(server("s1", "Casa", "Atlas"), content = SharedContent(null, files))
        compose.onNodeWithText("2 files").assertExists()
        compose.onNodeWithText("2.0 MB").assertExists()
    }

    @Test fun `a session that could not be created says so and can be sent again`() {
        screen(server("s1", "Casa", "Atlas"), fails = true)
        send().performClick()
        compose.onNodeWithText("The session could not be created. Check the connection and try again.").assertExists()
        send().assertIsEnabled()
        assertEquals(emptyList(), opened)
    }

    @Test fun `without agents it leads to the servers`() {
        screen()
        tap("Servers")
        assertEquals(1, servers)
        send().assertDoesNotExist()
    }
}
