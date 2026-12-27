package dev.inaki.app.data.db

import dev.inaki.core.api.Session
import dev.inaki.core.servers.CachedSession
import dev.inaki.core.servers.SessionStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** [SessionStore] on the encrypted Room database. */
class RoomSessionStore(db: InakiDatabase) : SessionStore {
    private val dao = db.sessionDao()
    private val instructions = db.sessionInstructionsDao()
    private val folders = db.folderDao()
    private val subscriptions = db.smsSubscriptionDao()

    override fun observe(): Flow<List<CachedSession>> =
        dao.observeAll().map { rows -> rows.map { CachedSession(it.serverId, it.toSession()) } }

    override suspend fun replace(serverId: String, sessions: List<Session>) =
        dao.replace(serverId, sessions.map { it.toEntity(serverId) })

    override suspend fun upsert(serverId: String, session: Session) =
        dao.upsert(listOf(session.toEntity(serverId)))

    /** The session is gone: its instructions kept on the device, its place in a folder and its SMS subscription go with it. */
    override suspend fun remove(serverId: String, sessionId: String) {
        dao.remove(serverId, sessionId)
        instructions.remove(serverId, sessionId)
        folders.takeOut(serverId, sessionId, ephemeral = false)
        subscriptions.remove(serverId, sessionId)
    }

    override suspend fun setUnread(serverId: String, sessionId: String, unread: Int) =
        dao.setUnread(serverId, sessionId, unread)

    override suspend fun setWorking(serverId: String, sessionId: String, working: Boolean) =
        dao.setWorking(serverId, sessionId, working)
}

private fun SessionEntity.toSession() =
    Session(sessionId, agentId, kind, title, createdAt, updatedAt, unread, working)

private fun Session.toEntity(serverId: String) =
    SessionEntity(serverId, id, agentId, kind, title, createdAt, updatedAt, unread, working)
