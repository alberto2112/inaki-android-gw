package dev.inaki.core.outbox

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.HttpErrors
import dev.inaki.core.api.InakiApi
import dev.inaki.core.api.Message
import dev.inaki.core.api.SendResult
import dev.inaki.core.api.Upload
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * A message written here: it waits on this device for the server (S10), and stays, [onServer], until
 * the agent reads it, so it can still be edited.
 */
data class QueuedMessage(
    val id: Long,
    val serverId: String,
    val sessionId: String,
    val text: String,
    val createdAt: Long,
    /** The server refused it for good (its error class): it stays until the person cancels it. */
    val failure: String? = null,
    /** Files (or a voice note) kept on the device with it (S16), in order. */
    val files: List<QueuedFile> = emptyList(),
    /** Given here and sent with it: the server recognises the message if it is sent again. */
    val clientMessageId: String? = null,
    /** On its way right now ([OutboxSender.sending]): it is not waiting for the network, and cannot be cancelled. */
    val sending: Boolean = false,
    /** The server has it and the agent has not read it yet: nothing to send. */
    val onServer: Boolean = false,
    /** It was edited: the original, by its client id, must not be on the server when this is sent. */
    val replaces: String? = null,
) {
    /** A voice note is not text to edit, but it does wait behind an edited message. */
    val editable: Boolean get() = clientMessageId != null && failure == null && !sending && files.none { it.voice }
}

/** A file of a queued message, as shown while it waits. */
data class QueuedFile(val name: String, val mime: String, val voice: Boolean = false)

/** A queued message's files, read back to be sent. */
class QueuedParts(val files: List<Upload>, val voice: Upload?)

/** The messages on their way, per server and session, kept in the encrypted database. */
interface Outbox {
    fun observe(serverId: String, sessionId: String): Flow<List<QueuedMessage>>

    /**
     * Keeps a message until the server has it. Its [files] or [voice] are copied to the device,
     * encrypted (S16); one that cannot be read is an IOException, and nothing is kept.
     */
    suspend fun add(
        serverId: String,
        sessionId: String,
        text: String,
        now: Long,
        files: List<Upload> = emptyList(),
        voice: Upload? = null,
        clientMessageId: String = UUID.randomUUID().toString(),
    ): QueuedMessage

    /**
     * The files kept with message [id]; null when one is gone or damaged. Throws an
     * [java.io.IOException] when one is there but cannot be read right now.
     */
    suspend fun parts(id: Long): QueuedParts?

    /** Messages still to send, oldest first: neither the refused ones nor the ones [QueuedMessage.onServer]. */
    suspend fun waiting(): List<QueuedMessage>

    /** Sent, or cancelled by the person. */
    suspend fun remove(id: Long)

    /** The agent read these messages, or the server does not say it has not: they are done here. */
    suspend fun confirm(serverId: String, sessionId: String, clientMessageIds: Collection<String>)

    suspend fun fail(id: Long, errorClass: String)

    /** A refused message waits to be sent again (after re-pairing, say). */
    suspend fun retry(id: Long)

    /** The server has these messages and the agent has not read them: they stay, [QueuedMessage.onServer]. */
    suspend fun delivered(serverId: String, sessionId: String, clientMessageIds: Collection<String>)

    /** The server does not have these messages any more: they wait to be sent. Whether any was [QueuedMessage.onServer]. */
    suspend fun returned(serverId: String, sessionId: String, clientMessageIds: Collection<String>): Boolean

    /** [returned] for all the messages of a server. */
    suspend fun returnAll(serverId: String): Boolean

    /** The session is gone, or was rewound: so are its messages [QueuedMessage.onServer]. */
    suspend fun forget(serverId: String, sessionId: String)

    /**
     * An edited message: its new [text] goes with a new [clientMessageId], as the server may know the
     * old one, kept in [QueuedMessage.replaces]. False when the message is no longer here.
     */
    suspend fun rewrite(id: Long, text: String, clientMessageId: String): Boolean

    /** The message [QueuedMessage.replaces] of [id] is not on the server. */
    suspend fun replaced(id: Long)
}

