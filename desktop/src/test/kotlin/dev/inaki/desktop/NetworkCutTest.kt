package dev.inaki.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the person sees, and what the server gets, when the network fails. */
@OptIn(ExperimentalTestApi::class)
class NetworkCutTest : AppOnServer() {
    private fun openChat() {
        openPaired("s1" to server.session("s1", "Garden"))
        waitFor("Garden")
        waitForButton("Connected")
        click("Garden")
        waitForButton("Rename")
    }

    private fun send(text: String) {
        val box = compose.onNode(hasSetTextAction())
        box.performTextInput(text)
        box.performKeyInput { pressKey(Key.Enter) }
    }

    /** The short delays of the screens run on the test's clock. */
    private fun waitUntil(what: String, met: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!met()) {
            assertTrue(System.nanoTime() < end, "Never: $what")
            Thread.sleep(50)
            compose.mainClock.advanceTimeBy(50)
            compose.waitForIdle()
        }
    }

    private fun shown(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    /** What the button of the servers says of them. */
    private fun told(status: String) = compose.onAllNodes(hasContentDescription(status)).fetchSemanticsNodes().isNotEmpty()

    private fun streams() = server.requests.count { it.url.encodedPath == "/v1/events" }

    @Test
    fun `without connection it says so, keeps what is written, and sends it once on return`() {
        openChat()
        server.down = true
        waitUntil("offline") { shown("No connection to Home.") }

        send("Hello")
        waitUntil("told in the chat") { shown("Pending") }
        waitUntil("told in the list") { shown("1 message waiting") }
        waitFor("Try now")

        server.down = false
        val before = server.sent.size
        click("Try now")

        waitUntil("connected") { told("Connected") && !shown("No connection to Home.") }
        waitUntil("sent") { !shown("Pending") && !shown("1 message waiting") }
        waitUntil("shown") { shown("Hello") }
        assertEquals(1, server.sent.size - before)
    }

    @Test
    fun `after a sleep the silent connection is opened again`() {
        openChat()
        val before = streams()
        server.silence()
        server.write("s1", "assistant", "Said while asleep")

        interrupted.tryEmit(Unit)

        waitUntil("opened again") { streams() > before }
        waitUntil("caught up") { shown("Said while asleep") }
    }

    @Test
    fun `opened without connection, the sessions come once there is one`() {
        openPaired("s1" to server.session("s1", "Garden"))
        waitFor("Garden")
        server.down = true
        restart()
        waitUntil("offline") { told("Offline") }
        server.sessions["s2"] = server.session("s2", "Trip")

        server.down = false

        waitUntil("the new one") { shown("Trip") }
    }

    @Test
    fun `a conversation never seen here says why it is empty, and loads by itself`() {
        server.write("s1", "user", "Water the roses")
        openPaired("s1" to server.session("s1", "Garden"))
        waitFor("Garden")
        waitForButton("Connected")
        server.down = true
        waitUntil("offline") { told("Offline") }
        click("Garden")
        waitUntil("why") { shown("This conversation is not on this computer yet.") }

        server.down = false

        waitUntil("loaded") { shown("Water the roses") }
    }

    @Test
    fun `a refused message is told in the list after leaving its session`() {
        server.sessions["s2"] = server.session("s2", "Trip")
        openChat()
        server.down = true
        waitUntil("offline") { shown("No connection to Home.") }
        send("Hello")
        waitUntil("waiting") { shown("1 message waiting") }
        click("Trip")

        server.refusal = 400 to "mensaje_invalido"
        server.down = false

        waitUntil("refused") { shown("1 message not sent") }
    }

    @Test
    fun `over the limit of requests it waits its turn, without passing for offline`() {
        val sessions = (1..12).map { "s$it" to server.session("s$it", "Session $it", unread = 1) }
        sessions.forEach { (id, _) -> server.write(id, "user", "in $id") }
        server.window = 3_000
        openPaired(*sessions.toTypedArray())
        server.limit = 6
        server.answered.clear()
        restart()

        waitUntil("turned away") { server.turnedAway.get() > 0 }
        var offline = false
        waitUntil("all answered") {
            offline = offline || told("Offline")
            server.answered.filter { it.endsWith("/messages") }.toSet().size == sessions.size
        }
        waitUntil("connected") { told("Connected") }
        assertTrue(!offline, "it said Offline")
    }
}
