package dev.inaki.desktop

import dev.inaki.app.ui.chat.ChatSource
import dev.inaki.app.ui.chat.EphemeralChatSource
import dev.inaki.app.ui.chat.ReadMark
import dev.inaki.core.api.Message
import dev.inaki.core.api.TurnState
import dev.inaki.core.api.Upload
import dev.inaki.core.outbox.Outbox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * What must reach the database before it closes, though whoever asked for it is already gone. It
 * goes on in [scope]: the main thread runs nothing more once the window is closed.
 */
internal class Unfinished(private val scope: CoroutineScope) {
    private val running = MutableStateFlow(0)

    /** Starts [work] at once, before whatever is asked for next. */
    suspend fun <T> run(work: suspend () -> T): T {
        running.update { it + 1 }
        val going = scope.async(start = CoroutineStart.UNDISPATCHED) { work() }
        going.invokeOnCompletion { running.update { it - 1 } }
        return going.await()
    }

    /** Waits until nothing is left. */
    suspend fun end() {
        running.first { it == 0 }
    }
}

/**
 * Keeps the messages of a session in the order they were written: a text does not overtake a
 * message whose large files are still being copied.
 */
internal class OrderedOutbox(private val outbox: Outbox) : Outbox by outbox {
    private val turns = ConcurrentHashMap<Pair<String, String>, Mutex>()

    override suspend fun add(
        serverId: String,
        sessionId: String,
        text: String,
        now: Long,
        files: List<Upload>,
        voice: Upload?,
        clientMessageId: String,
    ) = turns.getOrPut(serverId to sessionId, ::Mutex).withLock { outbox.add(serverId, sessionId, text, now, files, voice, clientMessageId) }
}

/** A conversation whose messages are kept, and sent if there is time, though it is closed. */
internal class FinishedSending(private val source: ChatSource, private val unfinished: Unfinished) : ChatSource by source {
    override suspend fun send(text: String, files: List<Upload>, voice: Upload?, clientMessageId: String, wanted: () -> Boolean) =
        unfinished.run { source.send(text, files, voice, clientMessageId, wanted) }

    override suspend fun queue(text: String, files: List<Upload>, voice: Upload?) = unfinished.run { source.queue(text, files, voice) }
}

internal class FinishedReadMark(private val mark: ReadMark, private val unfinished: Unfinished) : ReadMark by mark {
    override suspend fun write(messageId: Long) = unfinished.run { mark.write(messageId) }
}

/** An ephemeral conversation that keeps the turn that ended, or is forgotten, though the app closes. */
internal class FinishedEphemeral(private val source: EphemeralChatSource, private val unfinished: Unfinished) : EphemeralChatSource by source {
    override suspend fun appendTurn(messages: List<Message>, state: TurnState, title: String?) = unfinished.run { source.appendTurn(messages, state, title) }

    override suspend fun close() = unfinished.run(source::close)
}
