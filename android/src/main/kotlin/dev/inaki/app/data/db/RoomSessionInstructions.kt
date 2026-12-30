package dev.inaki.app.data.db

import dev.inaki.core.servers.SessionInstructions
import dev.inaki.core.servers.SessionInstructionsStore

/** [SessionInstructionsStore] on the encrypted Room database. */
class RoomSessionInstructions(db: InakiDatabase) : SessionInstructionsStore {
    private val dao = db.sessionInstructionsDao()

    override suspend fun get(serverId: String, sessionId: String): SessionInstructions? =
        dao.get(serverId, sessionId)?.toInstructions()

    override suspend fun put(instructions: SessionInstructions) = dao.upsert(
        SessionInstructionsEntity(instructions.serverId, instructions.sessionId, instructions.text, instructions.pending),
    )

    override suspend fun pending(serverId: String): List<SessionInstructions> =
        dao.pending(serverId).map { it.toInstructions() }

    override suspend fun settle(sent: SessionInstructions, confirmed: String?) {
        if (confirmed == null) dao.dropWaiting(sent.serverId, sent.sessionId, sent.text)
        else dao.confirm(sent.serverId, sent.sessionId, sent.text, confirmed)
    }

    private fun SessionInstructionsEntity.toInstructions() = SessionInstructions(serverId, sessionId, text, pending)
}
