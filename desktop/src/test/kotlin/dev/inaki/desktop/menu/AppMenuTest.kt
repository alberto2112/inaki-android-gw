package dev.inaki.desktop.menu

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.rightClick
import dev.inaki.desktop.AppOnServer
import dev.inaki.desktop.audio.SoundState
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the lines of the menu, and their keys, do on the screens. */
@OptIn(ExperimentalTestApi::class)
class AppMenuTest : AppOnServer() {
    private val menu by lazy { runBlocking { appMenu(mainWindow) } }
    private val lines get() = (listOf(menu.file) + menu.rest + menu.window).flatMap { it.lines }

    private fun line(name: String) = lines.filterIsInstance<Line.Does>().singleOrNull { it.name() == name } ?: throw AssertionError("No \"$name\" in ${lines.filterIsInstance<Line.Does>().map { it.name() }}")

    private fun can(name: String) = compose.runOnIdle { line(name).can() }

    /** As the bar does: only what can be done. */
    private fun choose(name: String) {
        waitUntil("\"$name\" cannot be chosen") { can(name) }
        compose.runOnIdle { line(name).go() }
    }

    private fun waitUntil(what: String, condition: () -> Boolean) = runCatching { compose.waitUntil(10_000, condition) }
        .getOrElse { throw AssertionError(what, it) }

    private fun chosen(name: String) = compose.onAllNodes(isSelected() and hasText(name, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun openTwo() {
        openPaired(
            "in" to server.session("in", null, kind = "bandeja", updated = "2026-01-01T10:00:00Z"),
            "a" to server.session("a", "Garden", updated = "2026-01-02T10:00:00Z"),
            "b" to server.session("b", "Trip", updated = "2026-01-03T10:00:00Z"),
        )
        waitFor("Garden")
    }

    private val keys get() = (lines + menu.about + menu.hideOthers).mapNotNull {
        when (it) {
            is Line.Does -> it.keys
            is Line.System -> it.keys
            Line.Apart -> null
        }
    }

    @Test
    fun `no two lines have the same keys`() {
        val all = keys + Keys("h") + Keys("q")
        assertEquals(all.distinct(), all)
    }

    @Test
    fun `the keys for writing are left to the text fields`() {
        val writing = listOf("x", "c", "v", "a", "z", Keys.UP, Keys.DOWN, Keys.LEFT, Keys.RIGHT).flatMap { listOf(Keys(it), Keys(it, shift = true)) }
        assertEquals(emptyList(), keys.filter { it in writing })
    }

    @Test
    fun `before there is a server only the window can be brought`() {
        open()
        waitFor("Servers")
        assertEquals(listOf("Show Iñaki"), compose.runOnIdle { lines.filterIsInstance<Line.Does>().filter { it.can() }.map { it.name() } })
    }

    @Test
    fun `the sessions are walked in the order of the list, whatever is on screen`() {
        openTwo()
        assertFalse(can("Mark as unread"))
        choose("Next Session")
        waitUntil("not the inbox") { chosen("Inbox") }
        assertFalse(can("Previous Session"))
        // The inbox has no name nor folder of its own.
        waitUntil("the inbox is not open") { can("Mark as unread") }
        assertFalse(can("Rename…"))
        assertFalse(can("Move to folder…"))

        choose("Next Session")
        waitUntil("not the first") { chosen("Trip") }
        choose("Servers")
        waitUntil("still in the sessions") { !can("Servers") }
        choose("Next Session")
        waitUntil("not the last") { chosen("Garden") }
        assertFalse(can("Next Session"))
        choose("Previous Session")
        waitUntil("not back") { chosen("Trip") }
    }

    @Test
    fun `the ones of a folded folder are passed over`() {
        openTwo()
        compose.onNodeWithText("Trip").performMouseInput { rightClick() }
        waitFor("Move to folder")
        click("Move to folder")
        waitFor("Create and move")
        compose.onNodeWithText("Name").performTextInput("Away")
        click("Create and move")
        waitUntil("not filed") { compose.onAllNodes(hasText("Create and move")).fetchSemanticsNodes().isEmpty() }
        click("Away")
        waitUntil("not folded") { compose.onAllNodes(hasText("1 session")).fetchSemanticsNodes().isEmpty() }

        choose("Next Session")
        waitUntil("not the inbox") { chosen("Inbox") }
        choose("Next Session")
        waitUntil("not past the folder") { chosen("Garden") }
        choose("Previous Session")
        waitUntil("not back") { chosen("Inbox") }
    }

    @Test
    fun `the open session is marked, renamed, filed and deleted, asking as with the mouse`() {
        openTwo()
        click("Garden")
        choose("Rename…")
        waitFor("Save")
        // What is behind a dialog is not to change.
        assertFalse(can("Next Session"))
        assertFalse(can("New session"))
        assertFalse(can("Servers"))
        click("Cancel")
        choose("Move to folder…")
        waitFor("Create and move")
        click("Cancel")
        choose("Delete session…")
        waitFor("Delete the session?")
        assertFalse(can("Next Session"))
        click("Cancel")
        choose("Mark as unread")
        waitUntil("left open, it would be read again") { !chosen("Garden") }
    }

    @Test
    fun `searching goes to the field, also from the servers`() {
        openTwo()
        choose("Servers")
        waitUntil("still in the sessions") { !can("Servers") }
        choose("Search sessions")
        waitFor("Garden")
        compose.onNode(hasSetTextAction() and hasText("Search sessions")).assertIsFocused().performTextInput("Tri")
        waitUntil("not searched") { compose.onAllNodes(hasText("Garden")).fetchSemanticsNodes().isEmpty() }
        choose("Search sessions")
        compose.onNode(hasSetTextAction() and hasText("Search sessions")).assertIsFocused()
    }

    @Test
    fun `a server being written is not left for a key`() {
        openTwo()
        choose("Servers")
        waitFor("Add server")
        click("Add server")
        waitFor("Save")
        assertFalse(can("Sessions"))
        assertFalse(can("New session"))
        assertFalse(can("Next Session"))
    }

    @Test
    fun `a new session starts with the only agent there is`() {
        openTwo()
        choose("Servers")
        choose("New session")
        waitUntil("no session was created") { compose.onAllNodes(isSelected()).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `with several agents it asks which one the new session is with`() {
        server.agents = """[{"id":"atlas","nombre":"Atlas","descripcion":""},{"id":"nova","nombre":"Nova","descripcion":""}]"""
        openTwo()
        choose("Servers")
        choose("New session")
        waitFor("Nova")
        click("Nova")
        waitUntil("no session was created") { compose.onAllNodes(isSelected()).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `what sounds is paused, moved and stopped`() {
        server.files["a1"] = "a1".toByteArray()
        server.write("a", "assistant", "Listen", ""","adjuntos":[{"file_id":"a1","nombre":"a1.mp3","mime":"audio/mpeg","tamano":2048,"duracion_ms":65000}]""")
        openTwo()
        assertFalse(can("Play"))
        assertFalse(can("Stop"))
        click("Garden")
        waitFor("Listen")
        compose.onAllNodes(hasContentDescription("Play")).onLast().performClick()
        choose("Pause")
        assertEquals(SoundState.PAUSED, sounds.last.state.value)
        choose("Play")
        assertEquals(SoundState.PLAYING, sounds.last.state.value)
        choose("Forward 5 seconds")
        choose("Forward 5 seconds")
        choose("Back 5 seconds")
        assertEquals(5_000, sounds.last.position)
        assertFalse(can("Next audio"))
        choose("Stop")
        waitUntil("still loaded") { !can("Stop") }
        assertTrue(sounds.last.closed)
    }
}
