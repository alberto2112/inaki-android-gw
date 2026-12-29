package dev.inaki.app.data.db

import dev.inaki.core.servers.PendingRename
import dev.inaki.core.servers.PendingRenames

/** [PendingRenames] on the encrypted Room database. */
class RoomPendingRenames(db: InakiDatabase) : PendingRenames {
    private val dao = db.pendingRenameDao()

    override suspend fun put(rename: PendingRename) =
        dao.upsert(PendingRenameEntity(rename.serverId, rename.sessionId, rename.title))

    override suspend fun of(serverId: String): List<PendingRename> =
        dao.forServer(serverId).map { PendingRename(it.serverId, it.sessionId, it.title) }

    override suspend fun remove(rename: PendingRename) = dao.delete(rename.serverId, rename.sessionId, rename.title)

    override suspend fun clear(serverId: String, sessionId: String) = dao.clear(serverId, sessionId)
}
