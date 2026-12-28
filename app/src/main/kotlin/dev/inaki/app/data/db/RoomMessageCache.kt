package dev.inaki.app.data.db

import dev.inaki.core.api.InakiApi
import dev.inaki.core.api.Message
import dev.inaki.core.api.MessagePage
import dev.inaki.core.api.lastShown
import dev.inaki.core.servers.KeptMessages
import dev.inaki.core.servers.MessageCache
import dev.inaki.core.servers.SyncMark
import dev.inaki.core.servers.lastSettled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** [MessageCache] on the encrypted Room database; each message is kept as JSON. */
class RoomMessageCache(
    db: InakiDatabase,
    /** Messages sent from here that arrived in the server's copy as read, by their client ids: they are done. */
    private val confirm: suspend (serverId: String, sessionId: String, clientMessageIds: List<String>) -> Unit = { _, _, _ -> },
    /** The same, for the ones the agent has still to read: they do not have to be sent. */
    private val delivered: suspend (serverId: String, sessionId: String, clientMessageIds: List<String>) -> Unit = { _, _, _ -> },
) : MessageCache {
    private val dao = db.sessionMessageDao()

    /** How many observe each session right now: none of its messages is dropped meanwhile. */
    private val observed = ConcurrentHashMap<Pair<String, String>, Int>()

    override fun observe(serverId: String, sessionId: String): Flow<KeptMessages> = flow {
        val session = serverId to sessionId
        // What an earlier visit paged in goes, also when that one was cut (the app killed).
        if (observed.merge(session, 1, Int::plus) == 1) trim(serverId, sessionId)
        try {
            emitAll(decoded(dao.observe(serverId, sessionId)))
        } finally {
            if (observed.computeIfPresent(session) { _, count -> (count - 1).takeIf { it > 0 } } == null) {
                withContext(NonCancellable) { trim(serverId, sessionId) }
            }
        }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    /** Each row is read from its JSON once, however many times the copy changes around it. */
    private fun decoded(rows: Flow<List<KeptRow>>): Flow<KeptMessages> {
        var last = emptyMap<Long, Pair<String, Message>>()
        return rows.map { all ->
            last = all.mapNotNull { row ->
                last[row.messageId]?.takeIf { it.first == row.message }?.let { row.messageId to it }
                    ?: decodeOrNull(row.message)?.let { row.messageId to (row.message to it) }
            }.toMap()
            KeptMessages(last.values.map { it.second }, hasOlder = all.firstOrNull()?.hasOlder == true)
        }
    }

    private suspend fun trim(serverId: String, sessionId: String) =
        dao.keep(serverId, sessionId, emptyList(), MessageCache.LIMIT)

    private fun limit(serverId: String, sessionId: String) =
        if (observed.containsKey(serverId to sessionId)) Int.MAX_VALUE else MessageCache.LIMIT

    /** Each session's newest message a person would read (chat-list-cards S7). */
    fun observeLast(): Flow<Map<Pair<String, String>, Message>> = dao.observeNewest(LAST_WINDOW).map { rows ->
        rows.groupBy { it.serverId to it.sessionId }.mapNotNull { (key, kept) ->
            lastShown(kept.mapNotNull { decodeOrNull(it.message) })?.let { key to it }
        }.toMap()
    }

    override suspend fun dropFrom(serverId: String, sessionId: String, fromId: Long) =
        dao.dropFrom(serverId, sessionId, fromId)

    override suspend fun taken(serverId: String, sessionId: String, ids: Collection<Long>) =
        dao.rewrite(serverId, sessionId, ids) { row -> decodeOrNull(row)?.let { encode(it.copy(delivery = null)) } ?: row }

    override suspend fun withdrawn(serverId: String, sessionId: String, ids: Collection<Long>) =
        dao.rewrite(serverId, sessionId, ids) { null }

    override suspend fun keep(serverId: String, sessionId: String, messages: List<Message>) {
        val rows = rows(serverId, sessionId, messages)
        if (rows.isNotEmpty()) dao.keepLive(serverId, sessionId, rows, limit(serverId, sessionId))
        confirmSent(serverId, sessionId, messages)
    }

    override suspend fun keepSent(serverId: String, sessionId: String, message: Message) =
        rows(serverId, sessionId, listOf(message)).forEach { dao.keepSent(it, limit(serverId, sessionId)) }

    private suspend fun confirmSent(serverId: String, sessionId: String, messages: List<Message>) {
        val (queued, read) = messages.filter { it.clientMessageId != null }.partition { it.delivery == Message.QUEUED }
        if (read.isNotEmpty()) confirm(serverId, sessionId, read.mapNotNull { it.clientMessageId })
        if (queued.isNotEmpty()) delivered(serverId, sessionId, queued.mapNotNull { it.clientMessageId })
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
        dao.sync(from, after, synced(serverId, sessionId, page), limit(serverId, sessionId), replace).also { stored ->
            if (stored) confirmSent(serverId, sessionId, page.messages)
        }

    override suspend fun keepOlder(serverId: String, sessionId: String, before: Long, page: MessagePage) =
        dao.keepOlder(before, synced(serverId, sessionId, page), limit(serverId, sessionId))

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
        message.id?.let { SessionMessageEntity(serverId, sessionId, it, encode(message)) }
    }

    private fun encode(message: Message) = InakiApi.JSON.encodeToString(Message.serializer(), message)
}
