package dev.inaki.app.ui.chat

import dev.inaki.core.outbox.QueuedMessage
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SentMarkTest {
    private fun bubble(key: String, role: ChatRole = ChatRole.USER) = ChatBubble(key, role, key)
    private fun queued(id: Long) = QueuedMessage(id, "srv", "s1", "q$id", 0)

    private fun state(vararg keys: String, queued: Int = 0) =
        ChatState("t", messages = keys.map { bubble(it) }, queued = (1..queued).map { queued(it.toLong()) })

    @Test
    fun `a message sent from here takes the list down`() {
        val before = state("m1", "m2").sentMark()

        assertTrue(state("m1", "m2", "local-0").sentMark().sentSince(before))
    }

    @Test
    fun `a second message sent from here takes it down again`() {
        val before = state("m1", "local-0", "m2").sentMark()

        assertTrue(state("m1", "local-0", "m2", "local-1").sentMark().sentSince(before))
    }

    @Test
    fun `a message queued for the network takes the list down`() {
        assertTrue(state("m1", queued = 1).sentMark().sentSince(state("m1").sentMark()))
    }

    @Test
    fun `what the agent says leaves the reading place alone`() {
        val before = state("m1", "local-0").sentMark()
        val after = ChatState("t", messages = listOf(bubble("m1"), bubble("local-0"), bubble("m3", ChatRole.AGENT), bubble("m4", ChatRole.AGENT)))

        assertFalse(after.sentMark().sentSince(before))
    }

    @Test
    fun `the queue emptying when the network is back does not move the list`() {
        assertFalse(state("m1").sentMark().sentSince(state("m1", queued = 2).sentMark()))
    }

    @Test
    fun `older pages paged in do not move the list`() {
        assertFalse(state("m0", "m1", "local-0").sentMark().sentSince(state("m1", "local-0").sentMark()))
    }
}
