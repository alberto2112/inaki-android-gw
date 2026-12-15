package dev.inaki.app.data.db

import dev.inaki.core.api.InakiApi
import dev.inaki.core.api.Message
import dev.inaki.core.api.lastShown
import dev.inaki.core.servers.MessageCache
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** [MessageCache] on the encrypted Room database; each message is kept as JSON. */
class RoomMessageCache(db: InakiDatabase) : MessageCache {
    private val dao = db.sessionMessageDao()

    override suspend fun recent(serverId: String, sessionId: String): List<Message> =
        dao.messages(serverId, sessionId).map { InakiApi.JSON.decodeFromString(Message.serializer(), it) }

    /** Each session's newest message a person would read (chat-list-cards S7). */
    fun observeLast(): Flow<Map<Pair<String, String>, Message>> = dao.observeNewest(LAST_WINDOW).map { rows ->
        rows.groupBy { it.serverId to it.sessionId }.mapNotNull { (key, kept) ->
            lastShown(kept.mapNotNull { decodeOrNull(it.message) })?.let { key to it }
        }.toMap()
    }

    override suspend fun dropFrom(serverId: String, sessionId: String, fromId: Long) =
        dao.dropFrom(serverId, sessionId, fromId)

    override suspend fun keep(serverId: String, sessionId: String, messages: List<Message>) {
        val rows = messages.mapNotNull { message ->
            message.id?.let { SessionMessageEntity(serverId, sessionId, it, InakiApi.JSON.encodeToString(Message.serializer(), message)) }
        }
        if (rows.isNotEmpty()) dao.keep(serverId, sessionId, rows, MessageCache.LIMIT)
    }
}
