package dev.inaki.core.servers

import dev.inaki.core.api.Message
import dev.inaki.core.api.MessagePage
import kotlinx.coroutines.flow.Flow

/**
 * The device copy of each persistent session's newest messages, so a chat can be read
 * offline. Only messages with a server id are kept: the copy is keyed by it.
 */
interface MessageCache {
    /** Where the copy of a session stands: what [sync] needs to know before asking the server. */
    suspend fun mark(serverId: String, sessionId: String): SyncMark

    /**
     * Stores a [page] the server answered to `after=`[after] (null: its newest page), asked for
     * when the copy stood at [from]. Within the page's reach the copy becomes what the page says:
     * rows the server no longer has go. False, storing nothing, when a rewind landed since [from]:
     * the page may hold what it erased. With [replace] nothing kept before is taken as continuing the
     * page: the copy came from another history.
     */
    suspend fun sync(
        serverId: String,
        sessionId: String,
        from: SyncMark,
        after: Long?,
        page: MessagePage,
        replace: Boolean = false,
    ): Boolean

    /** Adds the [page] asked for with `before=`[before], if it continues the copy: the copy has no holes. */
    suspend fun keepOlder(serverId: String, sessionId: String, before: Long, page: MessagePage)

    /** Events of this server were lost: the next [sync] of each session starts from its newest page. */
    suspend fun startOver(serverId: String)

    /**
     * The copy of a session, now and each time it changes: what an open chat shows. While it is
     * observed nothing is dropped for being past [LIMIT], so the older pages asked for stay in it.
     */
    fun observe(serverId: String, sessionId: String): Flow<KeptMessages>

    /**
     * Adds [messages] that arrived live to the copy of a session (a message already kept is replaced),
     * except the ones [sync] already went past: an old event replayed says nothing new. Drops
     * all but the newest [LIMIT], unless the session is being observed.
     */
    suspend fun keep(serverId: String, sessionId: String, messages: List<Message>)

    /**
     * Adds a [message] sent from here, with the id the server just gave it: it is on the device before
     * it stops waiting to be sent, even if the server's own copy has not arrived.
     */
    suspend fun keepSent(serverId: String, sessionId: String, message: Message)

    /**
     * Forgets the kept messages of a session whose id is [fromId] or later (a rewind erased
     * them); the next [sync] asks from before them.
     */
    suspend fun dropFrom(serverId: String, sessionId: String, fromId: Long)

    /** The agent read the messages [ids]: the ones kept stop waiting for it ([Message.delivery]). */
    suspend fun taken(serverId: String, sessionId: String, ids: Collection<Long>)

    /** The messages [ids] were taken back from the server before the agent read them: they go. */
    suspend fun withdrawn(serverId: String, sessionId: String, ids: Collection<Long>)

    companion object {
        /** Messages kept per session while its chat is closed. */
        const val LIMIT = 256
    }
}

/** The messages of a session kept on this device, oldest first and without holes. */
data class KeptMessages(
    val messages: List<Message> = emptyList(),
    /** The server has messages older than these. */
    val hasOlder: Boolean = false,
) {
    val oldest: Long? get() = messages.firstOrNull()?.id
    val newest: Long? get() = messages.lastOrNull()?.id

    operator fun contains(id: Long) = messages.any { it.id == id }
}

/** Where the device copy of a session stands against the server. */
data class SyncMark(
    /** Ask for what comes after this id; null: ask for the newest page. */
    val after: Long? = null,
    /** The newest message kept, including ones that arrived live past [after]. */
    val newest: Long? = null,
    /** The server has messages older than the ones kept. */
    val hasOlder: Boolean = false,
    /** Rewinds seen: a page asked for before the last one is not stored. */
    val drops: Long = 0,
    /**
     * The kept message [after] names, when it is kept. A server that no longer has it is not the one
     * the copy came from: it was restored from a backup, and its numbers went back.
     */
    val anchor: Message? = null,
)

/**
 * The newest row of a page that will not change any more: an answer that ended its turn. The rows
 * of a running turn may still be edited in place (a photo gets its analysis), so they are asked for
 * again until the turn has its answer. So is a message the agent has still to read, and what follows it.
 */
fun MessagePage.lastSettled(): Long? {
    val unread = messages.filter { it.delivery != null }.mapNotNull { it.id }.minOrNull() ?: Long.MAX_VALUE
    return messages.filter { it.role == "assistant" && it.toolCalls.isNullOrEmpty() }.mapNotNull { it.id }.filter { it < unread }.maxOrNull()
}
