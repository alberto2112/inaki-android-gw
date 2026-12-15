package dev.inaki.app.ui.sessions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.api.Message
import dev.inaki.core.ephemeral.Ephemeral
import dev.inaki.core.servers.CachedSession
import dev.inaki.core.servers.PendingUnread
import dev.inaki.core.servers.ServerResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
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
    /** Read states being sent right now, by (server, session): the state asked for. */
    val marking: Map<Pair<String, String>, Boolean> = emptyMap(),
    /** One tab per server (server-tabs S2); empty when the list is not split in tabs. */
    val tabs: List<ServerTab> = emptyList(),
    /** The server of the tab on screen, the one asked for while it is still loaded. */
    val selectedServer: String? = null,
    /** The search field and the filters are unfolded (S3, S4). */
    val searching: Boolean = false,
    /** Rows carry their server's avatar: only with the tabs switch off, where servers mix. */
    val serverAvatars: Boolean = true,
    /** Servers are not in tabs: the list splits in two tabs by kind (chat-list-cards S3). */
    val byKind: Boolean = true,
    /** The kind tab on screen when [byKind]. */
    val kind: SessionKind = SessionKind.PERSISTENT,
    /** Unread messages of every persistent session, the inbox included (chat-list-cards S4). */
    val persistentUnread: Int = 0,
    /** Unread messages of the ephemerals (chat-list-cards S4). */
    val ephemeralUnread: Int = 0,
    /** The inbox group is folded to its header (chat-list-cards S3). */
    val inboxFolded: Boolean = false,
    /**
     * The server the library icon opens (media-library S5): the selected tab's, else the last one
     * the library was used on, else the first paired one; null while no server is paired.
     */
    val libraryServer: String? = null,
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
    pendingUnreads: Flow<List<PendingUnread>> = flowOf(emptyList()),
    serversInTabs: Flow<Boolean> = flowOf(false),
    serverOrder: Flow<List<String>> = flowOf(emptyList()),
    private val saveServerOrder: suspend (List<String>) -> Unit = {},
    lastMessagePreview: Flow<Boolean> = flowOf(false),
    lastMessages: Flow<Map<Pair<String, String>, Message>> = flowOf(emptyMap()),
    lastEphemeralMessages: Flow<Map<Pair<String, String>, Message>> = flowOf(emptyMap()),
    /** The server the library was last used on. */
    libraryServer: Flow<String?> = flowOf(null),
) : ViewModel() {
    private val controls = MutableStateFlow(SessionsUiState())

    /** The last messages to show, or none while the switch is off (chat-list-cards S7). */
    private val previews = combine(lastMessagePreview, lastMessages, lastEphemeralMessages) { on, persistent, ephemeral ->
        if (on) persistent to ephemeral else emptyMap<Pair<String, String>, Message>() to emptyMap()
    }

    private val layout = combine(controls, serversInTabs, serverOrder, previews, libraryServer) { controls, inTabs, order, previews, library ->
        Layout(controls, inTabs, order, previews.first, previews.second, library)
    }

    private data class Layout(
        val controls: SessionsUiState,
        val inTabs: Boolean,
        val order: List<String>,
        val last: Map<Pair<String, String>, Message>,
        val lastEphemeral: Map<Pair<String, String>, Message>,
        val library: String?,
    )

    val state: StateFlow<SessionsUiState> = combine(servers, sessions, ephemerals, layout, pendingUnreads) { servers, sessions, ephemerals, (controls, inTabs, order, last, lastEphemeral, library), pending ->
        val loaded = servers.orEmpty().let { if (inTabs) it.inSavedOrder(order) else it }
        val waiting = pending.associate { (it.serverId to it.sessionId) to it.unread }
        fun SessionRow.withMarks(): SessionRow {
            val key = serverId to sessionId
            val sending = controls.marking[key]
            return copy(wanted = sending ?: waiting[key], sending = sending != null, lastMessage = last[key])
        }
        // A search spans every server, so the tabs step aside while it is open (S3).
        val tabbed = inTabs && loaded.size > 1 && !controls.searching
        val selected = if (!tabbed) null else
            controls.selectedServer?.takeIf { id -> loaded.any { it.server.id == id } } ?: loaded.first().server.id
        val tabs = if (!tabbed) emptyList() else loaded.map { view ->
            val id = view.server.id
            val unread = sessions.any { cached ->
                if (cached.serverId != id) return@any false
                val key = id to cached.session.id
                controls.marking[key] ?: waiting[key] ?: (cached.session.unread > 0)
            }
            val count = sessions.filter { it.serverId == id }.sumOf { it.session.unread }
            ServerTab(id, view.server.alias, view.status, unread, count)
        }
        // Without server tabs the kind tabs do the filter's work (chat-list-cards S3).
        val filter = if (inTabs) controls.filter else SessionFilter.ALL
        val sections = sessionSections(sessions, loaded, filter, controls.query, ephemerals, onlyServer = selected)
        val targets = loaded.filter { it.server.pairing != null && it.agents.isNotEmpty() }
        val paired = loaded.filter { it.server.pairing != null }.map { it.server.id }
        controls.copy(
            libraryServer = (selected ?: library).takeIf { it in paired } ?: paired.firstOrNull(),
            tabs = tabs,
            serverAvatars = !inTabs,
            byKind = !inTabs,
            persistentUnread = sections.inbox.sumOf { it.unread } + sections.persistent.sumOf { it.unread },
            selectedServer = selected,
            sections = sections.copy(
                inbox = sections.inbox.map { it.withMarks() },
                persistent = sections.persistent.map { it.withMarks() },
                ephemeral = sections.ephemeral.map { it.copy(lastMessage = lastEphemeral[it.serverId to it.ephId]) },
            ),
            overall = if (servers == null) OverallStatus.CHECKING else overallStatus(loaded),
            // The sheet starts on its first target: the tab's server when there is one (S2).
            targets = targets.sortedByDescending { it.server.id == selected },
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, SessionsUiState())

    fun setFilter(filter: SessionFilter) = controls.update { it.copy(filter = filter) }

    fun setQuery(query: String) = controls.update { it.copy(query = query) }

    fun selectServer(serverId: String) = controls.update { it.copy(selectedServer = serverId) }

    /** Drops a dragged tab at [toIndex] and saves the whole order, so new servers stay put too. */
    fun moveServer(serverId: String, toIndex: Int) {
        val ids = state.value.tabs.map { it.serverId }
        val from = ids.indexOf(serverId)
        if (from < 0) return
        val moved = ids.toMutableList().apply { add(toIndex.coerceIn(0, lastIndex), removeAt(from)) }
        if (moved == ids) return
        viewModelScope.launch { saveServerOrder(moved) }
    }

    fun selectKind(kind: SessionKind) = controls.update { it.copy(kind = kind) }

    fun toggleInbox() = controls.update { it.copy(inboxFolded = !it.inboxFolded) }

    fun openSearch() = controls.update { it.copy(searching = true) }

    /** Folding the search away forgets what it asked: the list is the plain one again (S3, S4). */
    fun closeSearch() = controls.update { it.copy(searching = false, query = "", filter = SessionFilter.ALL) }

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

    /**
     * The swipe: a session shown unread becomes read, one shown read unread (what is shown,
     * so a mark still waiting for network can be undone). The state sent is the one wanted.
     */
    fun toggleUnread(row: SessionRow) {
        val key = row.serverId to row.sessionId
        if (key in controls.value.marking) return
        val wanted = !row.shownUnread
        controls.update { it.copy(unreadFailed = false, marking = it.marking + (key to wanted)) }
        viewModelScope.launch {
            val failed = try {
                setUnread(row.serverId, row.sessionId, wanted) !is ServerResult.Ok
            } finally {
                controls.update { it.copy(marking = it.marking - key) }
            }
            if (failed) controls.update { it.copy(unreadFailed = true) }
        }
    }

    fun openedHandled() = controls.update { it.copy(opened = null, openedEphemeral = null) }
}
