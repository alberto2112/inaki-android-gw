package dev.inaki.app.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FollowScrollTest {
    private fun bubble(key: String, role: ChatRole) = ChatBubble(key, role, key)

    @Test
    fun `the newest bubble is the live trail's last one, else the conversation's`() {
        val state = ChatState(
            "t",
            messages = listOf(bubble("u1", ChatRole.USER), bubble("a1", ChatRole.AGENT)),
            turn = TurnActivity(0, items = listOf(bubble("u2", ChatRole.USER), bubble("a2", ChatRole.AGENT))),
        )
        assertEquals("a2", state.newestKey())
        assertEquals("a1", state.copy(turn = null).newestKey())
        assertNull(ChatState("t").newestKey())
    }

    @Test
    fun `the floor of a sent message is the bubble just older, across the trail and the conversation`() {
        val state = ChatState(
            "t",
            messages = listOf(bubble("u1", ChatRole.USER), bubble("a1", ChatRole.AGENT)),
            turn = TurnActivity(0, items = listOf(bubble("local-2", ChatRole.USER))),
        )
        assertEquals("a1", state.keyBefore("local-2"))
        assertEquals("u1", state.keyBefore("a1"))
        // The very first message has nothing older: no floor, the list follows to the end.
        assertNull(state.keyBefore("u1"))
        assertNull(state.keyBefore("zz"))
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
        assertEquals(4, bubbleItemIndex(state, mapOf("a2" to TimeMark.Hour(0L)), "u1"))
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
        assertEquals(3, bubbleItemIndex(state, emptyMap<String, TimeMark>(), "u2"))
        assertNull(bubbleItemIndex(state, emptyMap<String, TimeMark>(), "zz"))
    }
}
