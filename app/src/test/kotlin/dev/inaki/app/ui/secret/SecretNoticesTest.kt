package dev.inaki.app.ui.secret

import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.servers.LiveUpdate
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SecretNoticesTest {
    private fun update(event: ServerEvent) = LiveUpdate("srv-1", StreamUpdate.Event(event))

    @Test
    fun `a token stays through the end of the turn until it is closed`() = runTest {
        val notices = SecretNotices()

        notices.follow(
            flowOf(
                update(ServerEvent.SecretNotice("s1", "ABCD-EFGH")),
                update(ServerEvent.TurnFinished("s1", 7)),
            ),
        )

        assertEquals(listOf("ABCD-EFGH"), notices.pending.value.map { it.text })
        notices.close(notices.pending.value.single())
        assertEquals(emptyList(), notices.pending.value)
    }

    @Test
    fun `closing one of two equal notices leaves the other`() = runTest {
        val notices = SecretNotices()
        val event = update(ServerEvent.SecretNotice("s1", "ABCD-EFGH"))
        notices.follow(flowOf(event, event))

        notices.close(notices.pending.value.first())

        assertEquals(1, notices.pending.value.size)
    }
}
