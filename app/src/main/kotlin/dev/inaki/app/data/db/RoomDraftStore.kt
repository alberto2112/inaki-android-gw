package dev.inaki.app.data.db

import dev.inaki.app.ui.chat.ChatDraft

/**
 * Unsent composer text per chat, in the encrypted database. It never leaves the device:
 * the server knows nothing of what is being written.
 */
class RoomDraftStore(db: InakiDatabase) {
    private val dao = db.draftDao()

    suspend fun read(chatKey: String): String = dao.text(chatKey).orEmpty()

    /** Keeps [text] for [chatKey]; an empty text forgets the draft. */
    suspend fun write(chatKey: String, text: String) {
        if (text.isEmpty()) dao.delete(chatKey) else dao.upsert(DraftEntity(chatKey, text))
    }

    /** The draft of one persistent session. */
    fun session(serverId: String, sessionId: String): ChatDraft = bound("session:$serverId:$sessionId")

    /** The draft of one ephemeral session. */
    fun ephemeral(serverId: String, ephId: String): ChatDraft = bound("ephemeral:$serverId:$ephId")

    private fun bound(chatKey: String) = object : ChatDraft {
        override suspend fun read() = read(chatKey)
        override suspend fun write(text: String) = write(chatKey, text)
    }
}
