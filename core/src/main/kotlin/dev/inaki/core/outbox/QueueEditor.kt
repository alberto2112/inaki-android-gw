package dev.inaki.core.outbox

import dev.inaki.core.api.ApiResult
import dev.inaki.core.servers.MessageCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * Edits a message the agent has not read yet. The queue is the server's, but the edit happens here:
 * the message and the ones after it in its session are taken back to [Outbox] and held there
 * ([OutboxSender.hold]), so the agent reads neither the original nor what follows it meanwhile.
 * Saving or leaving the edit sends them again, in order.
 */
class QueueEditor(
    private val outbox: Outbox,
    private val sender: OutboxSender,
    private val copy: MessageCache,
    /** Outlives the chat: leaving it sends the original. */
    private val scope: CoroutineScope,
    /** Has the outbox sent even if this process dies. */
    private val schedule: () -> Unit,
    /** Takes messages back from the server ([dev.inaki.core.api.InakiApi.withdraw]). */
    private val withdraw: suspend (serverId: String, sessionId: String, clientMessageIds: List<String>) -> ApiResult<List<String>>,
) {
    sealed interface Edit {
        /** The message is held: write over [text], then [save] or [cancel]. */
        data class Open(val text: String) : Edit

        /** Too late: the agent has it. */
        data object AlreadyRead : Edit

        /** The server could not be asked: nothing changed. */
        data class Failed(val error: ApiResult<Nothing>) : Edit
    }

    /** Starts editing the message [clientMessageId]. Unless it returns [Edit.Open], nothing is held. */
    suspend fun begin(serverId: String, sessionId: String, clientMessageId: String): Edit {
        val message = queue(serverId, sessionId).firstOrNull { it.clientMessageId == clientMessageId } ?: return Edit.AlreadyRead
        sender.hold(message)
        val edit = try {
            takeBack(message)
        } catch (failure: Throwable) {
            letGo(serverId, sessionId)
            throw failure
        }
        if (edit !is Edit.Open) letGo(serverId, sessionId)
        return edit
    }

    private suspend fun takeBack(message: QueuedMessage): Edit {
        val serverId = message.serverId
        val sessionId = message.sessionId
        // Read again: what was on its way when it was held has settled.
        val queue = queue(serverId, sessionId)
        val now = queue.firstOrNull { it.id == message.id } ?: return Edit.AlreadyRead
        if (now.failure != null) return Edit.Open(now.text)
        val back = queue.filter { it.failure == null && it.id >= now.id && it.clientMessageId != null }.take(MAX_WITHDRAWN)
        val ids = back.map { it.clientMessageId!! }
        // An edit that was not sent yet may have left its original there.
        val asked = (ids + back.mapNotNull { it.replaces }).take(MAX_WITHDRAWN)
        val there = back.filter { it.onServer }.map { it.clientMessageId!! }
        // None is known to be there, but one may be: sent, and its answer lost. The server is asked
        // too, without making who has no network wait for it.
        if (there.isEmpty()) {
            val answer = withTimeoutOrNull(UNSURE_WAIT_MS) { withdraw(serverId, sessionId, asked) }
            return settle(now, ids, there, answer) ?: Edit.Open(now.text)
        }
        // They wait here before the server is asked: if this is cut at any point they are sent
        // again, and the server recognises the ones it still has.
        outbox.returned(serverId, sessionId, there)
        schedule()
        val answer = withdraw(serverId, sessionId, asked)
        settle(now, ids, there, answer)?.let { return it }
        return Edit.Failed(if (answer is ApiResult.HttpError) answer else answer as ApiResult.NetworkError)
    }

    /** What the server's [answer] leaves of the messages [ids], [there] being the ones known to be on it. Null: it did not say. */
    private suspend fun settle(now: QueuedMessage, ids: List<String>, there: List<String>, answer: ApiResult<List<String>>?): Edit? {
        val serverId = now.serverId
        val sessionId = now.sessionId
        return when {
            answer is ApiResult.Ok -> {
                val back = answer.value.toSet()
                outbox.confirm(serverId, sessionId, ids.filterNot { it in back })
                val rows = copy.observe(serverId, sessionId).first().messages.filter { it.clientMessageId in back }
                copy.withdrawn(serverId, sessionId, rows.mapNotNull { it.id })
                Edit.Open(now.text)
            }
            answer is ApiResult.HttpError && answer.error == ALREADY_READ -> {
                outbox.confirm(serverId, sessionId, ids.take(1))
                outbox.delivered(serverId, sessionId, there - ids.first())
                Edit.AlreadyRead
            }
            else -> null
        }
    }

    /** Sends [text] in the place of the message being edited. False when the agent read the original meanwhile. */
    suspend fun save(serverId: String, sessionId: String, clientMessageId: String, text: String): Boolean {
        val message = queue(serverId, sessionId).firstOrNull { it.clientMessageId == clientMessageId }
        val saved = message != null && (message.text == text || outbox.rewrite(message.id, text, UUID.randomUUID().toString()))
        letGo(serverId, sessionId)
        return saved
    }

    /** Ends the edit without changes: the original goes. */
    fun cancel(serverId: String, sessionId: String) = letGo(serverId, sessionId)

    private fun letGo(serverId: String, sessionId: String) {
        sender.release(serverId, sessionId)
        schedule()
        scope.launch { sender.drain(serverId) }
    }

    private suspend fun queue(serverId: String, sessionId: String) = outbox.observe(serverId, sessionId).first()

    private companion object {
        const val ALREADY_READ = "mensaje_entregado"

        /** How long a message that is probably only here waits for the server to say so. */
        const val UNSURE_WAIT_MS = 3_000L

        /** The most messages the server takes in one withdrawal. */
        const val MAX_WITHDRAWN = 100
    }
}
