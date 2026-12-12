package dev.inaki.core.servers

import dev.inaki.core.api.Message

/**
 * The device copy of each persistent session's newest messages, so a chat can be read
 * offline. Only messages with a server id are kept: the copy is keyed by it.
 */
interface MessageCache {
    /** The kept messages of a session, oldest first; empty when nothing was kept. */
    suspend fun recent(serverId: String, sessionId: String): List<Message>

    /**
     * Adds [messages] to the copy of a session (a message already kept is replaced) and drops
     * all but the newest [LIMIT].
     */
    suspend fun keep(serverId: String, sessionId: String, messages: List<Message>)

    /** Forgets the kept messages of a session whose id is [fromId] or later (a rewind erased them). */
    suspend fun dropFrom(serverId: String, sessionId: String, fromId: Long)

    companion object {
        /** Messages kept per session. */
        const val LIMIT = 256
    }
}
