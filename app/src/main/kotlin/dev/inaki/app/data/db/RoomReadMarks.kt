package dev.inaki.app.data.db

import dev.inaki.app.ui.chat.ReadMark

/**
 * The newest message read in each persistent session, in the encrypted database (first-unread S1).
 * It never leaves the device: another device of the same person keeps its own.
 */
class RoomReadMarks(db: InakiDatabase) {
    private val dao = db.readMarkDao()

    /** The mark of one persistent session. */
    fun session(serverId: String, sessionId: String): ReadMark = object : ReadMark {
        override suspend fun read(): Long? = dao.messageId(serverId, sessionId)
        override suspend fun write(messageId: Long) = dao.upsert(ReadMarkEntity(serverId, sessionId, messageId))
    }
}
