package dev.inaki.desktop

import dev.inaki.app.ui.chat.ReadMark
import dev.inaki.core.api.Upload
import dev.inaki.core.outbox.Outbox
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/** What must reach the database before it closes, though whoever asked for it is already gone. */
internal class Unfinished {
    private val running = MutableStateFlow(0)

    suspend fun <T> run(work: suspend () -> T): T {
        running.update { it + 1 }
        try {
            return work()
        } finally {
            running.update { it - 1 }
        }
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
internal class OrderedOutbox(private val outbox: Outbox, private val unfinished: Unfinished) : Outbox by outbox {
    private val turns = ConcurrentHashMap<Pair<String, String>, Mutex>()

    override suspend fun add(
        serverId: String,
        sessionId: String,
        text: String,
        now: Long,
        files: List<Upload>,
        voice: Upload?,
        clientMessageId: String,
    ) = unfinished.run {
        turns.getOrPut(serverId to sessionId, ::Mutex).withLock { outbox.add(serverId, sessionId, text, now, files, voice, clientMessageId) }
    }
}

internal class FinishedReadMark(private val mark: ReadMark, private val unfinished: Unfinished) : ReadMark by mark {
    override suspend fun write(messageId: Long) = unfinished.run { mark.write(messageId) }
}
