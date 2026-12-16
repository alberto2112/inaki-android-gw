package dev.inaki.app.ui.chat

import dev.inaki.core.outbox.QueuedMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FocusItemIndexTest {
    private fun bubble(id: Long) = ChatBubble("m$id", ChatRole.USER, "t$id", id = id)

    private fun state(focus: Long?, vararg ids: Long, newer: Long? = null) =
        ChatState("t", messages = ids.map(::bubble), focusId = focus, newerCursor = newer)

    @Test
    fun `the newest bubble is the first item of the reversed list`() {
        assertEquals(0, focusItemIndex(state(3, 1, 2, 3), emptyMap()))
    }

    @Test
    fun `older bubbles count the newer ones in front of them`() {
        assertEquals(2, focusItemIndex(state(1, 1, 2, 3), emptyMap()))
    }

    @Test
    fun `a time mark emitted after a bubble takes one item`() {
        val marks = mapOf("m3" to TimeMark.Hour(0L), "m2" to TimeMark.Day(0L))

        assertEquals(4, focusItemIndex(state(1, 1, 2, 3), marks))
    }

    @Test
    fun `the load-newer row, the queue and the live trail come first`() {
        val queued = QueuedMessage(1, "srv", "s1", "x", 0)
        val withQueue = state(2, 1, 2, newer = 9).copy(queued = listOf(queued), turn = TurnActivity(0, items = listOf(bubble(50))))

        // newer row + queued + turn status + one trail item, then the bubble 2 is the first message
        assertEquals(4, focusItemIndex(withQueue, emptyMap()))
    }

    @Test
    fun `a message that is not shown has no index`() {
        assertNull(focusItemIndex(state(9, 1, 2), emptyMap()))
        assertNull(focusItemIndex(state(null, 1, 2), emptyMap()))
    }

    @Test
    fun `the new messages line sits right after the bubble it goes above, and counts for older bubbles`() {
        val opened = state(1, 1, 2, 3).copy(newFromKey = "m2")
        val marks = mapOf("m2" to TimeMark.Day(0L))

        // m3, m2, the line, the mark of m2, then m1
        assertEquals(2, newLineItemIndex(opened, marks))
        assertEquals(4, focusItemIndex(opened, marks))
    }

    @Test
    fun `no line without a bubble to go above`() {
        assertNull(newLineItemIndex(state(null, 1, 2), emptyMap()))
        assertNull(newLineItemIndex(state(null, 1, 2).copy(newFromKey = "m9"), emptyMap()))
    }
}
