package dev.inaki.desktop.chat

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.rightClick
import dev.inaki.desktop.AppOnServer
import dev.inaki.desktop.menu.Line
import dev.inaki.desktop.menu.appMenu
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** Conversations kept on this computer only. */
@OptIn(ExperimentalTestApi::class)
class EphemeralsTest : AppOnServer() {
    private val lines by lazy { runBlocking { appMenu(mainWindow) }.let { menu -> (listOf(menu.file) + menu.rest + menu.window).flatMap { it.lines } } }

    private fun line(name: String) = lines.filterIsInstance<Line.Does>().single { it.name() == name }

    private fun choose(name: String) {
        waitUntil("\"$name\" cannot be chosen") { line(name).can() }
        compose.runOnIdle { line(name).go() }
    }

    private fun waitUntil(what: String, condition: () -> Boolean) = runCatching { compose.waitUntil(10_000, condition) }.getOrElse { throw AssertionError(what, it) }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun waitForGone(text: String) = waitUntil("\"$text\" is still there") { !shows(text) }

    private val box get() = compose.onNode(hasSetTextAction() and !hasText("Search", substring = true))

    private fun openOne() {
        openPaired("a" to server.session("a", "Garden"))
        waitFor("Garden")
        compose.onNodeWithContentDescription("New ephemeral session").performClick()
        waitFor("Ephemeral message")
    }

    private fun send(text: String) {
        box.performTextInput(text)
        compose.onNodeWithText("Send").performClick()
    }

    private fun dialogButton(text: String) = compose.onNode(hasText(text) and hasAnyAncestor(isDialog()))

    @Test
    fun `an ephemeral says what it is, answers, and is still there after opening the app again`() {
        openOne()
        waitFor("not kept on the server or in its memory")
        send("What is up")
        waitUntil("nothing was sent") { server.turns.size == 1 }
        assertTrue("\"What is up\"" in server.turns.single())
        assertTrue("\"agent_id\":\"atlas\"" in server.turns.single())
        server.turn("turn.intermediate", """{"text":"Let me look"}""")
        waitFor("Let me look")
        server.answerTurn("What is up", "All is well", title = "News")
        waitFor("All is well")
        waitFor("News")
        // It has nothing to do with the sessions of the server.
        assertEquals(0, server.sent.size)

        restart()
        click("Ephemeral")
        waitFor("News")
        click("News")
        waitFor("All is well")
        send("And now")
        waitUntil("the second was not sent") { server.turns.size == 2 }
        assertTrue("All is well" in server.turns.last(), "the conversation travels with each turn")
        assertTrue("\"n\":1" in server.turns.last())
        server.answerTurn("And now", "The same")
        waitFor("The same")
    }

    @Test
    fun `the list shows one kind or the other, and a search both`() {
        openOne()
        waitFor("Ephemeral session")
        waitForGone("Garden")
        click("Persistent")
        waitFor("Garden")
        // The one that is open stays so.
        assertTrue(shows("Ephemeral message"))
        assertEquals(0, compose.onAllNodes(hasText("not kept on the server", substring = true) and hasText("Atlas ·", substring = true)).fetchSemanticsNodes().size)

        send("hello")
        server.answerTurn("hello", "hi", title = "Garlic")
        waitFor("Garlic")
        compose.onNode(hasSetTextAction() and hasText("Search", substring = true)).performTextInput("gar")
        waitUntil("the search does not look in both") { shows("Garden") && compose.onAllNodes(hasText("Garlic")).fetchSemanticsNodes().size == 2 }
        assertTrue(!shows("Persistent"))
    }

    @Test
    fun `the turn goes on while another conversation is on screen`() {
        openOne()
        send("Take your time")
        waitUntil("nothing was sent") { server.turns.size == 1 }
        click("Persistent")
        click("Garden")
        waitFor("Message")
        waitForGone("Ephemeral message")
        server.answerTurn("Take your time", "Done at last", title = "Slow")
        click("Ephemeral")
        waitFor("Slow")
        click("Slow")
        waitFor("Done at last")
    }

    @Test
    fun `closing asks, says that a turn is running, and deletes it from here and from the server`() {
        openOne()
        send("Wait")
        waitUntil("nothing was sent") { server.turns.size == 1 }
        server.turn("turn.thinking")
        click("Close")
        waitFor("Close this ephemeral session?")
        assertTrue(shows("still answering"))
        dialogButton("Cancel").performClick()
        waitForGone("Close this ephemeral session?")

        choose("Close Ephemeral Session…")
        waitFor("Close this ephemeral session?")
        dialogButton("Close").performClick()
        waitFor("Choose a session.")
        waitUntil("the server was not told") { server.closedTurns.size == 1 }
        waitFor("No ephemeral sessions on this computer")
    }

    @Test
    fun `it is closed from the list too`() {
        openOne()
        click("Persistent")
        click("Garden")
        click("Ephemeral")
        waitFor("Ephemeral session")
        compose.onNodeWithText("Ephemeral session").performMouseInput { rightClick() }
        click("Close")
        waitFor("Close this ephemeral session?")
        dialogButton("Close").performClick()
        waitFor("No ephemeral sessions on this computer")
    }

    @Test
    fun `what a cut turn had comes back to the box, also when the app was closed`() {
        openOne()
        send("Half done")
        waitUntil("nothing was sent") { server.turns.size == 1 }
        server.turn("cut")
        waitFor("The connection dropped before Atlas answered")
        compose.onNode(hasSetTextAction() and hasText("Half done")).assertExists()
        compose.onNodeWithText("Send").performClick()
        waitUntil("the second was not sent") { server.turns.size == 2 }

        restart()
        click("Ephemeral")
        waitFor("Ephemeral session")
        click("Ephemeral session")
        waitUntil("the text was lost") { compose.onAllNodes(hasSetTextAction() and hasText("Half done")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `it starts from the menu, and is filed in a folder like any other`() {
        openPaired("a" to server.session("a", "Garden"))
        waitFor("Garden")
        choose("New ephemeral session")
        waitFor("Ephemeral message")
        compose.onNodeWithContentDescription("Move to folder").performClick()
        waitFor("Create and move")
        compose.onNodeWithText("Name").performTextInput("Doubts")
        click("Create and move")
        // In a folder it is on screen with either kind, or in none but its own.
        click("Ephemeral")
        waitFor("Doubts")
    }
}
