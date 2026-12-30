package dev.inaki.desktop.sessions

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.dragAndDrop
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import dev.inaki.desktop.AppOnServer
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** The list of sessions is as wide as the person leaves it. */
@OptIn(ExperimentalTestApi::class)
class ListWidthTest : AppOnServer() {
    private fun edge() = compose.onNodeWithTag("list edge").fetchSemanticsNode().boundsInRoot.center.x

    private fun drag(by: Float) = compose.onNodeWithTag("list edge").performMouseInput { dragAndDrop(center, center + Offset(by, 0f)) }

    private fun assertNear(expected: Float, actual: Float) = assertTrue(abs(expected - actual) <= 2, "$actual instead of $expected")

    @Test
    fun `its edge is dragged, and it opens as it was left`() {
        openPaired("a" to server.session("a", "Garden"))
        waitFor("Garden")
        val usual = edge()
        drag(90f)
        // What a drag takes to begin does not count.
        val left = edge()
        assertTrue(left > usual + 50, "$usual $left")

        restart()
        waitFor("Garden")
        compose.waitUntil(10_000) { abs(edge() - left) <= 2 }
    }

    @Test
    fun `neither the list nor the conversation is lost`() {
        openPaired("a" to server.session("a", "Garden"))
        waitFor("Garden")
        val room = compose.onNode(isRoot()).fetchSemanticsNode().boundsInRoot.width
        drag(-3_000f)
        assertNear(300f, edge())
        drag(3_000f)
        assertNear(room - 520f, edge())
    }
}
