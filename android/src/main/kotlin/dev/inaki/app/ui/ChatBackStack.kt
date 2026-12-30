package dev.inaki.app.ui

/** The (server id, session id) of a chat entry on the back stack, or null for any other screen. */
internal typealias ChatOnStack = Pair<String, String>?

/**
 * Where "Ir al mensaje" goes (media-library S9): the index in [stack] (bottom first) of the chat
 * to pop back to, when the nearest chat below the library is the one of [serverId]/[sessionId]
 * (the library was opened from that chat), so no second copy of it is stacked. Null when a new
 * chat must be opened.
 */
internal fun chatToReturnTo(stack: List<ChatOnStack>, serverId: String, sessionId: String): Int? {
    val nearest = stack.indexOfLast { it != null }
    return nearest.takeIf { it >= 0 && stack[it] == serverId to sessionId }
}
