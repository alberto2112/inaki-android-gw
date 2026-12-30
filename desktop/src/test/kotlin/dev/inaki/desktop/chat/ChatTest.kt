package dev.inaki.desktop.chat

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import dev.inaki.desktop.AppOnServer
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A conversation on the real graph, against a server on this computer. */
@OptIn(ExperimentalTestApi::class)
class ChatTest : AppOnServer() {
    private fun openChat(vararg others: Pair<String, String>) {
        openPaired("s1" to server.session("s1", "Garden"), *others)
        waitFor("Garden")
        click("Garden")
        waitForButton("Rename")
    }

    /** Where the message is written; the search is the other field. */
    private val box: SemanticsNodeInteraction get() = compose.onAllNodes(hasSetTextAction())[1]

    private fun press(key: Key) = box.performKeyInput { pressKey(key) }

    private fun gone(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isEmpty()
    }

    /** Said until it shows: the stream may still be connecting. */
    private fun say(type: String, data: String, shows: String) = compose.waitUntil(10_000) {
        server.say(type, """{"session_id":"s1"$data}""")
        compose.onAllNodes(hasText(shows, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun `the history shows its Markdown and its tools`() {
        server.write("s1", "user", "What is **there**?")
        server.write("s1", "assistant", "Let me look", ""","tool_calls":[{"id":"c1","function":{"name":"search","arguments":"{\"q\":\"roses\"}"}}]""")
        server.write("s1", "tool", "three roses", ""","tool_call_id":"c1","tool_ok":true""")
        server.write("s1", "assistant", "There are **three** roses\n\n```sh\nls\n```")
        openChat()

        waitFor("There are three roses")
        compose.onNodeWithText("What is **there**?").assertIsDisplayed()
        compose.onNodeWithText("ls").assertIsDisplayed()

        click("1 tool call")
        click("search · done")
        compose.onNodeWithText("\"roses\"").assertIsDisplayed()
        compose.onNodeWithText("three roses").assertIsDisplayed()
    }

    @Test
    fun `earlier messages come when asked for`() {
        server.pageSize = 2
        listOf("one", "two", "three", "four").forEach { server.write("s1", "user", it) }
        openChat()
        waitFor("four")
        assertTrue(compose.onAllNodes(hasText("one")).fetchSemanticsNodes().isEmpty())

        click("Show earlier messages")

        waitFor("one")
        gone("Show earlier messages")
    }

    @Test
    fun `Enter sends, Shift and Enter starts another line`() {
        openChat()
        box.performTextInput("Hello")
        box.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
        box.performTextInput("there")
        assertEquals(0, server.sent.size)
        box.assertTextContains("Hello\nthere")

        press(Key.Enter)

        compose.waitUntil(10_000) { server.sent.size == 1 }
        assertTrue("""Hello\nthere""" in server.sent.single().body!!.utf8())
        waitFor("Hello\nthere")
        box.assertTextContains("")
    }

    @Test
    fun `Enter with nothing written sends nothing`() {
        openChat()
        box.performTextInput("  ")
        press(Key.Enter)
        compose.waitForIdle()
        assertEquals(0, server.sent.size)
    }

    @Test
    fun `the answer is followed live, and can be stopped`() {
        server.write("s1", "user", "Go")
        openChat()
        waitFor("Go")

        say("turn.started", "", shows = "Stop")
        say("tool.started", ""","name":"search"""", shows = "search · running")
        say("tool.finished", ""","name":"search","ok":true""", shows = "search · done")
        say("turn.intermediate", ""","text":"Almost there"""", shows = "Almost there")

        click("Stop")
        compose.waitUntil(10_000) { server.requests.any { it.url.encodedPath.endsWith("/cancel") } }

        server.write("s1", "assistant", "All done")
        say("turn.finished", "", shows = "All done")
        gone("Stop")
    }

    @Test
    fun `each session keeps its draft`() {
        openChat("s2" to server.session("s2", "Trip"))
        box.performTextInput("half a thought")

        click("Trip")
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("half a thought")).fetchSemanticsNodes().isEmpty() }
        click("Garden")

        waitFor("half a thought")
        assertEquals(0, server.sent.size)
    }

    @Test
    fun `a draft is still there after quitting`() {
        openChat()
        box.performTextInput("half a thought")
        compose.waitForIdle()

        restart()
        waitFor("Garden")
        click("Garden")

        waitFor("half a thought")
    }

    @Test
    fun `quitting while a message is on its way does not send it twice`() {
        val held = CountDownLatch(1).also { server.sendingHeld = it }
        openChat()
        box.performTextInput("Hello")
        press(Key.Enter)
        compose.waitUntil(10_000) { server.sent.size == 1 }
        thread { Thread.sleep(300); held.countDown() }

        restart()
        waitFor("Garden")
        click("Garden")
        waitFor("Hello")
        // What waits is sent as soon as the server is back: by now it would have gone.
        waitFor("Connected")
        Thread.sleep(1_500)

        assertEquals(1, server.sent.size)
    }

    @Test
    fun `a refused message comes back to the box`() {
        server.refusal = 400 to "mensaje_invalido"
        openChat()
        box.performTextInput("Hello")
        press(Key.Enter)

        waitFor("The message was not sent.")
        box.assertTextContains("Hello")
    }

    @Test
    fun `a message the server cannot take waits, and goes on its own`() {
        server.refusal = 503 to "ocupado"
        openChat()
        box.performTextInput("Hello")
        press(Key.Enter)
        waitFor("Pending")

        server.refusal = null

        gone("Pending")
        waitFor("Hello")
    }

    @Test
    fun `a long answer is left at its beginning`() {
        repeat(30) { server.write("s1", "user", "before $it") }
        openChat()
        waitFor("before 29")

        server.write("s1", "assistant", (1..80).joinToString("\n") { "line $it" } + "\n\n---\n\nThe end")
        say("turn.finished", "", shows = "line 1")

        compose.waitForIdle()
        val answer = compose.onNodeWithText("line 1\n", substring = true).fetchSemanticsNode()
        assertTrue(answer.positionInRoot.y > 0, "its beginning is out of sight, at ${answer.positionInRoot.y}")
        assertTrue(!compose.onNodeWithText("The end").isDisplayed())
    }

    @Test
    fun `what comes does not move the list while a tool call is being read`() {
        repeat(30) { server.write("s1", "user", "before $it") }
        server.write("s1", "assistant", "", ""","tool_calls":[{"id":"c1","function":{"name":"search","arguments":"{}"}}]""")
        server.write("s1", "tool", "three roses", ""","tool_call_id":"c1","tool_ok":true""")
        openChat()
        waitFor("1 tool call")
        click("1 tool call")
        click("search · done")
        waitFor("three roses")
        val place = compose.onNodeWithText("three roses").fetchSemanticsNode().positionInRoot

        server.write("s1", "assistant", "Short answer")
        // Out of sight, under what is being read: the way down to it shows instead.
        server.say("turn.finished", """{"session_id":"s1"}""")
        compose.waitUntil(10_000) {
            server.requests.count { it.method == "GET" && it.url.encodedPath.endsWith("/messages") } > 1
        }
        Thread.sleep(500)
        compose.waitForIdle()

        assertEquals(place, compose.onNodeWithText("three roses").fetchSemanticsNode().positionInRoot)
    }

    @Test
    fun `new messages stay in sight while the end is on screen`() {
        repeat(30) { server.write("s1", "user", "before $it") }
        openChat()
        waitFor("before 29")

        server.write("s1", "assistant", "Short answer")
        say("turn.finished", "", shows = "Short answer")

        compose.onNodeWithText("Short answer").assertIsDisplayed()
    }
}
