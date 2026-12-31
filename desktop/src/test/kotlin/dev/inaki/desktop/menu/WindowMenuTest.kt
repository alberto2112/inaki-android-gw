package dev.inaki.desktop.menu

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import dev.inaki.desktop.InakiTheme
import dev.inaki.desktop.MainWindow
import dev.inaki.desktop.UiThreadRule
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule

/** The menu where the system has no bar for it, and the window shows its own. */
@OptIn(ExperimentalTestApi::class)
class WindowMenuTest {
    @get:Rule(order = 0)
    val uiThread = UiThreadRule()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private val language = Locale.getDefault()

    @BeforeTest
    fun inEnglish() = Locale.setDefault(Locale.ENGLISH)

    @AfterTest
    fun inItsOwn() = Locale.setDefault(language)

    private val done = mutableListOf<String>()

    private fun choice(name: String, keys: Pressed? = null, can: Boolean = true) = Choice({ name }, keys, { can }, { done += name })

    private val open = OpenMenu(
        listOf(
            Shown("File", listOf(listOf(choice("New", Pressed(Key.N, control = true, shift = true)), choice("Reopen", can = false)), listOf(choice("Quit")))),
            Shown("View", listOf(listOf(choice("Servers")))),
        ),
    )

    private fun show() = compose.setContent {
        InakiTheme {
            Column {
                WindowMenu(open)
                Text("Behind")
            }
        }
    }

    private fun isThere(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun take(key: Key, control: Boolean = false) = compose.runOnIdle { open.take(Pressed(key, control = control)) }

    @Test
    fun `it has what the bar of the Mac has, and what a window needs`() {
        val asked = mutableListOf<String>()
        val menus = runBlocking { windowMenus(appMenu(MainWindow()), { asked += "close" }, { asked += "quit" }, { asked += "full" }) }
        assertEquals(listOf("File", "View", "Session", "Playback"), menus.map { it.name })
        assertEquals(
            listOf(listOf("New session", "New ephemeral session"), listOf("Settings…"), listOf("Close Window", "Quit Iñaki")),
            menus.first().parts.map { part -> part.map { it.name() } },
        )
        val all = menus.flatMap { it.parts.flatten() }
        listOf("Close Window", "Quit Iñaki", "Enter Full Screen").forEach { name -> all.single { it.name() == name }.go() }
        assertEquals(listOf("close", "quit", "full"), asked)
        assertEquals(listOf("Ctrl+W", "Ctrl+Q", "F11"), listOf("Close Window", "Quit Iñaki", "Enter Full Screen").map { name -> all.single { it.name() == name }.keys?.label("Shift") })
        assertEquals("Ctrl+Mayús+N", all.single { it.name() == "New ephemeral session" }.keys?.label("Mayús"))
        assertEquals("Alt+↑", all.single { it.name() == "Previous Session" }.keys?.label("Shift"))
    }

    @Test
    fun `what is chosen is done, and the menu closes`() {
        show()
        assertFalse(isThere("New"))
        compose.onNodeWithText("File").performClick()
        compose.onNodeWithText("New").assertIsEnabled()
        compose.onNodeWithText("Reopen").assertIsNotEnabled()
        assertTrue(isThere("Ctrl+Shift+N"))
        compose.onNodeWithText("New").performClick()
        compose.waitForIdle()
        assertEquals(listOf("New"), done)
        assertFalse(isThere("Quit"))
    }

    @Test
    fun `with one open the pointer goes over the others, and a click closes it`() {
        show()
        compose.onNodeWithText("View").performMouseInput { moveTo(center) }
        compose.waitForIdle()
        assertFalse(isThere("Servers"))
        compose.onNodeWithText("File").performMouseInput { click() }
        compose.waitForIdle()
        assertTrue(isThere("Quit"))
        compose.onNodeWithText("View").performMouseInput { moveTo(center) }
        compose.waitForIdle()
        assertTrue(isThere("Servers"))
        assertFalse(isThere("Quit"))
        // Whoever goes to it to click wants it open, and going over it already did.
        compose.onNodeWithText("View").performMouseInput { click() }
        compose.waitForIdle()
        assertTrue(isThere("Servers"))
        compose.onNodeWithText("View").performMouseInput { click() }
        compose.waitForIdle()
        assertFalse(isThere("Servers"))

        compose.onNodeWithText("File").performMouseInput { click() }
        compose.onNodeWithText("Behind").performMouseInput { moveTo(bottomRight); click() }
        compose.waitForIdle()
        assertFalse(isThere("Quit"))
        assertEquals(emptyList(), done)
    }

    @Test
    fun `the keyboard goes over what can be done`() {
        show()
        assertFalse(take(Key.DirectionDown), "closed, the arrows are of whoever writes")
        assertTrue(take(Key.F10))
        compose.waitForIdle()
        assertTrue(isThere("Quit"))
        // New, and then Quit: what is between them cannot be done.
        repeat(2) { assertTrue(take(Key.DirectionDown)) }
        assertTrue(take(Key.Enter))
        assertEquals(listOf("Quit"), done)
        assertEquals(null, open.at)

        take(Key.F10)
        take(Key.DirectionRight)
        take(Key.DirectionUp)
        take(Key.Enter)
        assertEquals(listOf("Quit", "Servers"), done)

        take(Key.F10)
        // From the first it goes round to the last.
        take(Key.DirectionLeft)
        assertEquals(1, open.at)
        assertTrue(take(Key.A), "it would be written behind the menu")
        assertTrue(take(Key.Escape))
        assertEquals(null, open.at)
        assertFalse(take(Key.A))
    }

    @Test
    fun `the keys of a line are still its own with a menu open`() {
        show()
        take(Key.F10)
        assertFalse(take(Key.N, control = true))
        assertEquals(null, open.at)
    }
}
