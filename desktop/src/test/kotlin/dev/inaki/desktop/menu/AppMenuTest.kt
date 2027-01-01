package dev.inaki.desktop.menu

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.rightClick
import com.sun.jna.Callback
import com.sun.jna.Function
import dev.inaki.desktop.AppOnServer
import dev.inaki.desktop.audio.SoundState
import dev.inaki.desktop.mac.ObjectiveC
import dev.inaki.desktop.mac.onMac
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue

/** What the lines of the menu, and their keys, do on the screens. */
@OptIn(ExperimentalTestApi::class)
class AppMenuTest : AppOnServer() {
    private val menu by lazy { runBlocking { appMenu(mainWindow) } }
    private val lines get() = (listOf(menu.file) + menu.rest + menu.window).flatMap { it.lines }

    private fun line(name: String) = lines.filterIsInstance<Line.Does>().singleOrNull { it.name() == name } ?: throw AssertionError("No \"$name\" in ${lines.filterIsInstance<Line.Does>().map { it.name() }}")

    private fun can(name: String) = compose.runOnIdle { line(name).can() }

    /** As the bar does: only what can be done. */
    private fun choose(name: String) {
        // The line itself may change with what it does, as Play and Pause.
        waitUntil("\"$name\" cannot be chosen") { runCatching { can(name) }.getOrDefault(false) }
        compose.runOnIdle { line(name).go() }
    }

    private fun waitUntil(what: String, condition: () -> Boolean) = runCatching { compose.waitUntil(10_000, condition) }
        .getOrElse { throw AssertionError(what, it) }

    private fun chosen(name: String) = compose.onAllNodes(isSelected() and hasText(name, substring = true)).fetchSemanticsNodes().isNotEmpty()

    /** The chosen line is whole in the list: with its height, which is the one of any other. */
    private fun assertWhole() {
        compose.waitForIdle()
        val line = compose.onNode(isSelected() and hasText("Session", substring = true)).assertIsDisplayed().fetchSemanticsNode()
        assertEquals(line.size.height.toFloat(), line.boundsInRoot.height, 1f)
    }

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

    private fun shortcuts(onClose: () -> Unit = {}, onQuit: () -> Unit = {}, onFullScreen: () -> Unit = {}) =
        Shortcuts(runBlocking { windowMenus(menu, onClose, onQuit, onFullScreen) })

    @Test
    fun `without a menu bar the keys writing needs, and the ones of the desktop, are left alone`() {
        val all = shortcuts().all
        val writing = listOf(Key.X, Key.C, Key.V, Key.A, Key.Z, Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)
        assertEquals(emptyList(), all.filter { it.control && it.key in writing })
        assertEquals(emptyList(), all.filter { it.control && it.alt })
        // A key alone writes, but for this one.
        assertEquals(listOf(Pressed(Key.F11)), all.filter { !it.control && !it.alt })
    }

    @Test
    fun `without a menu bar the same keys do the same, with Control and Alt`() {
        openTwo()
        click("Trip")
        val shortcuts = shortcuts()

        waitUntil("it cannot step") { can("Next Session") }
        compose.runOnIdle { assertTrue(shortcuts.take(Pressed(Key.DirectionDown, alt = true))) }
        waitUntil("Garden is not chosen") { chosen("Garden") }
        compose.runOnIdle { assertTrue(shortcuts.take(Pressed(Key.Two, control = true))) }
        waitFor("Servers")

        compose.runOnIdle {
            assertFalse(shortcuts.take(Pressed(Key.Two)))
            assertFalse(shortcuts.take(Pressed(Key.DirectionDown, control = true, alt = true)))
        }
    }

