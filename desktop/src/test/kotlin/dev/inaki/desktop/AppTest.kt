package dev.inaki.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.inaki.app.ui.MainDispatcherRule
import dev.inaki.core.servers.ServerError
import dev.inaki.core.servers.ServerResult
import dev.inaki.desktop.secrets.MemorySecretStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

/** The screens on the real graph, against a server on this computer. */
@OptIn(ExperimentalTestApi::class)
class AppTest {
    private val locale = Locale.getDefault()

    @get:Rule(order = 0)
    val folder = TemporaryFolder()

    @get:Rule(order = 1)
    val main = MainDispatcherRule()

    @get:Rule(order = 2)
    val compose = createComposeRule()

    private val secrets = MemorySecretStore()
    private val server = FakeServer()
    private var graph: DesktopGraph? = null

    @Before
    fun english() = Locale.setDefault(Locale.ENGLISH)

    @After
    fun close() {
        runBlocking { graph?.close() }
        server.close()
        Locale.setDefault(locale)
    }

    private fun open() = compose.setContent {
        InakiTheme { App { DesktopGraph.create(folder.root, secrets, "Mac").also { graph = it } } }
    }

    private fun waitFor(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun click(text: String) = compose.onNodeWithText(text).performClick()

    private fun fill(code: String) {
        open()
        waitFor("No servers yet.")
        click("Add server")
        compose.onNodeWithText("Alias").performTextInput("Home")
        compose.onNodeWithText("URL").performTextInput(server.url)
        compose.onNodeWithText("Port (optional)").performTextInput(server.port.toString())
        compose.onNodeWithText("Registration token or QR text").performTextInput(code)
        click("Save and pair")
        waitFor("Check the server’s fingerprint")
    }

    @Test
    fun `a server with its own certificate is paired once its fingerprint is confirmed`() {
        fill("ABCD-EFGH")
        assertEquals(0, server.pairings.size)

        click("It matches")

        waitFor("Connected")
        compose.onNodeWithText("Marta · usuario").assertIsDisplayed()
        compose.onNodeWithText("Atlas").assertIsDisplayed()
    }

    @Test
    fun `a fingerprint that does not match sends nothing`() {
        fill("ABCD-EFGH")

        click("It doesn’t match")

        waitFor("Pairing cancelled")
        assertEquals(0, server.pairings.size)
    }

    @Test
    fun `a rejected token says so`() {
        fill("WRONG")

        click("It matches")

        waitFor("The server rejected the token")
    }

    @Test
    fun `a denied key is explained and can be tried again`() {
        secrets.refusing = true
        open()
        waitFor("Iñaki needs its key")

        secrets.refusing = false
        click("Try again")

        waitFor("No servers yet.")
    }

    @Test
    fun `data that cannot be opened is explained`() {
        folder.root.resolve("inaki.db").writeText("this is not a database".repeat(1000))
        open()

        waitFor("Iñaki could not open its data")
    }

    /** Paired in an earlier run, with these sessions on the server. */
    private fun openPaired(vararg sessions: Pair<String, String>) {
        server.sessions += sessions
        runBlocking {
            val before = DesktopGraph.create(folder.root, secrets, "Mac")
            val id = (before.serverActions.add("Home", server.url, server.port) as ServerResult.Ok).value.id
            val ask = (before.serverActions.pair(id, "ABCD-EFGH", null) as ServerResult.Err).error as ServerError.ConfirmFingerprint
            before.serverActions.pair(id, "ABCD-EFGH", ask.fingerprint)
            before.close()
        }
        open()
        waitFor("New session")
    }

    @Test
    fun `it starts on the sessions, the inbox first`() {
        openPaired(
            "old" to server.session("old", "Garden", updated = "2026-01-02T10:00:00Z"),
            "new" to server.session("new", "Trip", unread = 3, updated = "2026-01-03T10:00:00Z"),
            "in" to server.session("in", null, kind = "bandeja", updated = "2026-01-01T10:00:00Z"),
        )

        waitFor("Garden")
        val top = listOf("Inbox", "Trip", "Garden").map { compose.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
        assertEquals(top.sorted(), top)
        compose.onNodeWithText("3").assertIsDisplayed()
    }

    @Test
    fun `what happens on the server shows up without asking`() {
        openPaired("s1" to server.session("s1", "Garden"))
        waitFor("Garden")

        // Said until it is seen: the list asked for at the start may arrive after the first one.
        compose.waitUntil(10_000) {
            server.say("session.updated", """{"session":${server.session("s1", "Orchard", unread = 2)}}""")
            compose.onAllNodes(hasText("Orchard")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("2").assertIsDisplayed()
    }

    @Test
    fun `a new session is opened, and can be renamed`() {
        openPaired()
        waitFor("No sessions yet.")
        click("New session")
        waitFor("The conversation is not in this version yet.")

        click("Rename")
        waitFor("Rename session")
        compose.onNodeWithText("Title").performTextInput("Trip")
        click("Save")

        waitFor("Trip")
        assertEquals(1, server.requests.count { it.method == "PATCH" })
    }

    @Test
    fun `choosing a session does not mark it read, asking for it does`() {
        openPaired("s1" to server.session("s1", "Garden", unread = 1))
        waitFor("Garden")
        click("Garden")
        waitFor("Mark as read")
        assertEquals(0, server.requests.count { it.url.encodedPath.endsWith("/unread") || it.url.encodedPath.endsWith("/read") })

        click("Mark as read")

        waitFor("Mark as unread")
    }

    @Test
    fun `the search narrows the list and keeps what is open`() {
        openPaired("a" to server.session("a", "Garden"), "b" to server.session("b", "Trip"))
        waitFor("Garden")
        click("Garden")

        compose.onNodeWithText("Search sessions").performTextInput("tri")

        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Garden")).fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText("Trip").assertIsDisplayed()
    }

    @Test
    fun `the servers are one click away, and back`() {
        openPaired("s1" to server.session("s1", "Garden"))
        waitFor("Garden")

        click("Servers")
        waitFor("Add server")
        click("See sessions")

        waitFor("Garden")
    }
}
