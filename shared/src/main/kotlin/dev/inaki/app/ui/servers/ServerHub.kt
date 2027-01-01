package dev.inaki.app.ui.servers

import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerRepository
import dev.inaki.core.servers.ServerStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch

/**
 * The loaded servers, their agents and how each answered the last time it was asked, shared
 * by every screen. [refreshServer] asks one server (agents and sessions) and says how it went.
 */
class ServerHub(
    private val repository: ServerRepository,
    private val refreshServer: suspend (String) -> ServerStatus,
    scope: CoroutineScope,
    versions: Flow<(Server) -> String?> = flowOf({ null }),
    listsDevices: Flow<(Server) -> Boolean> = flowOf({ false }),
) {
    /** Each server's last answer, tagged with the refresh that produced it. */
    private data class Answer(val round: Long, val status: ServerStatus?)

    private data class Known(
        val servers: List<Server>,
        val answers: Map<String, Answer>,
        val versionOf: (Server) -> String?,
        val listsDevices: (Server) -> Boolean,
    )

    private val answers = MutableStateFlow<Map<String, Answer>>(emptyMap())

    /** Null until the database first answers, so "no servers yet" is not mistaken for "none". */
    val servers: StateFlow<List<ServerView>?> = combine(repository.observe(), answers, versions, listsDevices, ::Known)
        .map { (servers, answers, versionOf, listsDevices) ->
            servers.map { server ->
                val status = if (server.pairing == null) ServerStatus.UNPAIRED else answers[server.id]?.status
                ServerView(server, repository.agents(server.id), status, versionOf(server), server.pairing != null && listsDevices(server))
            }
        }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * Asks [id] and records its answer, unless a later refresh of the same server started
     * meanwhile: that one asked more recently, so a slow older answer must not overwrite it.
     */
    suspend fun refresh(id: String): ServerStatus = refresh(id, forget = false)

    /** [id] was just paired (again): its last answer says nothing any more, so ask it afresh. */
    suspend fun paired(id: String): ServerStatus = refresh(id, forget = true)

    /** The person asked to test the connection: show it as being checked, then what it answers. */
    suspend fun recheck(id: String): ServerStatus = refresh(id, forget = true)

    /** A status learnt without asking, e.g. from the live event stream: newer than any refresh out. */
    fun observed(id: String, status: ServerStatus) = answers.update { all ->
        all + (id to Answer((all[id]?.round ?: 0) + 1, status))
    }

    private suspend fun refresh(id: String, forget: Boolean): ServerStatus {
        val round = answers.updateAndGet { all ->
            val last = all[id]
            all + (id to Answer((last?.round ?: 0) + 1, if (forget) null else last?.status))
        }.getValue(id).round
        val status = try {
            refreshServer(id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // Removed while it was being asked: there was nowhere to keep what it answered.
            if (repository.get(id) != null) throw failure
            ServerStatus.UNPAIRED
        }
        answers.update { all -> if (all[id]?.round == round) all + (id to Answer(round, status)) else all }
        return status
    }

    /** Asks every server at once; returns when all have answered. */
    suspend fun refreshAll() = coroutineScope {
        repository.all().forEach { server -> launch { refresh(server.id) } }
    }
}
