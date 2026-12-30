package dev.inaki.desktop.chat

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import dev.inaki.desktop.AppOnServer
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Writing a message again, deleting a session, and the commands of the box. */
@OptIn(ExperimentalTestApi::class)
class MessageActionsTest : AppOnServer() {
    private fun openChat(vararg more: Pair<String, String>) {
        openPaired("s1" to server.session("s1", "Garden"), *more)
        waitFor("Garden")
        click("Garden")
        waitForButton("Rename")
    }

    /** Where the message is written; the search is the other field. */
    private val box: SemanticsNodeInteraction get() = compose.onAllNodes(hasSetTextAction())[1]

    private fun press(key: Key) = box.performKeyInput { pressKey(key) }

    private fun send(text: String) {
        box.performTextInput(text)
        press(Key.Enter)
    }

    private fun shown(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun gone(text: String) = compose.waitUntil(10_000) { !shown(text) }

    private fun offered(action: String, times: Int = 1) = compose.waitUntil(10_000) {
        compose.onAllNodes(hasContentDescription(action)).fetchSemanticsNodes().size == times
    }

    private fun writes(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodes(hasSetTextAction() and hasText(text)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun sentTexts() = server.sent.map { Regex("\"texto\":\"([^\"]*)\"").find(it.body!!.utf8())!!.groupValues[1] }

    private fun deletions() = server.requests.filter { it.method == "DELETE" }

    /** Two messages the agent has not read, and something half written. */
    private fun twoWaiting() {
        server.busy = true
        openChat()
        send("first")
        offered("Edit", 1)
        send("second")
        offered("Edit", 2)
        box.performTextInput("half a thought")
        compose.onAllNodes(hasContentDescription("Edit"))[if (firstIsOnTop()) 0 else 1].performClick()
        writes("first")
    }

    private fun firstIsOnTop(): Boolean {
        val edits = compose.onAllNodes(hasContentDescription("Edit")).fetchSemanticsNodes()
        return edits[0].boundsInRoot.top < edits[1].boundsInRoot.top
    }

    @Test
    fun `a message is written again before the agent reads it, and the ones after it wait`() {
        twoWaiting()

        waitFor("Editing a queued message")
        waitFor("Paused while you edit")
        box.assertIsFocused()
        assertEquals(1, compose.onAllNodes(hasText("Cancel")).fetchSemanticsNodes().size, "only the one of the edit")
        assertTrue(compose.onAllNodes(hasContentDescription("Attach files")).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodes(hasContentDescription("Record a voice note")).fetchSemanticsNodes().isEmpty())

        box.performTextClearance()
        send("better")

        compose.waitUntil(10_000) { server.sent.size == 4 }
        assertEquals(listOf("first", "second", "better", "second"), sentTexts())
        writes("half a thought")
        gone("Editing a queued message")
    }

    @Test
    fun `Escape leaves the message as it was`() {
        twoWaiting()
        box.performTextInput(" and more")

        press(Key.Escape)

        writes("half a thought")
        compose.waitUntil(10_000) { server.sent.size == 4 }
        assertEquals(listOf("first", "second", "first", "second"), sentTexts())
        gone("Editing a queued message")
    }

    @Test
    fun `a message the agent has read is not written again`() {
        server.busy = true
        openChat()
        send("first")
        offered("Edit")
        server.read("s1", told = false)

        compose.onNodeWithContentDescription("Edit").performClick()

        waitFor("The agent has already read that message.")
        box.assertTextContains("")
        assertEquals(1, server.sent.size)
    }

    @Test
    fun `once the agent reads it a message is not offered to be edited`() {
        server.busy = true
        openChat()
        send("first")
        offered("Edit")

        server.read("s1")

        offered("Edit", 0)
    }

    @Test
    fun `the chosen files wait for the edit to end`() {
        server.busy = true
        openChat()
        send("first")
        offered("Edit")
        system.chosen = listOf(File(folder.root, "notes.txt").apply { writeText("roses") })
        compose.onNodeWithContentDescription("Attach files").performClick()
        waitFor("notes.txt")

        compose.onNodeWithContentDescription("Edit").performClick()
        writes("first")
        assertTrue(!shown("notes.txt"))
        press(Key.Enter)

        waitFor("notes.txt")
        compose.waitUntil(10_000) { server.sent.size == 2 }
        assertEquals(listOf("first", "first"), sentTexts())
    }

    private fun history(vararg more: Pair<String, String>) {
        server.write("s1", "user", "one")
        server.write("s1", "assistant", "answer one")
        server.write("s1", "user", "two")
        server.write("s1", "assistant", "answer two")
        openChat(*more)
        waitFor("answer two")
    }

    /** Right-clicks a message and chooses to write it again. */
    private fun rewindTo(text: String) {
        compose.onNodeWithText(text).performMouseInput { rightClick() }
        waitFor("Copy message")
        click("Edit from here")
        writes(text)
    }

    @Test
    fun `the conversation goes back to a message, which is written again`() {
        history()
        box.performTextInput("half a thought")

        rewindTo("two")
        waitFor("2 messages will be erased")
        box.assertIsFocused()
        assertEquals(0, server.sent.size, "nothing is sent until the person does")
        press(Key.Escape)
        writes("half a thought")
        gone("will be erased")

        rewindTo("two")
        box.performTextClearance()
        send("three")

        waitFor("three")
        gone("answer two")
        assertTrue(shown("answer one"))
        assertTrue("\"rebobinar_desde\":3" in server.sent.single().body!!.utf8())
        gone("will be erased")
        writes("half a thought")
    }

    /** It would be sent as a new message. */
    @Test
    fun `leaving a rewind open keeps what was half written, not the old message`() {
        history("s2" to server.session("s2", "Trip"))
        box.performTextInput("half a thought")
        rewindTo("two")

        click("Trip")
        gone("answer two")
        click("Garden")
        waitFor("answer two")
        writes("half a thought")

        rewindTo("two")
        restart()
        waitFor("Garden")
        click("Garden")
        writes("half a thought")
    }

    @Test
    fun `a rewind the server refuses erases nothing and stays open`() {
        history()
        rewindTo("one")
        waitFor("4 messages will be erased")
        server.refusal = 409 to "turno_en_curso"

        press(Key.Enter)

        waitFor("A turn is running in this session.")
        writes("one")
        assertTrue(shown("answer two") && shown("4 messages will be erased"))
    }

    @Test
    fun `a rewind without connection erases nothing`() {
        history()
        rewindTo("two")
        server.close()

        press(Key.Enter)

        waitFor("and it is not known whether the rewind happened")
        assertTrue(shown("answer two") && shown("2 messages will be erased"))
    }

    @Test
    fun `a session is deleted from its conversation`() {
        openChat()
        compose.onNodeWithContentDescription("Delete session").performClick()
        waitFor("“Garden” is deleted with all its history")
        assertEquals(0, deletions().size)

        click("Delete")

        waitFor("Choose a session.")
        gone("Garden")
        assertEquals(1, deletions().size)
    }

    @Test
    fun `what the agent has not learned is asked before deleting`() {
        server.unlearned = 3
        openChat()
        compose.onNodeWithContentDescription("Delete session").performClick()
        waitFor("“Garden” is deleted")
        click("Delete")
        waitFor("There are 3 messages Atlas has not learned yet.")

        click("Learn and delete")

        waitFor("Choose a session.")
        assertEquals(listOf(null, "si"), deletions().map { it.url.queryParameter("consolidar") })
    }

    @Test
    fun `a session is asked about from the list, and stays when it is left`() {
        openChat("s2" to server.session("s2", "Trip"))
        compose.onNodeWithText("Trip").performMouseInput { rightClick() }
        click("Delete session")
        waitFor("“Trip” is deleted with all its history")

        click("Cancel")

        gone("is deleted with all its history")
        assertTrue(shown("Trip"))
        assertEquals(0, deletions().size)
    }

    @Test
    fun `a session the server does not delete stays`() {
        server.deletionRefusal = 409 to "turno_en_curso"
        openChat()
        compose.onNodeWithContentDescription("Delete session").performClick()
        waitFor("“Garden” is deleted")

        click("Delete")

        waitFor("A turn is still finishing.")
        assertTrue(shown("Garden"))
        waitForButton("Rename")
    }

    @Test
    fun `the commands are chosen with the keys`() {
        openChat()
        box.performTextInput("/")
        waitFor("See or change the LLM model")
        assertTrue(!shown("/reload"), "only for the operator")
        compose.onNodeWithText("/model").assertIsSelected()

        press(Key.DirectionDown)
        compose.onNodeWithText("/effort").assertIsSelected()
        press(Key.DirectionUp)
        press(Key.DirectionUp)
        compose.onNodeWithText("/help").assertIsSelected()
        press(Key.Enter)

        writes("/help ")
        assertEquals(0, server.sent.size, "choosing does not send")
        press(Key.Enter)
        compose.waitUntil(10_000) { sentTexts() == listOf("/help") }
    }

    @Test
    fun `the commands are chosen with the mouse, or left with Escape`() {
        server.role = "operator"
        openChat()
        box.performTextInput("/re")
        waitFor("Restart the server")

        press(Key.Escape)
        gone("Restart the server")
        writes("/re")

        box.performTextInput("l")
        waitFor("Restart the server")
        compose.onNodeWithText("/reload").assertIsDisplayed().performClick()
        writes("/reload ")
        box.assertIsFocused()
        assertEquals(0, server.sent.size)
    }
}
