package dev.inaki.app.ui.sessions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.ephemeral.Ephemeral
import dev.inaki.core.servers.CachedSession
import dev.inaki.core.servers.ServerResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SessionsUiState(
    val sections: SessionSections = SessionSections(emptyList(), emptyList()),
    val filter: SessionFilter = SessionFilter.ALL,
    val query: String = "",
    val overall: OverallStatus = OverallStatus.CHECKING,
    /** Paired servers with at least one agent: where a new session can start. */
    val targets: List<ServerView> = emptyList(),
    val refreshing: Boolean = false,
    /** A session just created, for the screen to open once. */
    val opened: CachedSession? = null,
    /** An ephemeral just created, for the screen to open once. */
    val openedEphemeral: Ephemeral? = null,
    val createFailed: Boolean = false,
    /** The session whose rename dialog is open. */
    val renaming: SessionRow? = null,
    val renameBusy: Boolean = false,
    val renameFailed: Boolean = false,
    /** Marking a session read or unread was refused by the server. */
    val unreadFailed: Boolean = false,
    /** Sessions (server, session) whose read state the server has not confirmed yet: shown as working, not as changed. */
    val marking: Set<Pair<String, String>> = emptySet(),
)

/** The sessions screen: every server's cached sessions, filtered and searched. */
class SessionsViewModel(
    servers: Flow<List<ServerView>?>,
    sessions: Flow<List<CachedSession>>,
    private val refreshAll: suspend () -> Unit,
    private val createSession: suspend (serverId: String, agentId: String) -> ServerResult<CachedSession>,
    ephemerals: Flow<List<Ephemeral>>,
    private val newEphemeral: suspend (serverId: String, agentId: String) -> Ephemeral,
    private val renameSession: suspend (serverId: String, sessionId: String, title: String) -> ServerResult<CachedSession>,
    private val setUnread: suspend (serverId: String, sessionId: String, unread: Boolean) -> ServerResult<Unit>,
) : ViewModel() {
    private val controls = MutableStateFlow(SessionsUiState())

    val state: StateFlow<SessionsUiState> = combine(servers, sessions, ephemerals, controls) { servers, sessions, ephemerals, controls ->
        val loaded = servers.orEmpty()
        controls.copy(
            sections = sessionSections(sessions, loaded, controls.filter, controls.query, ephemerals),
            overall = if (servers == null) OverallStatus.CHECKING else overallStatus(loaded),
            targets = loaded.filter { it.server.pairing != null && it.agents.isNotEmpty() },
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, SessionsUiState())

    fun setFilter(filter: SessionFilter) = controls.update { it.copy(filter = filter) }

    fun setQuery(query: String) = controls.update { it.copy(query = query) }

    fun refresh() {
        if (controls.value.refreshing) return
        controls.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            try {
                refreshAll()
            } finally {
                controls.update { it.copy(refreshing = false) }
            }
        }
    }

    fun create(serverId: String, agentId: String) {
        controls.update { it.copy(createFailed = false) }
        viewModelScope.launch {
            when (val result = createSession(serverId, agentId)) {
                is ServerResult.Ok -> controls.update { it.copy(opened = result.value) }
                is ServerResult.Err -> controls.update { it.copy(createFailed = true) }
            }
        }
    }

    /** S9: an ephemeral starts on this device; the server hears of it with its first turn. */
    fun createEphemeral(serverId: String, agentId: String) {
        viewModelScope.launch {
            val created = newEphemeral(serverId, agentId)
            controls.update { it.copy(openedEphemeral = created) }
        }
    }

    fun askRename(row: SessionRow) = controls.update { it.copy(renaming = row, renameBusy = false, renameFailed = false) }

    fun dismissRename() = controls.update { it.copy(renaming = null, renameBusy = false) }

    fun confirmRename(title: String) {
        val row = controls.value.renaming ?: return
        if (controls.value.renameBusy) return
        controls.update { it.copy(renameBusy = true) }
        viewModelScope.launch {
            val failed = renameSession(row.serverId, row.sessionId, title) !is ServerResult.Ok
            controls.update { it.copy(renaming = null, renameBusy = false, renameFailed = failed) }
        }
    }

    /** The swipe: an unread session becomes read, a read one unread. The state sent is the one wanted, not a toggle. */
    fun toggleUnread(row: SessionRow) {
        val key = row.serverId to row.sessionId
        if (key in controls.value.marking) return
        controls.update { it.copy(unreadFailed = false, marking = it.marking + key) }
        viewModelScope.launch {
            val failed = try {
                setUnread(row.serverId, row.sessionId, row.unread == 0) !is ServerResult.Ok
            } finally {
                controls.update { it.copy(marking = it.marking - key) }
            }
            if (failed) controls.update { it.copy(unreadFailed = true) }
        }
    }

    fun openedHandled() = controls.update { it.copy(opened = null, openedEphemeral = null) }
}
