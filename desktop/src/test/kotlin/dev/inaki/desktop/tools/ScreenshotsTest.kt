package dev.inaki.desktop.tools

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isOff
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import dev.inaki.core.devicetools.CommandRequest
import dev.inaki.core.devicetools.CommandResult
import dev.inaki.core.devicetools.CommandRunner
import dev.inaki.desktop.AppOnServer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.serialization.json.jsonPrimitive

/** The screenshots an agent asks for, from the switch in its page to the journal. */
@OptIn(ExperimentalTestApi::class)
class ScreenshotsTest : AppOnServer() {
    init {
        runner = object : CommandRunner {
            override val os = "macOS"
            override fun folder(asked: String?) = "/"
            override suspend fun run(request: CommandRequest) = CommandResult.NotStarted("no")
        }
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun waitUntil(what: String, condition: () -> Boolean) = runCatching { compose.waitUntil(10_000, condition) }.getOrElse { throw AssertionError(what, it) }

    private fun errorOf(call: String): String {
        waitUntil("no answer to $call") { server.toolAnswers.any { it.first == call } }
        return server.toolAnswers.single { it.first == call }.second.getValue("error").jsonPrimitive.content
    }

    private fun sent(call: String) = waitUntil("$call was not sent") { server.pictures.containsKey(call) }.let { server.pictures.getValue(call) }

    private fun openAgent() {
        openPaired("a" to server.session("a", "Garden"))
        waitFor("Garden")
        click("Garden")
        press("Open Atlas")
        waitFor("Color")
    }

    private fun allow() {
        click("Take screenshots of this computer")
        waitFor("Let Atlas take screenshots here?")
        click("Allow")
        waitUntil("not given") { server.toolsGiven == mapOf("atlas" to listOf("take_screenshot")) }
    }

    @Test
    fun `it is off until the person allows it, and then the system is asked too`() {
        openAgent()
        waitFor("Take screenshots of this computer")
        server.askForScreen("s0")
        assertEquals("tool_disabled", errorOf("s0"))
        assertEquals(0, screen.asked.get())

        allow()
        assertEquals(1, screen.asked.get())
        assertEquals(0, screen.taken.get())
        // The commands are another permission.
        assertEquals(1, compose.onAllNodes(hasText("Run commands on this computer") and isOff()).fetchSemanticsNodes().size)
    }

    @Test
    fun `it is shown, and only sent with the button`() {
        openAgent()
        allow()
        server.askForScreen("s1")
        waitFor("Atlas wants a screenshot")
        waitForButton("The screenshot")
        compose.onNode(isDialog()).performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        assertEquals(emptySet(), server.pictures.keys.toSet())

        click("Send")
        assertContentEquals(screen.jpeg, sent("s1"))

        server.askForScreen("s2")
        waitFor("Atlas wants a screenshot")
        click("Reject")
        assertEquals("rejected_by_user", errorOf("s2"))
        assertEquals(setOf("s1"), server.pictures.keys.toSet())
    }

    @Test
    fun `without asking it is sent at once, and the journal says so`() {
        openAgent()
        allow()
        click("Send without asking")
        waitFor("see your screen at any moment")
        click("Allow")
        waitUntil("not silent") { !shows("see your screen at any moment") }
        server.askForScreen("s1")
        assertContentEquals(screen.jpeg, sent("s1"))
        assertFalse(shows("Atlas wants a screenshot"))

        click("See what was done")
        waitFor("Screenshot")
        waitFor("Done")
    }

    @Test
    fun `without the permission of the system the agent and the person are told`() {
        screen.allowed = false
        openAgent()
        allow()
        waitFor("macOS does not let Inaki record the screen")
        server.askForScreen("s1")
        assertEquals("permission_denied", errorOf("s1"))
        assertFalse(shows("Atlas wants a screenshot"))
    }

    @Test
    fun `with nobody at the window a notice calls them`() {
        openAgent()
        allow()
        inSight.value = false
        server.askForScreen("s1")
        waitUntil("no notice") { notices.questions.size == 1 }
        assertEquals("Atlas wants a screenshot: Open the app to see it and answer.", notices.questions.values.single())
    }
}
