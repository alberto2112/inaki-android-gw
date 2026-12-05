package dev.inaki.core.outbox

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.SendResult
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A message written without network, waiting on this device to be sent (S10). */
data class QueuedMessage(
    val id: Long,
    val serverId: String,
    val sessionId: String,
    val text: String,
    val createdAt: Long,
    /** The server refused it for good (its error class): it stays until the person cancels it. */
    val failure: String? = null,
)

/** The offline queue, per server and session, kept in the encrypted database. */
interface Outbox {
    fun observe(serverId: String, sessionId: String): Flow<List<QueuedMessage>>

    suspend fun add(serverId: String, sessionId: String, text: String, now: Long): QueuedMessage

    /** Messages still to send, oldest first. */
    suspend fun waiting(): List<QueuedMessage>

    /** Sent, or cancelled by the person. */
    suspend fun remove(id: Long)

    suspend fun fail(id: Long, errorClass: String)

    /** A refused message waits to be sent again (after re-pairing, say). */
    suspend fun retry(id: Long)
}

/**
 * Sends what [Outbox] holds. Each server is its own queue: one that cannot be reached keeps
 * its messages, in order, and does not hold back the others.
 */
class OutboxSender(
    private val outbox: Outbox,
    private val send: suspend (QueuedMessage) -> ApiResult<SendResult>,
) {
    enum class Outcome {
        /** Nothing left to send. */
        DONE,

        /** Some server could not take its messages yet: try again later. */
        RETRY,
    }

    /**
     * One drain at a time: WorkManager may start a replacement run while a cut one still waits
     * on the server, and both would read the same message as waiting.
     */
    private val draining = Mutex()

    suspend fun drain(): Outcome = draining.withLock { drainOnce() }

    private suspend fun drainOnce(): Outcome {
        val blocked = mutableSetOf<String>()
        while (true) {
            // Read again before each send: a message cancelled meanwhile is not sent.
            val message = outbox.waiting().firstOrNull { it.serverId !in blocked } ?: break
            // A send and its bookkeeping are never cut halfway (a run replaced or stopped): a
            // message the server took but still in the queue would be sent again. A cut takes
            // effect before the next message.
            withContext(NonCancellable) {
                when (val result = send(message)) {
                    is ApiResult.Ok -> outbox.remove(message.id)
                    is ApiResult.NetworkError -> blocked += message.serverId
                    is ApiResult.HttpError ->
                        if (result.status == TOO_MANY_REQUESTS || result.status >= SERVER_ERROR) {
                            blocked += message.serverId
                        } else {
                            outbox.fail(message.id, result.error)
                        }
                }
            }
            currentCoroutineContext().ensureActive()
        }
        return if (blocked.isEmpty()) Outcome.DONE else Outcome.RETRY
    }

    private companion object {
        const val TOO_MANY_REQUESTS = 429
        const val SERVER_ERROR = 500
    }
}
