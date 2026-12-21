package dev.inaki.core.servers

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.HttpErrors
import dev.inaki.core.api.InakiApi
import dev.inaki.core.api.MessagePage
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * The one way messages are asked for: what comes after the last one held is stored in the device
 * copy, and the copy is what is shown. Opening a chat, reconnecting, a tool event and the end of a
 * turn all do this same thing.
 */
class SessionSync(
    private val messages: MessageCache,
    /** The API of a server; null when it is not paired. */
    private val api: suspend (serverId: String) -> InakiApi?,
) {
    /** One catch-up at a time per session: two at once would ask for, and store, the same rows. */
    private val locks = ConcurrentHashMap<Pair<String, String>, Mutex>()

    /** Brings the copy of a session up to date. On failure, what already arrived stays stored. */
    suspend fun catchUp(serverId: String, sessionId: String): ApiResult<Unit> =
        locks.getOrPut(serverId to sessionId, ::Mutex).withLock { catchUpLocked(serverId, sessionId) }

    /** [catchUp], then the copy as one page, newest first; its `next` pages the older history. */
    suspend fun latest(serverId: String, sessionId: String): ApiResult<MessagePage> =
        when (val result = catchUp(serverId, sessionId)) {
            is ApiResult.Ok -> {
                val kept = messages.recent(serverId, sessionId).asReversed()
                val hasOlder = messages.mark(serverId, sessionId).hasOlder
                ApiResult.Ok(MessagePage(kept, next = kept.lastOrNull()?.id?.takeIf { hasOlder }))
            }
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }

    private suspend fun catchUpLocked(serverId: String, sessionId: String): ApiResult<Unit> {
        val api = api(serverId) ?: return HttpErrors.noToken()
        // A rewind landing while a page is on its way makes it stale: ask again from where the copy is now.
        repeat(MAX_TRIES) {
            when (val stored = askOnce(api, serverId, sessionId)) {
                is ApiResult.Ok -> if (stored.value) return ApiResult.Ok(Unit)
                is ApiResult.HttpError -> return stored
                is ApiResult.NetworkError -> return stored
            }
        }
        return ApiResult.Ok(Unit)
    }

    /** False when a rewind landed meanwhile. */
    private suspend fun askOnce(api: InakiApi, serverId: String, sessionId: String): ApiResult<Boolean> {
        val from = messages.mark(serverId, sessionId)
        // The last message held is asked for again: finding it there says this is still the server the
        // copy came from. One restored from a backup numbers its new messages below it, and asking
        // only for what comes after would never bring them.
        var anchor = from.anchor
        var replace = false
        var after = if (anchor == null) from.after else from.after?.minus(1)?.takeIf { it > 0 }
        for (request in 0..MAX_PAGES) {
            // More is missing than the device keeps: start over from the newest page.
            if (request == MAX_PAGES) after = null
            val page = when (val result = api.messages(sessionId, after = after, limit = PAGE)) {
                is ApiResult.Ok -> result.value
                is ApiResult.HttpError -> return result
                is ApiResult.NetworkError -> return result
            }
            if (anchor != null && after != null && page.messages.none { it.id == anchor?.id && it.timestamp == anchor?.timestamp }) {
                anchor = null
                after = null
                replace = true
                continue
            }
            anchor = null
            if (!messages.sync(serverId, sessionId, from, after, page, replace)) return ApiResult.Ok(false)
            after = page.recientes ?: break
        }
        return ApiResult.Ok(true)
    }

    private companion object {
        /** The most messages the server gives in one page. */
        const val PAGE = 100

        /** Pages asked forward before starting over: past them the copy would only drop what came first. */
        const val MAX_PAGES = MessageCache.LIMIT / PAGE + 1
        const val MAX_TRIES = 3
    }
}
