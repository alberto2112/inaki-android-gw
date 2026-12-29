package dev.inaki.desktop

import dev.inaki.app.data.db.RoomOutbox
import dev.inaki.core.outbox.OutboxSender
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest

/** What was written in a session and its server does not have: still to go, or [refused] for good. */
data class Unsent(val waiting: Int = 0, val refused: Int = 0) {
    operator fun plus(other: Unsent) = Unsent(waiting + other.waiting, refused + other.refused)
}

/** The sessions with something unsent, by server and session. */
@OptIn(ExperimentalCoroutinesApi::class)
fun unsent(outbox: RoomOutbox, sender: OutboxSender): Flow<Map<Pair<String, String>, Unsent>> =
    combine(outbox.observeUnsent(), sender.sending) { messages, sending ->
        messages.filter { it.clientMessageId !in sending }
            .groupBy { it.serverId to it.sessionId }
            .mapValues { (_, of) -> of.count { it.failure != null }.let { Unsent(waiting = of.size - it, refused = it) } }
    }.distinctUntilChanged().mapLatest {
        // Every message is here for an instant before it goes: only one that stays is worth telling.
        if (it.isNotEmpty()) delay(SETTLED_MS)
        it
    }

private const val SETTLED_MS = 500L
