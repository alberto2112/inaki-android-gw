package dev.inaki.desktop.tools

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isOff
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.devicetools.CommandRequest
import dev.inaki.core.devicetools.CommandResult
import dev.inaki.core.devicetools.CommandRunner
import dev.inaki.desktop.AppOnServer
import dev.inaki.desktop.servers.AgentRow
import dev.inaki.desktop.servers.ToolCount
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The commands an agent asks for, from the switch in its page to the journal. */
@OptIn(ExperimentalTestApi::class)
class CommandsTest : AppOnServer() {
    /** Stands for the shell. */
    private class Shell : CommandRunner {
        val ran = CopyOnWriteArrayList<String>()
        val cut = CopyOnWriteArrayList<String>()
        override val os = "macOS"
        override fun folder(asked: String?) = asked ?: "/Users/ana"
        override suspend fun run(request: CommandRequest): CommandResult {
            ran += request.command
            if (request.command.startsWith("sleep")) {
                try {
                    awaitCancellation()
                } finally {
                    cut += request.command
                }
            }
            return CommandResult.Ended(0, "a secret", timedOut = false, truncated = false)
        }
    }

    private val shell = Shell().also { runner = it }

    private fun waitUntil(what: String, condition: () -> Boolean) = runCatching { compose.waitUntil(10_000, condition) }.getOrElse { throw AssertionError(what, it) }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun waitForGone(text: String) = waitUntil("\"$text\" is still there") { !shows(text) }

    private fun openAgent() {
        openPaired("a" to server.session("a", "Garden"))
        waitFor("Garden")
        click("Garden")
        press("Open Atlas")
        waitFor("Color")
    }

    private fun allow() {
        waitFor("Run commands on this computer")
        click("Run commands on this computer")
        waitFor("Let Atlas run commands here?")
        click("Allow")
        waitUntil("not given") { server.toolsGiven == mapOf("atlas" to listOf("run_on_user_computer")) }
    }

    private fun allowSilent() {
        click("Run without asking")
        waitFor("it is the agent that chooses")
        click("Allow")
        waitUntil("not silent") { compose.onAllNodes(hasText("Run without asking") and isOn()).fetchSemanticsNodes().size == 1 }
    }

    private fun answerOf(call: String) = waitUntil("no answer to $call") { server.toolAnswers.any { it.first == call } }.let { server.toolAnswers.single { it.first == call }.second }

    private fun errorOf(call: String) = answerOf(call).getValue("error").jsonPrimitive.content

    private val run: SemanticsNodeInteraction get() = compose.onNodeWithText("Run")

    @Test
    fun `a server is told the system of the computer`() {
        assertEquals(listOf("macos", "windows", "linux"), listOf("Mac OS X", "Windows 11", "Linux").map(::platformOf))
    }

    @Test
    fun `it is off until the person allows it, having read what it means`() {
        openAgent()
        waitFor("Tools on this computer")
        assertEquals(1, compose.onAllNodes(hasText("Run commands on this computer") and isOff()).fetchSemanticsNodes().size)
        assertFalse(shows("Run without asking"))
        server.askToRun("c0", "ls")
        assertEquals("tool_disabled", errorOf("c0"))

        click("Run commands on this computer")
        waitFor("read and delete your files")
        click("Cancel")
        waitForGone("read and delete your files")
        assertEquals(emptyMap(), server.toolsGiven)
        allow()
        assertEquals(emptyList(), shell.ran)
    }

    @Test
    fun `the servers say how many tools each agent may use, and lead to them`() {
        openPaired()
        press("Servers")
        waitFor("Tools 0/2")
        click("Atlas")
        allow()

        press("Back")
        waitFor("Tools 1/2")
    }

    @Test
    fun `without room for the word, the drawing stands for it`() {
        var width by mutableStateOf(600.dp)
        compose.setContent { Box(Modifier.width(width)) { AgentRow(AgentKey("home", "atlas"), "Atlas", ToolCount(1, 2), onAgent = {}) } }
        assertTrue(shows("Tools 1/2"))

        width = 390.dp
        compose.waitForIdle()
        assertFalse(shows("Tools 1/2"))
        assertTrue(shows("1/2"))
        // Whoever does not see the drawing is still told.
        assertEquals(1, compose.onAllNodes(hasContentDescription("Tools 1/2")).fetchSemanticsNodes().size)
    }

    @Test
    fun `each command is shown whole, and only runs with the button`() {
        openAgent()
        allow()
        // Whatever the person is at.
        press("Back")
        waitForButton("New session")
        server.askToRun("c1", "ls -l\nrm \u202Ex")
        waitFor("Atlas wants to run a command")
        waitFor("rm ⟨U+202E⟩x")
        waitFor("On this computer, in /Users/ana")
        compose.onNode(isDialog()).performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        assertTrue(shows("Atlas wants to run a command"))
        assertEquals(emptyList(), shell.ran)

        click("Run")
        val answer = answerOf("c1")
        assertEquals(listOf("ls -l\nrm \u202Ex"), shell.ran)
        assertEquals("ok", answer.getValue("status").jsonPrimitive.content)
        assertEquals("Mac", answer.getValue("result").jsonObject.getValue("computer").jsonPrimitive.content)
        waitForGone("Atlas wants to run a command")
    }

    @Test
    fun `rejected it does not run, with the button or with Escape`() {
        openAgent()
        allow()
        server.askToRun("c1", "ls")
        waitFor("Atlas wants to run a command")
        click("Reject")
        assertEquals("rejected_by_user", errorOf("c1"))
        waitForGone("Atlas wants to run a command")

        server.askToRun("c2", "ls")
        waitFor("Atlas wants to run a command")
        compose.onNode(isDialog()).performKeyInput { pressKey(Key.Escape) }
        assertEquals("rejected_by_user", errorOf("c2"))
        assertEquals(emptyList(), shell.ran)
    }

