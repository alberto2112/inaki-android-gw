package dev.inaki.app.data.db

import dev.inaki.core.api.InakiApi
import dev.inaki.core.api.Message
import dev.inaki.core.api.MessagePage
import dev.inaki.core.api.lastShown
import dev.inaki.core.servers.MessageCache
import dev.inaki.core.servers.SyncMark
import dev.inaki.core.servers.lastSettled
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** [MessageCache] on the encrypted Room database; each message is kept as JSON. */
class RoomMessageCache(
    db: InakiDatabase,
    /** Messages sent from here that arrived in the server's copy, by their client ids: they no longer wait. */
    private val confirm: suspend (serverId: String, sessionId: String, clientMessageIds: List<String>) -> Unit = { _, _, _ -> },
) : MessageCache {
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
        val rows = rows(serverId, sessionId, messages)
        if (rows.isNotEmpty()) dao.keepLive(serverId, sessionId, rows, MessageCache.LIMIT)
        confirmSent(serverId, sessionId, messages)
    }

    override suspend fun keepSent(serverId: String, sessionId: String, message: Message) =
        rows(serverId, sessionId, listOf(message)).forEach { dao.keepSent(it, MessageCache.LIMIT) }

    private suspend fun confirmSent(serverId: String, sessionId: String, messages: List<Message>) {
        val ids = messages.mapNotNull { it.clientMessageId }
        if (ids.isNotEmpty()) confirm(serverId, sessionId, ids)
    }

    override suspend fun mark(serverId: String, sessionId: String): SyncMark {
        val mark = dao.syncMark(serverId, sessionId)
        return mark.copy(anchor = mark.after?.let { dao.message(serverId, sessionId, it) }?.let(::decodeOrNull))
    }

    override suspend fun sync(
        serverId: String,
        sessionId: String,
        from: SyncMark,
        after: Long?,
        page: MessagePage,
        replace: Boolean,
    ): Boolean =
        dao.sync(from, after, synced(serverId, sessionId, page), MessageCache.LIMIT, replace).also { stored ->
            if (stored) confirmSent(serverId, sessionId, page.messages)
        }

    override suspend fun keepOlder(serverId: String, sessionId: String, before: Long, page: MessagePage) =
        dao.keepOlder(before, synced(serverId, sessionId, page), MessageCache.LIMIT)

    override suspend fun startOver(serverId: String) = dao.startOver(serverId)

    private fun synced(serverId: String, sessionId: String, page: MessagePage) = SyncedPage(
        serverId,
        sessionId,
        rows(serverId, sessionId, page.messages),
        settled = page.lastSettled(),
        hasOlder = page.next != null,
        reachesNewest = page.recientes == null,
    )

    private fun rows(serverId: String, sessionId: String, messages: List<Message>) = messages.mapNotNull { message ->
        message.id?.let { SessionMessageEntity(serverId, sessionId, it, InakiApi.JSON.encodeToString(Message.serializer(), message)) }
    }
}
