package dev.inaki.app.ui.servers

import dev.inaki.core.servers.ServerRepository
import dev.inaki.core.servers.ServerStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The loaded servers, their agents and how each answered the last time it was asked, shared
 * by every screen. [refreshServer] asks one server (agents and sessions) and says how it went.
 */
class ServerHub(
    private val repository: ServerRepository,
    private val refreshServer: suspend (String) -> ServerStatus,
    scope: CoroutineScope,
) {
    private val statuses = MutableStateFlow<Map<String, ServerStatus>>(emptyMap())

    /** Null until the database first answers, so "no servers yet" is not mistaken for "none". */
    val servers: StateFlow<List<ServerView>?> = combine(repository.observe(), statuses, ::Pair)
        .map { (servers, statuses) ->
            servers.map { server ->
                val status = if (server.pairing == null) ServerStatus.UNPAIRED else statuses[server.id]
                ServerView(server, repository.agents(server.id), status)
            }
        }
        .stateIn(scope, SharingStarted.Eagerly, null)

    suspend fun refresh(id: String): ServerStatus {
        val status = refreshServer(id)
        statuses.update { it + (id to status) }
        return status
    }

    /** [id] was just paired (again): its last answer says nothing any more, so ask it afresh. */
    suspend fun paired(id: String): ServerStatus {
        statuses.update { it - id }
        return refresh(id)
    }

    /** Asks every server at once; returns when all have answered. */
    suspend fun refreshAll() = coroutineScope {
        repository.all().forEach { server -> launch { refresh(server.id) } }
    }
}
