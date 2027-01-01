package dev.inaki.core.servers

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.InakiApi
import dev.inaki.core.api.Session
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.tls.Tls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A session as cached on this device; `(serverId, session.id)` identifies it (diseño §13.1). */
data class CachedSession(val serverId: String, val session: Session)

/** Local cache of each server's session list. */
interface SessionStore {
    fun observe(): Flow<List<CachedSession>>

    /** Makes [sessions] the whole cached list of [serverId]. */
    suspend fun replace(serverId: String, sessions: List<Session>)

    suspend fun upsert(serverId: String, session: Session)

    suspend fun remove(serverId: String, sessionId: String)

    suspend fun setUnread(serverId: String, sessionId: String, unread: Int)

    /** Whether the agent is answering in that session right now (`trabajando`). */
    suspend fun setWorking(serverId: String, sessionId: String, working: Boolean)
}

/** A new title given without network, waiting on this device to reach the server. */
data class PendingRename(val serverId: String, val sessionId: String, val title: String)

/** The renames still to send, one per session (the last one given), kept in the encrypted database. */
interface PendingRenames {
    /** Keeps [rename], replacing any other still waiting for the same session. */
    suspend fun put(rename: PendingRename)

    suspend fun of(serverId: String): List<PendingRename>

    /** Sent or refused: dropped only if it is still that title (a newer one given meanwhile stays). */
    suspend fun remove(rename: PendingRename)

    /** A rename that reached the server: anything older for that session is moot. */
    suspend fun clear(serverId: String, sessionId: String)
}

/** Whether a session should read as unread, set without network and waiting to reach the server. */
data class PendingUnread(val serverId: String, val sessionId: String, val unread: Boolean)

/** The unread marks still to send, one per session (the last state given), kept in the encrypted database. */
interface PendingUnreads {
    /** Every mark still waiting, on every server: the list shows them as not confirmed yet. */
    fun observe(): Flow<List<PendingUnread>>

    /** Keeps [mark], replacing any other still waiting for the same session. */
    suspend fun put(mark: PendingUnread)

    suspend fun of(serverId: String): List<PendingUnread>

    /** Sent or refused: dropped only if it is still that state (a newer one given meanwhile stays). */
    suspend fun remove(mark: PendingUnread)

    /** A mark that reached the server: anything older for that session is moot. */
    suspend fun clear(serverId: String, sessionId: String)
}

/**
 * A session's own instructions for the agent, as kept on this device. [pending]: given
 * without network, not yet on the server.
 */
data class SessionInstructions(
    val serverId: String,
    val sessionId: String,
    val text: String,
    val pending: Boolean = false,
)

/** The device copy of each session's instructions, kept in the encrypted database. */
interface SessionInstructionsStore {
    suspend fun get(serverId: String, sessionId: String): SessionInstructions?

    /** Keeps [instructions], replacing whatever that session had. */
    suspend fun put(instructions: SessionInstructions)

    /** The instructions still to send to [serverId]. */
    suspend fun pending(serverId: String): List<SessionInstructions>

    /**
     * The server answered [sent]: it becomes [confirmed] (null drops it), but only while it is
     * still the text waiting; a newer one given meanwhile stays.
     */
    suspend fun settle(sent: SessionInstructions, confirmed: String?)
}

/** How a server answered the last time the app asked it. */
enum class ServerStatus {
    /** Answered with the device token. */
    ONLINE,

    /** Did not answer: network, DNS, TLS reset, 5xx. */
    OFFLINE,

    /** Answered with another key than the pinned one: pair again (S15). */
    KEY_CHANGED,

    /** Answered `401 no_autenticado`: the operator revoked this device. Pair again. */
    REVOKED,

    /** Not paired yet. */
    UNPAIRED,
}

