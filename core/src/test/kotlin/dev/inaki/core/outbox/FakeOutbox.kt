package dev.inaki.core.outbox

import dev.inaki.core.api.Upload
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** [Outbox] in memory, as the real one behaves; files are only named. */
class FakeOutbox : Outbox {
    val rows = MutableStateFlow<List<QueuedMessage>>(emptyList())
    private var ids = 1L

    override fun observe(serverId: String, sessionId: String): Flow<List<QueuedMessage>> =
        rows.map { all -> all.filter { it.serverId == serverId && it.sessionId == sessionId } }

    override suspend fun add(
        serverId: String,
        sessionId: String,
        text: String,
        now: Long,
        files: List<Upload>,
        voice: Upload?,
        clientMessageId: String,
    ): QueuedMessage = QueuedMessage(ids++, serverId, sessionId, text, now, clientMessageId = clientMessageId).also { rows.value += it }

    override suspend fun parts(id: Long): QueuedParts? = null

    override suspend fun waiting(): List<QueuedMessage> = rows.value.filter { it.failure == null && !it.onServer }.sortedBy { it.id }

    override suspend fun remove(id: Long) {
        rows.value = rows.value.filterNot { it.id == id }
    }

    override suspend fun confirm(serverId: String, sessionId: String, clientMessageIds: Collection<String>) {
        rows.value = rows.value.filterNot { it.isIn(serverId, sessionId, clientMessageIds) }
    }

    override suspend fun fail(id: Long, errorClass: String) = change({ it.id == id }) { it.copy(failure = errorClass) }

    override suspend fun retry(id: Long) = Unit

    override suspend fun delivered(serverId: String, sessionId: String, clientMessageIds: Collection<String>) =
        change({ it.isIn(serverId, sessionId, clientMessageIds) }) { it.copy(onServer = true) }

    override suspend fun returned(serverId: String, sessionId: String, clientMessageIds: Collection<String>): Boolean {
        val back = rows.value.any { it.onServer && it.isIn(serverId, sessionId, clientMessageIds) }
        change({ it.isIn(serverId, sessionId, clientMessageIds) }) { it.copy(onServer = false) }
        return back
    }

    override suspend fun returnAll(serverId: String): Boolean {
        val back = rows.value.any { it.onServer && it.serverId == serverId }
        change({ it.serverId == serverId }) { it.copy(onServer = false) }
        return back
    }

    override suspend fun forget(serverId: String, sessionId: String) {
        rows.value = rows.value.filterNot { it.onServer && it.serverId == serverId && it.sessionId == sessionId }
    }

    override suspend fun rewrite(id: Long, text: String, clientMessageId: String): Boolean {
        val there = rows.value.any { it.id == id }
        change({ it.id == id }) {
            it.copy(text = text, clientMessageId = clientMessageId, replaces = it.replaces ?: it.clientMessageId, onServer = false)
        }
        return there
    }

    override suspend fun replaced(id: Long) = change({ it.id == id }) { it.copy(replaces = null) }

    fun texts() = rows.value.map { it.text }

    private fun QueuedMessage.isIn(server: String, session: String, clientMessageIds: Collection<String>) =
        serverId == server && sessionId == session && clientMessageId in clientMessageIds

    private fun change(which: (QueuedMessage) -> Boolean, how: (QueuedMessage) -> QueuedMessage) {
        rows.value = rows.value.map { if (which(it)) how(it) else it }
    }
}
