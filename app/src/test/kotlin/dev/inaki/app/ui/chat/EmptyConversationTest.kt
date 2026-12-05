package dev.inaki.app.ui.chat

import dev.inaki.core.outbox.QueuedMessage
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EmptyConversationTest {
    @Test
    fun `a chat with nothing said and nothing waiting shows the empty hint`() {
        assertTrue(ChatState(title = null).showsEmptyHint())
    }

    /** S10, S16: a message written offline into a new chat is shown pending, not hidden by the hint. */
    @Test
    fun `a chat whose only message waits for the network shows it`() {
        assertFalse(ChatState(title = null, queued = listOf(QueuedMessage(1, "srv", "s1", "", 0))).showsEmptyHint())
    }
}