/** Lists, refreshes and creates sessions across the paired servers. */
class SessionDirectory(
    private val servers: ServerRepository,
    private val manager: ServerManager,
    private val store: SessionStore,
    private val sync: SessionSync,
    private val renames: PendingRenames,
    private val unreads: PendingUnreads,
    private val instructions: SessionInstructionsStore,
    /** The folders follow every refresh; null leaves them alone. */
    private val folders: FolderSync? = null,
) {
    /** How many sessions were created here: a list asked for before the last one does not have it. */
    private var creations = 0

    /** Keeps a list from being cached between a creation and its count. */
    private val caching = Mutex()

    fun observe(): Flow<List<CachedSession>> = store.observe()

    /** Unread marks given without network, not yet taken by the server. */
    fun observePendingUnreads(): Flow<List<PendingUnread>> = unreads.observe()

    /** Reloads the agents and the sessions of one server; the cache keeps its last list on failure. */
    suspend fun refresh(serverId: String): ServerStatus {
        val server = servers.get(serverId) ?: return ServerStatus.UNPAIRED
        val api = manager.api(server) ?: return ServerStatus.UNPAIRED
        when (val me = api.me()) {
            is ApiResult.Ok -> manager.applyMe(serverId, api, me.value)
            is ApiResult.HttpError -> return statusOf(me)
            is ApiResult.NetworkError -> return statusOf(me)
        }
        sendRenames(serverId, api)
        sendUnreads(serverId, api)
        sendInstructions(serverId, api)
        do {
            val before = caching.withLock { creations }
            val sessions = when (val result = api.listSessions()) {
                is ApiResult.Ok -> result.value
                is ApiResult.HttpError -> return statusOf(result)
                is ApiResult.NetworkError -> return statusOf(result)
            }
            val cached = caching.withLock {
                // One created meanwhile may not be in this list, which would take it away: ask again.
                if (creations != before) return@withLock false
                // A rename that could not be sent yet keeps its title over the server's. An unread
                // mark does not touch the count: the count is only what the server confirmed.
                val waiting = renames.of(serverId).associate { it.sessionId to it.title }
                store.replace(serverId, sessions.map { s -> waiting[s.id]?.let { s.copy(title = it) } ?: s })
                true
            }
        } while (!cached)
        // Folders that could not be read do not spoil the refresh: the next one tries again.
        folders?.sync(serverId)
        return ServerStatus.ONLINE
    }

    /**
     * [refresh], then the copy of every session of that server with unread messages catches up
     * (offline history), so what arrived while away can be read offline. One that cannot be fetched
     * or kept is left for the next time.
     */
    suspend fun refreshAndSync(serverId: String): ServerStatus {
        val status = refresh(serverId)
        if (status != ServerStatus.ONLINE) return status
        store.observe().first()
            .filter { it.serverId == serverId && it.session.unread > 0 }
            .forEach { cached ->
                try {
                    sync.catchUp(serverId, cached.session.id)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // The copy could not be written: the refresh still stands, the next one retries.
                }
            }
        return status
    }

    /** [refresh] for every server, keyed by server id. */
    suspend fun refreshAll(): Map<String, ServerStatus> =
        servers.all().associate { it.id to refresh(it.id) }

    /** `POST /v1/sessions` on [serverId], cached at once. */
    suspend fun create(serverId: String, agentId: String): ServerResult<CachedSession> {
        val server = servers.get(serverId) ?: return ServerResult.Err(ServerError.NotFound)
        val api = manager.api(server) ?: return ServerResult.Err(ServerError.NotPaired)
        return when (val result = api.createSession(agentId)) {
            is ApiResult.Ok -> {
                caching.withLock {
                    // Counted first: cut short while it is written, an older list would still take it away.
                    creations++
                    store.upsert(serverId, result.value)
                }
                ServerResult.Ok(CachedSession(serverId, result.value))
            }
            is ApiResult.HttpError -> ServerResult.Err(ServerError.Api(result))
            is ApiResult.NetworkError -> ServerResult.Err(ServerError.Api(result))
        }
    }

    /**
     * `PATCH /v1/sessions/{id}` with the trimmed [title], cached at once. A blank title is
     * refused here; the inbox answers `409 bandeja_no_renombrable`. Without network (or a
     * server that cannot answer right now) the new title is shown at once and kept to send
     * with the next [refresh].
     */
    suspend fun rename(serverId: String, sessionId: String, title: String): ServerResult<CachedSession> {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return ServerResult.Err(ServerError.BlankTitle)
        val server = servers.get(serverId) ?: return ServerResult.Err(ServerError.NotFound)
        val api = manager.api(server) ?: return ServerResult.Err(ServerError.NotPaired)
        val failure = when (val result = api.renameSession(sessionId, trimmed)) {
            is ApiResult.Ok -> {
                renames.clear(serverId, sessionId)
                return ServerResult.Ok(cacheRenamed(serverId, result.value))
            }
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }
        val cached = cachedSession(serverId, sessionId)
        if (!isTransient(failure) || cached == null) return ServerResult.Err(ServerError.Api(failure))
        renames.put(PendingRename(serverId, sessionId, trimmed))
        return ServerResult.Ok(cacheRenamed(serverId, cached.copy(title = trimmed)))
    }

    /**
     * Sends the renames given without network. One the server cannot take yet waits for the
     * next refresh; one it refuses for good (session gone, inbox) is dropped.
     */
    private suspend fun sendRenames(serverId: String, api: InakiApi) {
        for (rename in renames.of(serverId)) {
            val result = api.renameSession(rename.sessionId, rename.title)
            // Any network failure, a changed key included, waits: only the server's own answer drops it.
            if (isTransient(result) || result is ApiResult.NetworkError) continue
            renames.remove(rename)
            if (result is ApiResult.Ok) cacheRenamed(serverId, result.value)
        }
    }

    /**
     * Marks the session as unread or read (`PUT /v1/sessions/{id}/unread`). The cached count
     * only ever takes the server's answer; without network (or a server that cannot answer
     * right now) the state is kept to send with the next [refresh] and shows in
     * [observePendingUnreads] until then. Sending a state, not a toggle, makes that safe to repeat.
     */
    suspend fun setUnread(serverId: String, sessionId: String, unread: Boolean): ServerResult<Unit> {
        val server = servers.get(serverId) ?: return ServerResult.Err(ServerError.NotFound)
        val api = manager.api(server) ?: return ServerResult.Err(ServerError.NotPaired)
        val failure = when (val result = api.setUnread(sessionId, unread)) {
            is ApiResult.Ok -> {
                unreads.clear(serverId, sessionId)
                store.setUnread(serverId, sessionId, result.value)
                return ServerResult.Ok(Unit)
            }
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }
        val cached = cachedSession(serverId, sessionId)
        if (!isTransient(failure) || cached == null) return ServerResult.Err(ServerError.Api(failure))
        unreads.put(PendingUnread(serverId, sessionId, unread))
        return ServerResult.Ok(Unit)
    }

    /** Sends the unread marks given without network, as [sendRenames] does for titles. */
    private suspend fun sendUnreads(serverId: String, api: InakiApi) {
        for (mark in unreads.of(serverId)) {
            val result = api.setUnread(mark.sessionId, mark.unread)
            if (isTransient(result) || result is ApiResult.NetworkError) continue
            unreads.remove(mark)
            if (result is ApiResult.Ok) store.setUnread(serverId, mark.sessionId, result.value)
        }
    }

    /**
     * The session's instructions (`GET /v1/sessions/{id}/instructions`), kept on the device.
     * Ones waiting to be sent are what the person last gave, so they are read from the device
     * without asking. Without network the device copy stands in; with none the read fails.
     */
    suspend fun instructions(serverId: String, sessionId: String): ServerResult<SessionInstructions> {
        val kept = instructions.get(serverId, sessionId)
        if (kept?.pending == true) return ServerResult.Ok(kept)
        val server = servers.get(serverId) ?: return ServerResult.Err(ServerError.NotFound)
        val api = manager.api(server) ?: return ServerResult.Err(ServerError.NotPaired)
        val failure = when (val result = api.sessionInstructions(sessionId)) {
            is ApiResult.Ok -> {
                val read = SessionInstructions(serverId, sessionId, result.value)
                instructions.put(read)
                return ServerResult.Ok(read)
            }
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }
        if (isTransient(failure) && kept != null) return ServerResult.Ok(kept)
        return ServerResult.Err(ServerError.Api(failure))
    }

    /**
     * Sets the session's instructions, trimmed (`PUT /v1/sessions/{id}/instructions`); an empty
     * text clears them. Without network (or a server that cannot answer right now) they are
     * kept on the device as [SessionInstructions.pending] and sent with the next [refresh].
     */
    suspend fun setInstructions(serverId: String, sessionId: String, text: String): ServerResult<SessionInstructions> {
        val trimmed = text.trim()
        if (trimmed.length > MAX_INSTRUCTIONS) return ServerResult.Err(ServerError.InstructionsTooLong)
        val server = servers.get(serverId) ?: return ServerResult.Err(ServerError.NotFound)
        val api = manager.api(server) ?: return ServerResult.Err(ServerError.NotPaired)
        val failure = when (val result = api.setSessionInstructions(sessionId, trimmed)) {
            is ApiResult.Ok -> {
                val saved = SessionInstructions(serverId, sessionId, result.value)
                instructions.put(saved)
                return ServerResult.Ok(saved)
            }
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }
        if (!isTransient(failure) || cachedSession(serverId, sessionId) == null) {
            return ServerResult.Err(ServerError.Api(failure))
        }
        val waiting = SessionInstructions(serverId, sessionId, trimmed, pending = true)
        instructions.put(waiting)
        return ServerResult.Ok(waiting)
    }

    /** Sends the instructions given without network, as [sendRenames] does for titles. */
    private suspend fun sendInstructions(serverId: String, api: InakiApi) {
        for (waiting in instructions.pending(serverId)) {
            val result = api.setSessionInstructions(waiting.sessionId, waiting.text)
            if (isTransient(result) || result is ApiResult.NetworkError) continue
            instructions.settle(waiting, (result as? ApiResult.Ok)?.value)
        }
    }

    private suspend fun cachedSession(serverId: String, sessionId: String): Session? =
        store.observe().first().firstOrNull { it.serverId == serverId && it.session.id == sessionId }?.session

    /** Caches a renamed [session]; the rename's answer does not say whether a turn is running, the cached row does. */
    private suspend fun cacheRenamed(serverId: String, session: Session): CachedSession {
        val renamed = session.copy(working = cachedSession(serverId, session.id)?.working ?: false)
        store.upsert(serverId, renamed)
        return CachedSession(serverId, renamed)
    }

    companion object {
        /** No network, rate limited or a server error: worth sending again later. */
        internal fun isTransient(result: ApiResult<*>): Boolean = when (result) {
            is ApiResult.NetworkError -> !Tls.isKeyMismatch(result.cause)
            is ApiResult.HttpError -> result.status == TOO_MANY_REQUESTS || result.status >= SERVER_ERROR
            is ApiResult.Ok -> false
        }

        private const val TOO_MANY_REQUESTS = 429
        private const val SERVER_ERROR = 500

        /** The longest title the server takes (`PATCH /v1/sessions/{id}`). */
        const val MAX_TITLE = 200

        /** The longest instructions the server takes (`PUT /v1/sessions/{id}/instructions`). */
        const val MAX_INSTRUCTIONS = 4000

        /** What a failed call says about the server, for the status shown next to it. */
        fun statusOf(error: ApiResult<Nothing>): ServerStatus = when (error) {
            is ApiResult.NetworkError ->
                if (Tls.isKeyMismatch(error.cause)) ServerStatus.KEY_CHANGED else ServerStatus.OFFLINE
            is ApiResult.HttpError ->
                if (error.error == ApiResult.NOT_AUTHENTICATED) ServerStatus.REVOKED else ServerStatus.OFFLINE
            is ApiResult.Ok -> ServerStatus.ONLINE
        }

        /** What the live event stream says about the server; null for an ordinary event. */
        fun statusOf(update: StreamUpdate): ServerStatus? = when (update) {
            StreamUpdate.Connected -> ServerStatus.ONLINE
            is StreamUpdate.Disconnected -> update.reason?.let(::statusOf) ?: ServerStatus.OFFLINE
            is StreamUpdate.Unauthorized -> ServerStatus.REVOKED
            is StreamUpdate.Event -> null
        }
    }
}
