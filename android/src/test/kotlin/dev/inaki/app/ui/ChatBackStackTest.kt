package dev.inaki.app.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ChatBackStackTest {
    private val a = "srv" to "s1"
    private val b = "srv" to "s2"

    @Test
    fun `a library opened from the chat pops back to that chat`() {
        // sessions, chat s1, library
        assertEquals(1, chatToReturnTo(listOf(null, a, null), "srv", "s1"))
    }

    @Test
    fun `a server library with no chat below opens the chat`() {
        assertNull(chatToReturnTo(listOf(null, null), "srv", "s1"))
    }

    @Test
    fun `a file of another chat opens that chat instead of popping to the one below`() {
        assertNull(chatToReturnTo(listOf(null, b, null), "srv", "s1"))
    }

    @Test
    fun `the same session id on another server is another chat`() {
        assertNull(chatToReturnTo(listOf(null, "other" to "s1", null), "srv", "s1"))
    }

    @Test
    fun `only the nearest chat counts`() {
        assertEquals(3, chatToReturnTo(listOf(null, a, b, a, null), "srv", "s1"))
        assertNull(chatToReturnTo(listOf(null, a, b, null), "srv", "s1"))
    }
}
