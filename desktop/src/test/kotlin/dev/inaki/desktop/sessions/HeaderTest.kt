package dev.inaki.desktop.sessions

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.dragAndDrop
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import dev.inaki.desktop.AppOnServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What is over the list of sessions: one line of buttons, whose place the search takes while there is one. */
@OptIn(ExperimentalTestApi::class)
class HeaderTest : AppOnServer() {
    private val buttons = listOf("New session", "New ephemeral session", "Search sessions", "Library", "Settings", "Servers")
    private val field get() = compose.onNode(hasSetTextAction())

    private fun openTwo() {
        openPaired("a" to server.session("a", "Garden"), "b" to server.session("b", "Trip"))
        waitFor("Garden")
    }

    private fun fields() = compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size

    private fun search(text: String) {
        press("Search sessions")
        field.assertIsFocused().performTextInput(text)
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Garden")).fetchSemanticsNodes().isEmpty() }
    }

    private fun assertNoSearch() {
        waitFor("Garden")
        compose.onNodeWithText("Trip").assertIsDisplayed()
        assertEquals(0, fields())
        waitForButton("New session")
    }

    @Test
    fun `the search is a button until it is pressed, and closing it brings everything back`() {
        openTwo()
        assertEquals(0, fields())

        search("tri")
        press("Close search")

        assertNoSearch()
    }

    @Test
    fun `escape closes the search`() {
        openTwo()
        search("tri")

        field.performKeyInput { pressKey(Key.Escape) }

        assertNoSearch()
    }

    @Test
    fun `with the list as narrow as it gets every button is whole, in one line`() {
        openTwo()
        compose.onNodeWithTag("list edge").performMouseInput { dragAndDrop(center, center + Offset(-3_000f, 0f)) }

        val places = buttons.map { compose.onNodeWithContentDescription(it).fetchSemanticsNode().boundsInRoot }

        assertEquals(1, places.map { it.center.y }.toSet().size, "$places")
        places.zipWithNext { left, right -> assertTrue(left.right <= right.left, "$places") }
        assertTrue(places.all { it.width >= 40f }, "$places")
        assertTrue(places.last().right <= 300f - 16f, "$places")
    }

    @Test
    fun `the button of the servers says how they are`() {
        openTwo()
        waitForButton("Connected")

        server.down = true

        compose.waitUntil(20_000) { compose.onAllNodes(hasContentDescription("Offline")).fetchSemanticsNodes().isNotEmpty() }
        press("Servers")
        waitFor("Add server")
    }
}
