package dev.inaki.app.data.db

import dev.inaki.core.outbox.Outbox
import dev.inaki.core.outbox.QueuedMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** [Outbox] in the encrypted database: what waits for the network is not kept in the clear. */
class RoomOutbox(db: InakiDatabase) : Outbox {
    private val dao = db.outboxDao()

    override fun observe(serverId: String, sessionId: String): Flow<List<QueuedMessage>> =
        dao.observe(serverId, sessionId).map { rows -> rows.map { it.toQueued() } }

    override suspend fun add(serverId: String, sessionId: String, text: String, now: Long): QueuedMessage {
        val row = OutboxEntity(serverId = serverId, sessionId = sessionId, text = text, createdAt = now)
        return row.copy(id = dao.insert(row)).toQueued()
    }

    override suspend fun waiting(): List<QueuedMessage> = dao.waiting().map { it.toQueued() }

    override suspend fun remove(id: Long) = dao.delete(id)

    override suspend fun fail(id: Long, errorClass: String) = dao.fail(id, errorClass)

    override suspend fun retry(id: Long) = dao.retry(id)

    private fun OutboxEntity.toQueued() = QueuedMessage(id, serverId, sessionId, text, createdAt, failure)
}