/**
 * Sends one queued message: its text alone, or with the files kept for it, and its id if the
 * server takes one ([withId]). A message whose files are gone is refused for good
 * (`attachment_lost`), not tried again and again. Files that cannot be read right now are a
 * [ApiResult.NetworkError]: the message waits for the next try.
 */
suspend fun InakiApi.sendQueued(outbox: Outbox, message: QueuedMessage, withId: Boolean): ApiResult<SendResult> {
    val clientId = message.clientMessageId.takeIf { withId }
    if (message.files.isEmpty()) return sendText(message.sessionId, message.text, clientMessageId = clientId)
    val parts = try {
        outbox.parts(message.id)
    } catch (failure: IOException) {
        return ApiResult.NetworkError(failure)
    } ?: return HttpErrors.attachmentLost()
    return sendMultipart(message.sessionId, message.text, parts.files, parts.voice, clientMessageId = clientId)
}

/**
 * The one way messages leave: every one is in [Outbox] first, and only goes from there when the
 * server has it and the agent read it. Each session is its own queue: one that cannot be reached keeps its messages, in
 * order, and does not hold back the others.
 */
class OutboxSender(
    private val outbox: Outbox,
    /** Brings a session up to date before what waited is sent: what the server already has stops waiting. */
    private val receive: suspend (serverId: String, sessionId: String) -> ApiResult<Unit> = { _, _ -> ApiResult.Ok(Unit) },
    /** The server took the message; it still is in the queue. */
    private val sent: suspend (QueuedMessage, SendResult) -> Unit = { _, _ -> },
    /** The server refused the message for good. */
    private val refused: suspend (QueuedMessage, ApiResult.HttpError) -> Unit = { _, _ -> },
    private val send: suspend (QueuedMessage) -> ApiResult<SendResult>,
) {
    enum class Outcome {
        /** Nothing left to send. */
        DONE,

        /** Some server could not take its messages yet: try again later. */
        RETRY,
    }

    /**
     * One drain at a time per session: the chat, WorkManager and a reconnect may all start one,
     * and two would read the same message as waiting.
     */
    private val draining = ConcurrentHashMap<Pair<String, String>, Mutex>()

    /**
     * The message being edited in each session. Only in memory: if the process dies the edit is
     * over, and the original goes with the next drain.
     */
    private val held = ConcurrentHashMap<Pair<String, String>, Long>()

    /** Who waits for the answer to a message, by its client id. */
    private val awaited = ConcurrentHashMap<String, Awaited>()

    private class Awaited(val wanted: () -> Boolean) {
        val answer = CompletableDeferred<ApiResult<SendResult>>()
    }

    private val leaving = MutableStateFlow<Set<String>>(emptySet())

    /** The messages on their way right now, by client id. */
    val sending: StateFlow<Set<String>> = leaving.asStateFlow()

    /**
     * Stores a message written now and sends it. [stored] runs once it is safe on the device. The answer:
     * - Ok: the server has it.
     * - HttpError: the server refused it; it is not kept, unless nobody is there to take it back
     *   ([wanted] is false): then it stays, marked as refused.
     * - NetworkError: it could not go yet; it stays in the queue and goes later.
     *
     * Throws an IOException, keeping nothing, when its files cannot be read.
     */
    suspend fun send(
        serverId: String,
        sessionId: String,
        text: String,
        now: Long,
        files: List<Upload> = emptyList(),
        voice: Upload? = null,
        clientMessageId: String,
        wanted: () -> Boolean = { true },
        stored: () -> Unit = {},
    ): ApiResult<SendResult> {
        val waiter = Awaited(wanted)
        val answer = waiter.answer
        awaited[clientMessageId] = waiter
        try {
            outbox.add(serverId, sessionId, text, now, files, voice, clientMessageId)
            stored()
            lock(serverId, sessionId).withLock {
                // Another drain may have taken it while this one waited its turn.
                if (answer.isCompleted) return@withLock
                // Earlier ones still there were tried before: like any that waited, received for first.
                val behind = next(serverId, sessionId)?.clientMessageId != clientMessageId
                if (behind && receive(serverId, sessionId) is ApiResult.NetworkError) return@withLock
                sendWaiting(serverId, sessionId)
            }
            return if (answer.isCompleted) answer.await() else ApiResult.NetworkError(IOException("Waiting behind earlier messages"))
        } finally {
            awaited.remove(clientMessageId)
        }
    }

    /**
     * Keeps [message] and the ones after it in its session here, until [release]. Returns once
     * nothing of that session is on its way: what was is by then on the server, or waiting.
     */
    suspend fun hold(message: QueuedMessage) {
        held[message.serverId to message.sessionId] = message.id
        lock(message.serverId, message.sessionId).withLock { }
    }

    /** The held message of a session, and the ones after it, may go: whoever calls this drains next. */
    fun release(serverId: String, sessionId: String) {
        held.remove(serverId to sessionId)
    }

    private fun isHeld(message: QueuedMessage) = held[message.serverId to message.sessionId]?.let { message.id >= it } == true

    /** Sends everything that waits, or only what waits for [serverId]. */
    suspend fun drain(serverId: String? = null): Outcome = coroutineScope {
        val queues = outbox.waiting().filter { serverId == null || it.serverId == serverId }
            .map { it.serverId to it.sessionId }.distinct()
        val done = queues.map { (server, session) -> async { drainSession(server, session) } }.awaitAll()
        if (done.all { it }) Outcome.DONE else Outcome.RETRY
    }

    private fun lock(serverId: String, sessionId: String) = draining.getOrPut(serverId to sessionId, ::Mutex)

    private suspend fun next(serverId: String, sessionId: String) =
        outbox.waiting().firstOrNull { it.serverId == serverId && it.sessionId == sessionId }

    /** Receives first, then sends. False when something is left for later. */
    private suspend fun drainSession(serverId: String, sessionId: String): Boolean = lock(serverId, sessionId).withLock {
        val first = next(serverId, sessionId) ?: return@withLock true
        if (isHeld(first)) return@withLock false
        if (receive(serverId, sessionId) is ApiResult.NetworkError) return@withLock false
        sendWaiting(serverId, sessionId)
    }

    private suspend fun sendWaiting(serverId: String, sessionId: String): Boolean {
        while (true) {
            // Read again before each send: a message cancelled meanwhile is not sent.
            val message = next(serverId, sessionId) ?: return true
            if (isHeld(message)) return false
            // A send and its bookkeeping are never cut halfway (a run replaced or stopped): a
            // message an older server took but still in the queue would be sent again. A cut takes
            // effect before the next message.
            val goesOn = withContext(NonCancellable) { sendOne(message) }
            currentCoroutineContext().ensureActive()
            if (!goesOn) return false
        }
    }

    /** False when the server cannot take it yet: it and the ones behind it wait. */
    private suspend fun sendOne(message: QueuedMessage): Boolean {
        val clientId = message.clientMessageId ?: return post(message, null)
        leaving.update { it + clientId }
        try {
            return post(message, awaited[clientId])
        } finally {
            leaving.update { it - clientId }
        }
    }

    private suspend fun post(message: QueuedMessage, waiter: Awaited?): Boolean {
        val result = send(message).let {
            // Busy or failing: worth sending again later, like having no network.
            if (it is ApiResult.HttpError && (it.status == TOO_MANY_REQUESTS || it.status >= SERVER_ERROR)) {
                ApiResult.NetworkError(IOException("HTTP ${it.status}"))
            } else {
                it
            }
        }
        when (result) {
            is ApiResult.Ok -> {
                // The server has it: a copy that cannot be written now comes with the next catch-up.
                runCatching { sent(message, result.value) }
                val clientId = message.clientMessageId
                if (clientId != null && result.value.delivery == Message.QUEUED) {
                    outbox.delivered(message.serverId, message.sessionId, listOf(clientId))
                } else {
                    outbox.remove(message.id)
                }
            }
            is ApiResult.NetworkError -> Unit
            // Whoever is looking at it gets it back to correct it; otherwise it stays, marked as refused.
            is ApiResult.HttpError -> {
                if (waiter?.wanted?.invoke() == true) outbox.remove(message.id) else outbox.fail(message.id, result.error)
                runCatching { refused(message, result) }
            }
        }
        waiter?.answer?.complete(result)
        return result !is ApiResult.NetworkError
    }

    private companion object {
        const val TOO_MANY_REQUESTS = 429
        const val SERVER_ERROR = 500
    }
}
