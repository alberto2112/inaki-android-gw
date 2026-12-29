package dev.inaki.desktop.chat

import dev.inaki.core.outbox.OutboxSender
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Sends what waits in the queue, trying again while a server cannot take it. Being asked again starts over. */
class Resending(scope: CoroutineScope, private val drain: suspend () -> OutboxSender.Outcome) {
    private val asked = MutableSharedFlow<Unit>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    init {
        scope.launch {
            // Cutting a drain is safe: the message on its way ends first.
            asked.collectLatest {
                var wait = FIRST_WAIT_MS
                do {
                    // A message just written is being sent by its chat: this is for when that fails.
                    delay(wait)
                    wait = (wait * 2).coerceAtMost(LONGEST_WAIT_MS)
                } while (tryDrain() == OutboxSender.Outcome.RETRY)
            }
        }
    }

    fun ask() {
        asked.tryEmit(Unit)
    }

    private suspend fun tryDrain() = try {
        drain()
    } catch (cut: CancellationException) {
        throw cut
    } catch (_: Exception) {
        OutboxSender.Outcome.RETRY
    }

    private companion object {
        const val FIRST_WAIT_MS = 500L
        const val LONGEST_WAIT_MS = 60_000L
    }
}