    @Test
    fun `a long one has to be seen to its end`() {
        openAgent()
        allow()
        server.askToRun("c1", "ls\n" + "\n".repeat(200) + "rm -rf all")
        waitFor("There is more below")
        Thread.sleep(1_000)
        run.assertIsNotEnabled()

        // The end of it, in view.
        compose.onNodeWithTag("command").performTouchInput { repeat(20) { swipeUp(durationMillis = 50) } }
        waitForGone("There is more below")
        click("Run")
        answerOf("c1")
        assertEquals(1, shell.ran.size)
    }

    @Test
    fun `without asking it runs at once, until the tool is turned off`() {
        openAgent()
        allow()
        allowSilent()
        server.askToRun("c1", "ls")
        answerOf("c1")
        assertEquals(listOf("ls"), shell.ran)
        assertFalse(shows("Atlas wants to run a command"))

        click("Run commands on this computer")
        waitUntil("still given") { server.toolsGiven == emptyMap<String, List<String>>() }
        allow()
        // It asks again.
        assertEquals(1, compose.onAllNodes(hasText("Run without asking") and isOff()).fetchSemanticsNodes().size)
    }

    @Test
    fun `another operator gets nothing until it is shared, and then the question says who asks`() {
        openAgent()
        allow()
        server.askToRun("c1", "ls", by = "Ana")
        assertEquals("tool_disabled", errorOf("c1"))

        click("Share with operators")
        waitFor("Share this computer with operators?")
        click("Cancel")
        waitForGone("Share this computer with operators?")
        assertEquals(1, compose.onAllNodes(hasText("Share with operators") and isOff()).fetchSemanticsNodes().size)
        click("Share with operators")
        waitFor("Share this computer with operators?")
        click("Share")
        waitUntil("the server was not told") {
            server.announced!!.getValue("agents").jsonObject["atlas"]!!.jsonObject["shared_with_operators"]?.jsonPrimitive?.content == "true"
        }

        inSight.value = false
        server.askToRun("c2", "ls", by = "Ana")
        waitFor("Requested by Ana")
        waitUntil("no notice") { notices.questions.size == 1 }
        assertEquals("Atlas wants to run a command: Requested by Ana. Open the app to see it and answer.", notices.questions.values.single())
        click("Run")
        answerOf("c2")
        assertEquals(listOf("ls"), shell.ran)

        allowSilent()
        server.askToRun("c3", "pwd", by = "Ana")
        answerOf("c3")
        assertEquals(listOf("ls", "pwd"), shell.ran)
    }

    @Test
    fun `what the server cancels ends, asked or running, and is not answered`() {
        openAgent()
        allow()
        server.askToRun("c1", "ls")
        waitFor("Atlas wants to run a command")
        server.say("device.tool_cancel", """{"call_id":"c1"}""")
        waitForGone("Atlas wants to run a command")
        assertEquals(emptyList(), shell.ran)

        allowSilent()
        server.askToRun("c2", "sleep 300")
        waitUntil("not run") { shell.ran.size == 1 }
        server.say("device.tool_cancel", """{"call_id":"c2"}""")
        waitUntil("not cut") { shell.cut.size == 1 }
        assertEquals(emptyList(), server.toolAnswers.map { it.first })
    }

    @Test
    fun `with nobody at the window a notice calls them, without the command`() {
        openAgent()
        allow()
        inSight.value = false
        server.askToRun("c1", "cat passwords")
        waitUntil("no notice") { notices.questions.size == 1 }
        assertEquals("Atlas wants to run a command: Open the app to see it and answer.", notices.questions.values.single())

        inSight.value = true
        waitUntil("the notice stays") { notices.questions.isEmpty() }
        inSight.value = false
        waitUntil("no second notice") { notices.questions.size == 1 }
        click("Reject")
        waitUntil("the notice stays") { notices.questions.isEmpty() }
    }

    @Test
    fun `an older server is said`() {
        server.knowsCommands = false
        openAgent()
        allow()
        waitFor("Home needs an update")
    }

    @Test
    fun `what was run is in the journal, and the permission is kept`() {
        openAgent()
        allow()
        server.askToRun("c1", "make all")
        waitFor("Atlas wants to run a command")
        click("Run")
        answerOf("c1")
        val before = server.listening.get()
        restart()
        waitUntil("not listening") { server.listening.get() > before }
        press("Settings")
        compose.onNodeWithText("See what was done").performScrollTo()
        click("See what was done")
        waitFor("Command \"make all\"")
        waitFor("Folder: /Users/ana")
        waitFor("Done")
        assertFalse(shows("a secret"))
        press("Back")
        waitFor("Media cache limit")

        server.askToRun("c2", "sleep 1")
        waitUntil("not asked: ${server.toolAnswers}") { shows("Atlas wants to run a command") }
        click("Run")
        waitUntil("not run") { shell.ran.size == 2 }
        // Closing the app ends it.
        restart()
        assertEquals(listOf("sleep 1"), shell.cut)
    }

    @Test
    fun `where commands are not run there is no trace of them`() {
        runner = null
        openAgent()
        assertFalse(shows("Tools on this computer"))
        press("Back")
        press("Settings")
        waitFor("Media cache limit")
        assertFalse(shows("See what was done"))
        press("Back")
        press("Servers")
        waitFor("Atlas")
        assertFalse(shows("Tools"))
        // It says what it is, and offers nothing.
        waitUntil("it did not say what it is") { server.announced != null }
        assertEquals(0, server.announced!!.getValue("tools").jsonArray.size)
        assertEquals(emptyMap(), server.toolsGiven)
    }
}
