package dev.inaki.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import dev.inaki.desktop.menu.Line
import dev.inaki.desktop.menu.appMenu
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking

/** The instructions of a session. */
@OptIn(ExperimentalTestApi::class)
class InstructionsTest : AppOnServer() {
    private val lines by lazy { runBlocking { appMenu(mainWindow) }.let { menu -> (listOf(menu.file) + menu.rest).flatMap { it.lines } } }

    private fun line(name: String) = lines.filterIsInstance<Line.Does>().single { it.name() == name }

    private fun can(name: String) = compose.runOnIdle { line(name).can() }

    private fun waitUntil(what: String, condition: () -> Boolean) = runCatching { compose.waitUntil(10_000, condition) }.getOrElse { throw AssertionError(what, it) }

    private val editor get() = compose.onNode(hasSetTextAction())

    private fun openGarden() {
        server.instructions["a"] = "Be **brief**."
        openPaired("a" to server.session("a", "Garden"), "b" to server.session("b", "Trip"))
        waitFor("Garden")
        click("Garden")
        compose.onNodeWithContentDescription("Session instructions").performClick()
        waitFor("Be **brief**.")
    }

    @Test
    fun `they are read, seen as they read, changed and saved`() {
        openGarden()
        waitFor("13/")
        compose.onNodeWithText("Save").assertIsNotEnabled()
        click("Preview")
        waitFor("Be brief.")
        click("Edit")
        waitFor("Be **brief**.")
        editor.performTextReplacement("Be long.")
        click("Save")
        waitFor("Instructions saved.")
        assertEquals("Be long.", server.instructions["a"])
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Trip")
    }

    @Test
    fun `what is not saved is not lost for a key, a message or by going back`() {
        openGarden()
        editor.performTextReplacement("Half written")
        waitUntil("a key could lose it") { !can("Sessions") }
        assertFalse(can("New session"))
        // As a notification does.
        mainWindow.show(serverId to "b")
        waitFor("Message")
        click("Garden")
        waitUntil("the line cannot be chosen") { can("Session instructions") }
        compose.runOnIdle { line("Session instructions").go() }
        waitFor("Half written")

        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Discard changes?")
        click("Keep editing")
        waitFor("Half written")
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Discard changes?")
        click("Discard")
        waitFor("Trip")
        assertEquals("Be **brief**.", server.instructions["a"])
        compose.onNodeWithContentDescription("Session instructions").performClick()
        waitFor("Be **brief**.")
    }

    @Test
    fun `without connection they wait to be sent`() {
        openGarden()
        server.down = true
        editor.performTextReplacement("Later")
        click("Save")
        waitFor("They will be sent once")
        waitFor("Waiting for the connection")
    }

    @Test
    fun `left without changes, they are read again the next time`() {
        openGarden()
        compose.runOnIdle { line("Sessions").go() }
        waitFor("Message")
        // As the phone does.
        server.instructions["a"] = "Be kind."
        compose.onNodeWithContentDescription("Session instructions").performClick()
        waitFor("Be kind.")
    }
}
