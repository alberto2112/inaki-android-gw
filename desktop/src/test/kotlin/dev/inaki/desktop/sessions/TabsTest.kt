package dev.inaki.desktop.sessions

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import dev.inaki.desktop.AppOnServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The tabs of the servers or the agents are put in order with the mouse, as with a finger on the phone. */
@OptIn(ExperimentalTestApi::class)
class TabsTest : AppOnServer() {
    private fun waitUntil(what: String, condition: () -> Boolean) = runCatching { compose.waitUntil(10_000, condition) }.getOrElse { throw AssertionError(what, it) }

    private fun named(name: String) = hasText(name) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)

    private fun tab(name: String) = compose.onNode(named(name))

    private fun areThere(names: List<String>) = names.all { compose.onAllNodes(named(it)).fetchSemanticsNodes().size == 1 }

    private fun orderOf(names: List<String>) = names.sortedBy { tab(it).fetchSemanticsNode().positionInRoot.x }

    private fun isChosen(name: String) = compose.onAllNodes(isSelected() and hasText(name) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)).fetchSemanticsNodes().size == 1

    private fun openWith(names: List<String>) {
        server.agents = names.joinToString(",", "[", "]") { """{"id":"$it","nombre":"$it","descripcion":""}""" }
        openPaired(*names.map { "s$it" to server.session("s$it", "Talk with $it").replace("\"agent_id\":\"atlas\"", "\"agent_id\":\"$it\"") }.toTypedArray())
        press("Settings")
        waitFor("By agent")
        click("By agent")
        press("Back")
        waitFor("Talk with ${names.first()}")
    }

    /** Takes the tab [name] by its middle, goes [by] so far in small steps, and does [then] before letting go. */
    private fun drag(name: String, by: Float, then: () -> Unit = {}) {
        val grabbed = tab(name).fetchSemanticsNode().boundsInRoot.center.x - tabs().left
        val tabs = compose.onNodeWithTag("tabs")
        tabs.performMouseInput {
            moveTo(Offset(grabbed, centerY))
            press()
            repeat(10) { moveBy(Offset(by / 10, 0f)) }
        }
        then()
        tabs.performMouseInput { release() }
    }

    private fun tabs() = compose.onNodeWithTag("tabs").fetchSemanticsNode().boundsInRoot

    @Test
    fun `a tab is dragged to its place, which is kept`() {
        val names = listOf("Atlas", "Nova", "Vera")
        openWith(names)
        assertEquals(names, orderOf(names))
        val steps = tab("Vera").fetchSemanticsNode().positionInRoot.x - tab("Atlas").fetchSemanticsNode().positionInRoot.x
        drag("Atlas", steps) {
            // The others make room for it while it is held.
            waitUntil("there is no room") { orderOf(names) == listOf("Nova", "Vera", "Atlas") }
        }
        waitUntil("it is not in its place") { orderOf(names) == listOf("Nova", "Vera", "Atlas") }
        drag("Vera", -steps)
        waitUntil("it did not come back") { orderOf(names) == listOf("Vera", "Nova", "Atlas") }
        // It was only moved.
        assertTrue(isChosen("Atlas"))

        waitForKeptOrder("Vera", "Nova", "Atlas")
        restart()
        // Their talks have these names too, and may be there before the tabs.
        waitUntil("the order was not kept") { areThere(names) && orderOf(names) == listOf("Vera", "Nova", "Atlas") }
    }

    @Test
    fun `a click that shakes still chooses the tab`() {
        val names = listOf("Atlas", "Nova")
        openWith(names)
        drag("Nova", -4f)
        waitUntil("it was not chosen") { isChosen("Nova") }
        assertEquals(names, orderOf(names))
    }

    @Test
    fun `held at the end of the line, the tabs move to reach the ones out of sight`() {
        val names = List(9) { "Helper number $it" }
        openWith(names)
        tab(names.last()).assertIsNotDisplayed()
        val far = tabs().right - tab(names.first()).fetchSemanticsNode().boundsInRoot.center.x - 4
        drag(names.first(), far) {
            waitUntil("they do not move") { orderOf(names).last() == names.first() }
        }
        waitUntil("it is not the last one") { orderOf(names) == names.drop(1) + names.first() }
    }
}