    @Test
    fun `without a menu bar the window has its own keys`() {
        val asked = mutableListOf<String>()
        val shortcuts = shortcuts({ asked += "close" }, { asked += "quit" }, { asked += "full" })
        listOf(Pressed(Key.W, control = true), Pressed(Key.Q, control = true), Pressed(Key.F11)).forEach { assertTrue(shortcuts.take(it)) }
        assertEquals(listOf("close", "quit", "full"), asked)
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
    fun `the ones of a folded folder are passed over`() = passesOver {
        click("Away")
        waitUntil("not folded") { compose.onAllNodes(hasText("1 session")).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun `the ones of a hidden folder are passed over`() = passesOver {
        click("Hide read folders")
        waitUntil("not hidden") { compose.onAllNodes(hasText("Away")).fetchSemanticsNodes().isEmpty() }
    }

    /** Files one of two sessions in a folder, puts it out of sight, and walks the list. */
    private fun passesOver(hide: () -> Unit) {
        openTwo()
        compose.onNodeWithText("Trip").performMouseInput { rightClick() }
        waitFor("Move to folder")
        click("Move to folder")
        waitFor("Create and move")
        compose.onNodeWithText("Name").performTextInput("Away")
        click("Create and move")
        waitUntil("not filed") { compose.onAllNodes(hasText("Create and move")).fetchSemanticsNodes().isEmpty() }
        hide()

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
        compose.onNode(hasSetTextAction() and hasContentDescription("Search sessions")).assertIsFocused().performTextInput("Tri")
        waitUntil("not searched") { compose.onAllNodes(hasText("Garden")).fetchSemanticsNodes().isEmpty() }
        choose("Search sessions")
        compose.onNode(hasSetTextAction() and hasContentDescription("Search sessions")).assertIsFocused()
    }

    @Test
    fun `what a search leaves out of the list can still be done to the open session`() {
        openTwo()
        click("Garden")
        choose("Search sessions")
        compose.onNode(hasSetTextAction() and hasContentDescription("Search sessions")).performTextInput("Tri")
        waitUntil("not searched") { compose.onAllNodes(isSelected()).fetchSemanticsNodes().isEmpty() }
        assertTrue(can("Mark as unread"))
        choose("Rename…")
        waitFor("Save")
        waitUntil("not its name") { compose.onAllNodes(hasSetTextAction() and hasText("Garden")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `a session chosen out of sight comes into it, also from the servers`() {
        val names = (10..60).map { "Session $it" }
        openPaired(*names.mapIndexed { i, name -> "s$i" to server.session("s$i", name, updated = "2026-01-02T10:00:${59 - i}Z") }.toTypedArray())
        waitFor(names.first())
        click(names.first())
        repeat(20) { choose("Next Session") }
        waitUntil("not in sight") { chosen(names[20]) }
        assertWhole()

        choose("Servers")
        waitUntil("still in the sessions") { !can("Servers") }
        choose("Next Session")
        waitUntil("not in sight from the servers") { chosen(names[21]) }
        assertWhole()
        repeat(21) { choose("Previous Session") }
        waitUntil("not back in sight") { chosen(names[0]) }
        assertWhole()
    }

    @Test
    fun `a picture looked at is not left behind`() {
        server.files["f1"] = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(80, 40, BufferedImage.TYPE_INT_RGB), "png", it) }.toByteArray()
        server.write("b", "assistant", "Look", ""","adjuntos":[{"file_id":"f1","nombre":"sea.png","mime":"image/png","tamano":250}]""")
        openTwo()
        click("Trip")
        waitFor("Look")
        waitUntil("no picture") { compose.onAllNodes(hasContentDescription("sea.png") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(can("Next Session"))
        press("sea.png")
        waitUntil("not large") { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty() }
        for (line in listOf("Next Session", "New session", "Mark as unread", "Delete session…", "Search sessions", "Servers")) assertFalse(can(line), line)
        press("Close")
        waitUntil("still covered") { can("Next Session") }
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
    fun `it asks which one also while searching, which goes on`() {
        server.agents = """[{"id":"atlas","nombre":"Atlas","descripcion":""},{"id":"nova","nombre":"Nova","descripcion":""}]"""
        openTwo()
        choose("Search sessions")
        compose.onNode(hasSetTextAction() and hasContentDescription("Search sessions")).performTextInput("Tri")
        choose("New session")
        waitFor("Nova")
        compose.onNode(hasSetTextAction() and hasText("Tri")).assertExists()
    }

    @Test
    fun `a search left for the servers is there on coming back`() {
        openTwo()
        choose("Search sessions")
        compose.onNode(hasSetTextAction() and hasContentDescription("Search sessions")).performTextInput("Tri")
        choose("Servers")
        waitUntil("still in the sessions") { !can("Servers") }
        click("See sessions")
        waitFor("Trip")
        compose.onNode(hasSetTextAction() and hasText("Tri")).assertExists()
        assertTrue(compose.onAllNodes(hasText("Garden")).fetchSemanticsNodes().isEmpty())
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

    private interface Twice : Callback {
        fun invoke(number: Int): Int
    }

    private fun twice() = object : Twice {
        override fun invoke(number: Int) = 2 * number
    }

    /** What macOS was given for the menu goes on being there for it, though nobody here remembers it. */
    @Test
    fun `what the system may call is not collected`() {
        assumeTrue(onMac)
        val forgotten = WeakReference(twice())
        val (given, pointer) = twice().let { WeakReference(it) to ObjectiveC.pointerTo(it) }

        repeat(20) {
            if (forgotten.get() == null) return@repeat
            System.gc()
            Thread.sleep(20)
        }

        assertNull(forgotten.get(), "nothing was collected, so this shows nothing")
        assertNotNull(given.get())
        assertEquals(42, Function.getFunction(pointer).invokeInt(arrayOf(21)))
    }
}
