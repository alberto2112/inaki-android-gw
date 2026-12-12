package dev.inaki.app.data.db

import dev.inaki.core.servers.PendingUnread
import dev.inaki.core.servers.PendingUnreads

/** [PendingUnreads] on the encrypted Room database. */
class RoomPendingUnreads(db: InakiDatabase) : PendingUnreads {
    private val dao = db.pendingUnreadDao()

    override suspend fun put(mark: PendingUnread) =
        dao.upsert(PendingUnreadEntity(mark.serverId, mark.sessionId, mark.unread))

    override suspend fun of(serverId: String): List<PendingUnread> =
        dao.forServer(serverId).map { PendingUnread(it.serverId, it.sessionId, it.unread) }

    override suspend fun remove(mark: PendingUnread) = dao.delete(mark.serverId, mark.sessionId, mark.unread)

    override suspend fun clear(serverId: String, sessionId: String) = dao.clear(serverId, sessionId)
}
