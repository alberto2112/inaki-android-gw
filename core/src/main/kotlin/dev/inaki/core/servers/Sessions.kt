package dev.inaki.core.servers

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Session
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.tls.Tls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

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
    private val messages: MessageCache,
) {
    fun observe(): Flow<List<CachedSession>> = store.observe()

    /** Reloads the agents and the sessions of one server; the cache keeps its last list on failure. */
    suspend fun refresh(serverId: String): ServerStatus {
        val server = servers.get(serverId) ?: return ServerStatus.UNPAIRED
        val api = manager.api(server) ?: return ServerStatus.UNPAIRED
        when (val me = api.me()) {
            is ApiResult.Ok -> servers.replaceAgents(serverId, me.value.agents)
            is ApiResult.HttpError -> return statusOf(me)
            is ApiResult.NetworkError -> return statusOf(me)
        }
        return when (val sessions = api.listSessions()) {
            is ApiResult.Ok -> {
                store.replace(serverId, sessions.value)
                ServerStatus.ONLINE
            }
            is ApiResult.HttpError -> statusOf(sessions)
            is ApiResult.NetworkError -> statusOf(sessions)
        }
    }

    /**
     * [refresh], then the newest page of every session of that server with unread messages is
     * kept on the device (offline history), so what arrived while away can be read offline.
     * A page that cannot be fetched or kept is left for the next time.
     */
    suspend fun refreshAndSync(serverId: String): ServerStatus {
        val status = refresh(serverId)
        if (status != ServerStatus.ONLINE) return status
        val api = servers.get(serverId)?.let(manager::api) ?: return status
        store.observe().first()
            .filter { it.serverId == serverId && it.session.unread > 0 }
            .forEach { cached ->
                val page = api.messages(cached.session.id)
                if (page !is ApiResult.Ok) return@forEach
                try {
                    messages.keep(serverId, cached.session.id, page.value.messages)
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
                store.upsert(serverId, result.value)
                ServerResult.Ok(CachedSession(serverId, result.value))
            }
            is ApiResult.HttpError -> ServerResult.Err(ServerError.Api(result))
            is ApiResult.NetworkError -> ServerResult.Err(ServerError.Api(result))
        }
    }

    /**
     * `PATCH /v1/sessions/{id}` with the trimmed [title], cached at once. A blank title is
     * refused here; the inbox answers `409 bandeja_no_renombrable`.
     */
    suspend fun rename(serverId: String, sessionId: String, title: String): ServerResult<CachedSession> {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return ServerResult.Err(ServerError.BlankTitle)
        val server = servers.get(serverId) ?: return ServerResult.Err(ServerError.NotFound)
        val api = manager.api(server) ?: return ServerResult.Err(ServerError.NotPaired)
        return when (val result = api.renameSession(sessionId, trimmed)) {
            is ApiResult.Ok -> {
                // The answer does not say whether a turn is running: the cached row does.
                val working = store.observe().first()
                    .firstOrNull { it.serverId == serverId && it.session.id == sessionId }?.session?.working ?: false
                val session = result.value.copy(working = working)
                store.upsert(serverId, session)
                ServerResult.Ok(CachedSession(serverId, session))
            }
            is ApiResult.HttpError -> ServerResult.Err(ServerError.Api(result))
            is ApiResult.NetworkError -> ServerResult.Err(ServerError.Api(result))
        }
    }

    companion object {
        /** The longest title the server takes (`PATCH /v1/sessions/{id}`). */
        const val MAX_TITLE = 200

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
