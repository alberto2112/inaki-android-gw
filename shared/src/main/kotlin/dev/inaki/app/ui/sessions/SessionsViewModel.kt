package dev.inaki.app.ui.sessions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.inaki.app.data.folders.FolderBook
import dev.inaki.app.data.folders.FolderItem
import dev.inaki.app.data.folders.NoFolders
import dev.inaki.app.data.folders.SessionFolderStore
import dev.inaki.app.data.view.SessionGrouping
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.devicetools.AgentKey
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import dev.inaki.core.devicetools.ListenedSession
import dev.inaki.core.devicetools.SmsRenewal

data class SessionsUiState(
    /** The rows filed in no folder; while searching, every row (session-folders S5). */
    val sections: SessionSections = SessionSections(emptyList(), emptyList()),
    /** Every session, whatever the tab, the search and the filter leave out of the list. */
    val all: SessionSections = SessionSections(emptyList(), emptyList()),
    /** The folders of the tab on screen (session-folders S3); none while searching. */
    val folders: List<FolderGroup> = emptyList(),
    /** The folders with nothing unread are left out of the list. */
    val readFoldersHidden: Boolean = false,
    /** Every folder and what is in it, for the menus and the search results. */
    val book: FolderBook = FolderBook(),
    /** The menu or dialog open over the list (session-folders S6). */
    val menu: ListMenu? = null,
    val filter: SessionFilter = SessionFilter.ALL,
    val query: String = "",
    val overall: OverallStatus = OverallStatus.CHECKING,
    /** Paired servers with at least one agent: where a new session can start. */
    val targets: List<ServerView> = emptyList(),
    /** Those agents as the new session sheet shows them, following how the sessions are grouped. */
    val newSession: NewSessionLayout = NewSessionLayout(),
    /** A session is being created: the sheet starts no other meanwhile. */
    val creating: Boolean = false,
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
    /** What the last renewal came to, for the screen to say once. */
    val renewed: Pair<ListenedSession, SmsRenewal>? = null,
    /** Marking a session read or unread was refused by the server. */
    val unreadFailed: Boolean = false,
    /** Read states being sent right now, by (server, session): the state asked for. */
    val marking: Map<Pair<String, String>, Boolean> = emptyMap(),
    /** One tab per server (server-tabs S2); empty when the list is not split by server. */
    val tabs: List<ServerTab> = emptyList(),
    /** The server of the tab on screen, the one asked for while it is still loaded. */
    val selectedServer: String? = null,
    /** One tab per agent; empty when the list is not split by agent. */
    val agentTabs: List<AgentTab> = emptyList(),
    /** The agent of the tab on screen, the one asked for while it is still loaded. */
    val selectedAgent: AgentKey? = null,
    /** Rows name their agent: not inside an agent's own tab, where it would repeat on every one. */
    val showAgent: Boolean = true,
    /** The search field and the filters are unfolded (S3, S4). */
    val searching: Boolean = false,
    /** Rows carry their agent's avatar: everywhere but inside an agent's own tab. */
    val serverAvatars: Boolean = true,
    /** Sessions are not grouped: the list splits in two tabs by kind (chat-list-cards S3). */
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
    grouping: Flow<SessionGrouping> = flowOf(SessionGrouping.NONE),
    serverOrder: Flow<List<String>> = flowOf(emptyList()),
    saveServerOrder: suspend (List<String>) -> Unit = {},
    agentOrder: Flow<List<AgentKey>> = flowOf(emptyList()),
    saveAgentOrder: suspend (List<AgentKey>) -> Unit = {},
    lastMessagePreview: Flow<Boolean> = flowOf(false),
    lastMessages: Flow<Map<Pair<String, String>, Message>> = flowOf(emptyMap()),
    lastEphemeralMessages: Flow<Map<Pair<String, String>, Message>> = flowOf(emptyMap()),
    /** The server the library was last used on. */
    libraryServer: Flow<String?> = flowOf(null),
    /** The folders of the list (folder-sync S1). */
    private val folders: SessionFolderStore = NoFolders,
    /** The sessions that listen to SMS, or did (listen-sms S8). */
    subscriptions: Flow<List<ListenedSession>> = flowOf(emptyList()),
    private val renewSms: suspend (serverId: String, sessionId: String) -> SmsRenewal = { _, _ -> SmsRenewal.NotAllowed },
    readFoldersHidden: Flow<Boolean> = flowOf(false),
    private val saveReadFoldersHidden: suspend (Boolean) -> Unit = {},
) : ViewModel() {
    private val controls = MutableStateFlow(SessionsUiState())

    /** The last messages to show, or none while the switch is off (chat-list-cards S7). */
    private val previews = combine(lastMessagePreview, lastMessages, lastEphemeralMessages) { on, persistent, ephemeral ->
        if (on) persistent to ephemeral else emptyMap<Pair<String, String>, Message>() to emptyMap()
    }

    private val orders = combine(serverOrder, agentOrder, folders.observe(), ::Triple)

    private val extras = combine(libraryServer, subscriptions, readFoldersHidden) { library, sms, readHidden ->
        Triple(library, sms.associateBy { it.subscription.serverId to it.subscription.sessionId }, readHidden)
    }

    private val layout = combine(controls, grouping, orders, previews, extras) { controls, grouping, orders, previews, (library, sms, readHidden) ->
        Layout(controls, grouping, orders.first, orders.second, previews.first, previews.second, library, orders.third, sms, readHidden)
    }

    private data class Layout(
        val controls: SessionsUiState,
        val grouping: SessionGrouping,
        val order: List<String>,
        val agentOrder: List<AgentKey>,
        val last: Map<Pair<String, String>, Message>,
        val lastEphemeral: Map<Pair<String, String>, Message>,
        val library: String?,
        val book: FolderBook,
        val sms: Map<Pair<String, String>, ListenedSession>,
        val readFoldersHidden: Boolean,
    )

    val state: StateFlow<SessionsUiState> = combine(servers, sessions, ephemerals, layout, pendingUnreads) { servers, sessions, ephemerals, (controls, grouping, order, agentOrder, last, lastEphemeral, library, book, sms, readHidden), pending ->
        val inTabs = grouping == SessionGrouping.SERVER
        val loaded = servers.orEmpty().let { if (inTabs) it.inSavedOrder(order) else it }
        val waiting = pending.associate { (it.serverId to it.sessionId) to it.unread }
        fun SessionRow.withMarks(): SessionRow {
            val key = serverId to sessionId
            val sending = controls.marking[key]
            return copy(wanted = sending ?: waiting[key], sending = sending != null, lastMessage = last[key], sms = sms[key])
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
        // By agent: one tab per agent of every server, under the same rules as the server tabs.
        val agents = if (grouping == SessionGrouping.AGENT) agentsInSavedOrder(loaded, agentOrder) else emptyList()
        val agentTabbed = agents.size > 1 && !controls.searching
        val agentKeys = agents.map { (view, agent) -> AgentKey(view.server.id, agent.id) }
        val selectedAgent = if (!agentTabbed) null else controls.selectedAgent?.takeIf { it in agentKeys } ?: agentKeys.first()
        val agentTabs = if (!agentTabbed) emptyList() else agents.map { (view, agent) ->
            val key = AgentKey(view.server.id, agent.id)
            val own = sessions.filter { it.serverId == key.serverId && it.session.agentId == key.agentId }
            val unread = own.any { cached ->
                val mark = key.serverId to cached.session.id
                controls.marking[mark] ?: waiting[mark] ?: (cached.session.unread > 0)
            }
            val shared = agents.count { it.second.name == agent.name } > 1
            AgentTab(key, agent.name, view.server.alias.takeIf { shared }, view.status, unread, own.sumOf { it.session.unread })
        }
        // Without tabs the kind tabs do the filter's work (chat-list-cards S3).
        val filter = if (grouping != SessionGrouping.NONE) controls.filter else SessionFilter.ALL
        val sections = sessionSections(sessions, loaded, filter, controls.query, ephemerals, onlyServer = selected, onlyAgent = selectedAgent)
        fun SessionSections.marked() = copy(
            inbox = inbox.map { it.withMarks() },
            persistent = persistent.map { it.withMarks() },
            ephemeral = ephemeral.map { it.copy(lastMessage = lastEphemeral[it.serverId to it.ephId]) },
        )
        val marked = sections.marked()
        val whole = selected == null && selectedAgent == null && filter == SessionFilter.ALL && controls.query.isBlank()
        val all = if (whole) marked else sessionSections(sessions, loaded, SessionFilter.ALL, "", ephemerals).marked()
        val byKind = grouping == SessionGrouping.NONE
        val split = tabbed || agentTabbed
        // Only sessions that still exist count: one the server dropped may still be on file.
        val known = loaded.map { it.server.id }.toSet()
        val totals = (
            sessions.filter { it.serverId in known && !it.session.isInbox }.map { FolderItem(it.serverId, it.session.id) } +
                ephemerals.filter { it.serverId in known }.map { FolderItem(it.serverId, it.ephId, ephemeral = true) }
            ).mapNotNull { book.folderOf(it)?.id }.groupingBy { it }.eachCount()
        val groups = if (controls.searching) emptyList() else {
            val onTab = when {
                !byKind -> marked
                controls.kind == SessionKind.PERSISTENT -> marked.copy(ephemeral = emptyList())
                else -> marked.copy(persistent = emptyList())
            }
            onTab.folderGroups(book, totals, empties = !split && !(byKind && controls.kind == SessionKind.EPHEMERAL))
        }
        // The tab's server first: the server tab's, or the agent tab's agent's (S2).
        val tabServer = selected ?: selectedAgent?.serverId
        val targets = loaded.filter { it.server.pairing != null && it.agents.isNotEmpty() }
            // The sheet starts on its first target: the tab's server when there is one (S2).
            .sortedByDescending { it.server.id == tabServer }
        val paired = loaded.filter { it.server.pairing != null }.map { it.server.id }
        controls.copy(
            libraryServer = (tabServer ?: library).takeIf { it in paired } ?: paired.firstOrNull(),
            tabs = tabs,
            agentTabs = agentTabs,
            selectedAgent = selectedAgent,
            showAgent = !agentTabbed,
            // Inside an agent's tab every row is that agent's: its avatar would only repeat.
            serverAvatars = !agentTabbed,
            byKind = byKind,
            persistentUnread = sections.inbox.sumOf { it.unread } + sections.persistent.sumOf { it.unread },
            selectedServer = selected,
            sections = if (controls.searching) marked else marked.unfiled(book),
            all = all,
            folders = groups,
            readFoldersHidden = readHidden,
            book = book,
            overall = if (servers == null) OverallStatus.CHECKING else overallStatus(loaded),
            targets = targets,
            newSession = newSessionLayout(targets, grouping, agentOrder, selectedAgent),
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, SessionsUiState())

    fun setFilter(filter: SessionFilter) = controls.update { it.copy(filter = filter) }

    fun setQuery(query: String) = controls.update { it.copy(query = query) }

    fun selectServer(serverId: String) = controls.update { it.copy(selectedServer = serverId) }

    /** Drops a dragged tab at [toIndex] and saves the whole order, so new servers stay put too. */
    fun moveServer(serverId: String, toIndex: Int) = serverMoves.move(serverId, toIndex)

    fun selectAgent(agent: AgentKey) = controls.update { it.copy(selectedAgent = agent) }

    /** Drops a dragged agent tab at [toIndex] and saves the whole order, so new agents stay put too. */
    fun moveAgent(agent: AgentKey, toIndex: Int) = agentMoves.move(agent, toIndex)

    private val serverMoves = Moves(saveServerOrder) { state -> state.tabs.map { it.serverId } }
    private val agentMoves = Moves(saveAgentOrder) { state -> state.agentTabs.map { it.key } }

    /** Moves the tabs [shown], and saves their order. */
    private inner class Moves<K>(private val save: suspend (List<K>) -> Unit, private val shown: (SessionsUiState) -> List<K>) {
        /** The last order given, until [state] has it: the person already sees it, and moves the next tab from it. */
        private var saving: List<K>? = null

        fun move(id: K, toIndex: Int) {
            val kept = shown(state.value)
            val order = saving?.takeIf { it.toSet() == kept.toSet() } ?: kept
            val from = order.indexOf(id)
            if (from < 0) return
            val moved = order.toMutableList().apply { add(toIndex.coerceIn(0, lastIndex), removeAt(from)) }
            if (moved == order) return
            saving = moved
            viewModelScope.launch {
                try {
                    save(moved)
                    // Tabs that came or went meanwhile leave nothing to wait for.
                    state.map(shown).first { it == moved || it.toSet() != moved.toSet() || saving !== moved }
                } finally {
                    if (saving === moved) saving = null
                }
            }
        }
    }

    fun selectKind(kind: SessionKind) = controls.update { it.copy(kind = kind) }

    fun toggleInbox() = controls.update { it.copy(inboxFolded = !it.inboxFolded) }

    fun openMenu(menu: ListMenu) = controls.update { it.copy(menu = menu) }

    fun closeMenu() = controls.update { it.copy(menu = null) }

    fun toggleFolder(group: FolderGroup) {
        viewModelScope.launch { folders.setFolded(group.id, !group.folded) }
    }

    /** Leaves the folders with nothing unread out of the list, or brings them back. */
    fun toggleReadFolders() {
        val hide = !state.value.readFoldersHidden
        viewModelScope.launch { saveReadFoldersHidden(hide) }
    }

    /** Files a session in a folder, or in none with null. */
    fun moveTo(item: FolderItem, folderId: Long?) = closingMenu { folders.move(item, folderId) }

    fun createFolder(name: String, first: FolderItem) = closingMenu { folders.create(name.trim(), first) }

    fun renameFolder(folderId: Long, name: String) = closingMenu { folders.rename(folderId, name.trim()) }

    /** Up one place among the folders on screen: those with nothing in this tab do not count. */
    fun moveFolderUp(folderId: Long) {
        val above = state.value.folderAbove(folderId)
        closingMenu { above?.let { folders.moveAbove(folderId, it.id) } }
    }

    /** The folder goes, its sessions go back to the list. */
    fun deleteFolder(folderId: Long) = closingMenu { folders.delete(folderId) }

    private fun closingMenu(change: suspend () -> Unit) {
        closeMenu()
        viewModelScope.launch { change() }
    }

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
        if (controls.value.creating) return
        controls.update { it.copy(createFailed = false, creating = true) }
        viewModelScope.launch {
            when (val result = createSession(serverId, agentId)) {
                is ServerResult.Ok -> controls.update { it.copy(opened = result.value, creating = false) }
                is ServerResult.Err -> controls.update { it.copy(createFailed = true, creating = false) }
            }
        }
    }

    /** S9: an ephemeral starts on this device; the server hears of it with its first turn. */
    fun createEphemeral(serverId: String, agentId: String) {
        if (controls.value.creating) return
        controls.update { it.copy(createFailed = false, creating = true) }
        viewModelScope.launch {
            val created = newEphemeral(serverId, agentId)
            controls.update { it.copy(openedEphemeral = created, creating = false) }
        }
    }

    fun askRename(row: SessionRow) = controls.update { it.copy(renaming = row, renameBusy = false, renameFailed = false) }

    /** Listens again for its original duration, from now (listen-sms S9). */
    fun renew(session: ListenedSession) = closingMenu {
        val result = renewSms(session.subscription.serverId, session.subscription.sessionId)
        controls.update { it.copy(renewed = session to result) }
    }

    fun renewalShown() = controls.update { it.copy(renewed = null) }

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
