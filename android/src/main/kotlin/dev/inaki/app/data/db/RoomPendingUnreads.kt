package dev.inaki.app.data.db

import dev.inaki.core.servers.PendingUnread
import dev.inaki.core.servers.PendingUnreads
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** [PendingUnreads] on the encrypted Room database. */
class RoomPendingUnreads(db: InakiDatabase) : PendingUnreads {
    private val dao = db.pendingUnreadDao()

    override fun observe(): Flow<List<PendingUnread>> =
        dao.observeAll().map { all -> all.map { PendingUnread(it.serverId, it.sessionId, it.unread) } }

    override suspend fun put(mark: PendingUnread) =
        dao.upsert(PendingUnreadEntity(mark.serverId, mark.sessionId, mark.unread))

    override suspend fun of(serverId: String): List<PendingUnread> =
        dao.forServer(serverId).map { PendingUnread(it.serverId, it.sessionId, it.unread) }

    override suspend fun remove(mark: PendingUnread) = dao.delete(mark.serverId, mark.sessionId, mark.unread)

    override suspend fun clear(serverId: String, sessionId: String) = dao.clear(serverId, sessionId)
}
