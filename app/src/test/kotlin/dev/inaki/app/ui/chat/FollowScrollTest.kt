package dev.inaki.app.ui.chat

import androidx.compose.foundation.lazy.LazyListItemInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FollowScrollTest {
    private fun bubble(key: String, role: ChatRole) = ChatBubble(key, role, key)

    private fun item(key: String, offset: Int, size: Int) = object : LazyListItemInfo {
        override val index = 0
        override val key: Any = key
        override val offset = offset
        override val size = size
    }

    @Test
    fun `the list may follow until the last user message reaches the top edge`() {
        // Reversed list: the message's top sits 300 px up from the bottom; the top edge is at 1000, minus a 20 px margin.
        assertEquals(680, followRoom("u1", listOf(item("u1", 200, 100)), viewportEnd = 1000, margin = 20))
    }

    @Test
    fun `no room once the last user message touches or passes the top edge`() {
        assertEquals(0, followRoom("u1", listOf(item("u1", 900, 200)), viewportEnd = 1000, margin = 20))
    }

    @Test
    fun `no room when the last user message is out of sight above`() {
        assertEquals(0, followRoom("u1", listOf(item("a1", 0, 500)), viewportEnd = 1000, margin = 20))
    }

    @Test
    fun `without any user message the list follows to the end`() {
        assertEquals(Int.MAX_VALUE, followRoom(null, emptyList(), viewportEnd = 1000, margin = 20))
    }

    @Test
    fun `the last user message is the newest one, in the live trail before the conversation`() {
        val state = ChatState(
            "t",
            messages = listOf(bubble("u1", ChatRole.USER), bubble("a1", ChatRole.AGENT)),
            turn = TurnActivity(0, items = listOf(bubble("u2", ChatRole.USER), bubble("a2", ChatRole.AGENT))),
        )
        assertEquals("u2", state.lastUserKey())
        assertEquals("u1", state.copy(turn = null).lastUserKey())
        assertNull(ChatState("t").lastUserKey())
    }

    @Test
    fun `unread are the agent messages after the newest one seen`() {
        val state = ChatState(
            "t",
            messages = listOf(bubble("a0", ChatRole.AGENT), bubble("u1", ChatRole.USER), bubble("a1", ChatRole.AGENT)),
            turn = TurnActivity(0, items = listOf(bubble("t1", ChatRole.TOOLS), bubble("a2", ChatRole.AGENT), bubble("a3", ChatRole.AGENT))),
        )
        // Older history never shown (a0) does not count; tools and the person's messages do not count either.
        assertEquals(2, state.unreadCount(setOf("u1", "a1")))
        assertEquals(0, state.unreadCount(setOf("a3")))
    }

    @Test
    fun `nothing is unread before anything was seen`() {
        val state = ChatState("t", messages = listOf(bubble("a1", ChatRole.AGENT)))
        assertEquals(0, state.unreadCount(emptySet()))
    }

    @Test
    fun `a message sent during a turn takes the list down`() {
        val before = ChatState("t", turn = TurnActivity(0)).sentMark()
        val after = ChatState("t", turn = TurnActivity(0, items = listOf(bubble("local-4", ChatRole.USER)))).sentMark()
        assertTrue(after.sentSince(before))
    }

    @Test
    fun `the last user message in the conversation is found past the newer replies, their time marks and the live trail`() {
        val state = ChatState(
            title = null,
            messages = listOf(bubble("u1", ChatRole.USER), bubble("a1", ChatRole.AGENT), bubble("a2", ChatRole.AGENT)),
            turn = TurnActivity(0),
        )

        // turn status, then a2, its time mark, a1, then u1
        assertEquals(4, userItemIndex(state, mapOf("a2" to TimeMark.Hour(0L)), "u1"))
    }

    @Test
    fun `a user message sent during the turn is found in the live trail`() {
        val state = ChatState(
            title = null,
            messages = listOf(bubble("a1", ChatRole.AGENT)),
            turn = TurnActivity(0, items = listOf(bubble("u2", ChatRole.USER), bubble("a3", ChatRole.AGENT))),
            newerCursor = 9,
        )

        // newer row, turn status, a3, then u2
        assertEquals(3, userItemIndex(state, emptyMap<String, TimeMark>(), "u2"))
        assertNull(userItemIndex(state, emptyMap<String, TimeMark>(), "zz"))
    }
}
