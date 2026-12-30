package dev.inaki.desktop.sessions

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.sessions.EphemeralRow
import dev.inaki.app.ui.sessions.ListEntry
import dev.inaki.app.ui.sessions.NewSessionChoice
import dev.inaki.app.ui.sessions.OverallStatus
import dev.inaki.app.ui.sessions.SessionKind
import dev.inaki.app.ui.sessions.SessionRow
import dev.inaki.app.ui.sessions.SessionsUiState
import dev.inaki.app.ui.sessions.SessionsViewModel
import dev.inaki.app.ui.sessions.byDate
import dev.inaki.app.ui.sessions.folderAbove
import dev.inaki.app.ui.sessions.folderItem
import dev.inaki.app.ui.sessions.listKey
import dev.inaki.app.ui.sessions.previewLine
import dev.inaki.app.ui.sessions.rowDetail
import dev.inaki.app.ui.sessions.shortTime
import dev.inaki.app.notifications.AttachmentKind
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.servers.ServerStatus
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.desktop.ActionButton
import dev.inaki.desktop.Unsent
import dev.inaki.desktop.agents.Avatar
import dev.inaki.desktop.chat.MaskIcon
import dev.inaki.desktop.chat.ServersIcon
import dev.inaki.desktop.chat.SettingsIcon
import dev.inaki.desktop.library.LibraryIcon
import dev.inaki.desktop.notices.label
import dev.inaki.desktop.resources.*
import dev.inaki.desktop.servers.color
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** How a session is told apart: its server and its id there. */
internal val SessionRow.key get() = serverId to sessionId
internal val EphemeralRow.key get() = serverId to ephId
internal val ListEntry.key
    get() = when (this) {
        is ListEntry.Persistent -> row.key
        is ListEntry.Temporary -> row.key
    }

internal val ListEntry.agent
    get() = when (this) {
        is ListEntry.Persistent -> AgentKey(row.serverId, row.agentId)
        is ListEntry.Temporary -> AgentKey(row.serverId, row.agentId)
    }

internal val ListEntry.agentName
    get() = when (this) {
        is ListEntry.Persistent -> row.agentName
        is ListEntry.Temporary -> row.agentName
    }

internal val ListEntry.title
    get() = when (this) {
        is ListEntry.Persistent -> row.title
        is ListEntry.Temporary -> row.title
    }

internal val ListEntry.folderItem
    get() = when (this) {
        is ListEntry.Persistent -> row.folderItem
        is ListEntry.Temporary -> row.folderItem
    }

/** One of the sessions, though the list leaves it out; null when there is no such one. */
internal fun SessionsUiState.entry(key: Pair<String, String>?): ListEntry? = all.byDate().firstOrNull { it.key == key }

internal fun SessionsUiState.row(key: Pair<String, String>?): SessionRow? = (entry(key) as? ListEntry.Persistent)?.row

internal fun SessionsUiState.isInbox(row: SessionRow) = all.inbox.any { it.key == row.key }

/** With the sessions in two lists by their kind, whether the other one is on screen. A search looks in both. */
private val SessionsUiState.onlyEphemerals get() = byKind && !searching && kind == SessionKind.EPHEMERAL

/** What goes before everything else. */
internal val SessionsUiState.pinned: List<ListEntry>
    get() = if (onlyEphemerals) emptyList() else sections.inbox.map { ListEntry.Persistent(it, inbox = true) }

/** What the list shows out of the folders, the newest first. */
internal val SessionsUiState.loose: List<ListEntry>
    get() = when {
        searching || !byKind -> sections
        kind == SessionKind.PERSISTENT -> sections.copy(ephemeral = emptyList())
        else -> sections.copy(persistent = emptyList())
    }.copy(inbox = emptyList()).byDate()

@Composable
internal fun SessionRow.name(inbox: Boolean): String =
    title?.takeIf { it.isNotBlank() } ?: stringResource(if (inbox) Res.string.inbox_title else Res.string.session_untitled)

@Composable
internal fun EphemeralRow.name(): String = title?.takeIf { it.isNotBlank() } ?: stringResource(Res.string.ephemeral_untitled)

@Composable
internal fun ListEntry.name(): String = when (this) {
    is ListEntry.Persistent -> row.name(inbox)
    is ListEntry.Temporary -> row.name()
}

internal fun SessionRow.toggleLabel(): StringResource =
    if (shownUnread) Res.string.session_mark_read else Res.string.session_mark_unread

/** Which line of the list [key] is, counting the ones that are not sessions; null when it shows none. */
private fun SessionsUiState.placeOf(key: Pair<String, String>?): Int? {
    val lines = buildList {
        addAll(pinned.map { it.key })
        folders.forEach { group ->
            add(null)
            if (!group.folded) addAll(group.entries.map { it.key })
        }
        val loose = loose
        if (folders.isNotEmpty() && loose.isNotEmpty()) add(null)
        addAll(loose.map { it.key })
    }
    return if (key == null) null else lines.indexOf(key).takeIf { it >= 0 }
}

/** Scrolls what is needed for a line to be whole, at the edge it comes from. */
private suspend fun LazyListState.bringIntoView(index: Int) {
    // A list just made has nothing laid out yet.
    val lines = snapshotFlow { layoutInfo.visibleItemsInfo }.first { it.isNotEmpty() }
    val here = lines.firstOrNull { it.index == index }
    // Lines on the way may not be as tall as the last one seen: it is about right, and never past it.
    val room = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding - (here ?: lines.last()).size
    when {
        index < lines.first().index || here != null && here.offset < 0 -> animateScrollToItem(index)
        here == null || here.offset > room -> animateScrollToItem(index, -room.coerceAtLeast(0))
    }
}

/** The inbox first, then the folders, then the other sessions by their last change, whatever their server. */
@Composable
internal fun SessionList(
    state: SessionsUiState,
    servers: List<ServerView>,
    unsent: Map<Pair<String, String>, Unsent>,
    chosen: Pair<String, String>?,
    actions: SessionsViewModel,
    onChoose: (Pair<String, String>) -> Unit,
    onToggleUnread: (SessionRow) -> Unit,
    /** Deletes a session, or closes an ephemeral. */
    onDelete: (Pair<String, String>) -> Unit,
    onServers: () -> Unit,
    onLibrary: () -> Unit,
    onSettings: () -> Unit,
    commands: SessionCommands,
    modifier: Modifier = Modifier,
) {
    val search = remember { FocusRequester() }
    LaunchedEffect(commands.asked) {
        if (commands.asked != SessionCommands.Ask.SEARCH) return@LaunchedEffect
        search.requestFocus()
        commands.asked = null
    }
    Column(modifier.fillMaxHeight()) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(8.dp).background(state.overall.color(), CircleShape))
                Text(stringResource(state.overall.label()), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                ActionButton(LibraryIcon, stringResource(Res.string.library_title), enabled = state.libraryServer != null, onLibrary)
                ActionButton(SettingsIcon, stringResource(Res.string.settings_title), onClick = onSettings)
                ActionButton(ServersIcon, stringResource(Res.string.servers_title), onClick = onServers)
            }
            // With some server connected the light is green: the ones that are not have to be told.
            val away = servers.filter { it.status == ServerStatus.OFFLINE }.map { it.server.alias }
            if (state.overall == OverallStatus.CONNECTED && away.isNotEmpty()) {
                Told(stringResource(Res.string.sessions_offline, away.joinToString()))
            }
            unsent.values.fold(Unsent(), Unsent::plus).text()?.let { Told(it) }
            NewSession(state, commands, onCreate = actions::create)
            OutlinedTextField(
                value = state.query,
                onValueChange = {
                    // A search looks in every folder, so they step aside while there is one.
                    if (it.isEmpty()) actions.closeSearch() else {
                        actions.openSearch()
                        actions.setQuery(it)
                    }
                },
                modifier = Modifier.fillMaxWidth().focusRequester(search),
                label = { Text(stringResource(Res.string.sessions_search)) },
                singleLine = true,
            )
            if (state.byKind && !state.searching) Kinds(state, actions::selectKind)
            Tabs(state.tabs.map { Tab(it.serverId, it.alias, it.unread, it.count) }, state.selectedServer, actions::selectServer, actions::moveServer)
            Tabs(state.agentTabs.map { Tab(it.key, it.label, it.unread, it.count) }, state.selectedAgent, actions::selectAgent, actions::moveAgent) { tab ->
                Avatar(tab.id, tab.name, 20.dp)
            }
        }
        val pinned = state.pinned
        val loose = state.loose
        if (pinned.isEmpty() && loose.isEmpty() && state.folders.isEmpty()) {
            // While the servers are being asked there may be sessions on their way: nothing is said yet.
            if (state.query.isNotBlank()) Hint(Res.string.sessions_empty_search)
            else if (state.onlyEphemerals) Hint(Res.string.ephemeral_empty)
            else if (state.overall != OverallStatus.CHECKING) Hint(Res.string.sessions_empty)
        }
        val list = rememberLazyListState()
        // Chosen with a key it may be further than what is seen; with the mouse it is under it.
        LaunchedEffect(commands.reached) {
            state.placeOf(commands.reached ?: return@LaunchedEffect)?.let { list.bringIntoView(it) }
            commands.reached = null
        }
        LazyColumn(Modifier.weight(1f), list, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            fun sessions(entries: List<ListEntry>, inThread: Boolean = false) = items(entries, key = { it.listKey }) { entry ->
                val folder = if (state.searching) state.book.folderOf(entry.folderItem)?.name else null
                ContextMenuArea(items = entry.menu(state, actions, onToggleUnread, onDelete)) {
                    Box(if (inThread) Modifier.inThread() else Modifier) {
                        SessionItem(entry, state.showAgent, folder, unsent[entry.key], chosen = entry.key == chosen, onClick = { onChoose(entry.key) })
                    }
                }
            }
            sessions(pinned)
            state.folders.forEach { group ->
                item(key = "folder/${group.id}") {
                    val waiting = group.entries.mapNotNull { unsent[it.key] }.fold(Unsent(), Unsent::plus)
                    FolderItem(group, first = state.folderAbove(group.id) == null, waiting, actions)
                }
                if (!group.folded) sessions(group.entries, inThread = true)
            }
            if (state.folders.isNotEmpty() && loose.isNotEmpty()) item(key = "conversations") { ConversationsLine() }
            sessions(loose)
        }
    }
}

/** What the right button offers on it. */
@Composable
private fun ListEntry.menu(
    state: SessionsUiState,
    actions: SessionsViewModel,
    onToggleUnread: (SessionRow) -> Unit,
    onDelete: (Pair<String, String>) -> Unit,
): () -> List<ContextMenuItem> {
    val row = (this as? ListEntry.Persistent)?.row
    val inbox = this is ListEntry.Persistent && inbox
    val toggle = row?.let { stringResource(it.toggleLabel()) }.orEmpty()
    val rename = stringResource(Res.string.session_rename)
    val move = stringResource(Res.string.folder_move)
    val delete = stringResource(if (row == null) Res.string.ephemeral_close else Res.string.chat_delete)
    return {
        listOfNotNull(
            row?.let { ContextMenuItem(toggle) { onToggleUnread(it) } },
            row?.takeUnless { inbox }?.let { ContextMenuItem(rename) { actions.askRename(it) } },
            if (inbox) null else ContextMenuItem(move) { actions.askFolder(this, state) },
            ContextMenuItem(delete) { onDelete(key) },
        )
    }
}

/** The two lists the sessions are in while they are not grouped. */
@Composable
private fun Kinds(state: SessionsUiState, onSelect: (SessionKind) -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    SessionKind.entries.forEach { kind ->
        val name = if (kind == SessionKind.PERSISTENT) Res.string.filter_persistent else Res.string.filter_ephemeral
        FilterChip(state.kind == kind, onClick = { onSelect(kind) }, label = { Text(stringResource(name)) })
    }
}

/** One of the lists the sessions are in while they are grouped by their server or their agent. */
private class Tab<K>(val id: K, val name: String, val unread: Boolean, val count: Int)

/** The [tabs] there are, if any, in the person's order: the right button moves them. */
@Composable
private fun <K> Tabs(tabs: List<Tab<K>>, chosen: K?, onSelect: (K) -> Unit, onMove: (K, Int) -> Unit, icon: (@Composable (Tab<K>) -> Unit)? = null) {
    if (tabs.isEmpty()) return
    val left = stringResource(Res.string.tab_move_left)
    val right = stringResource(Res.string.tab_move_right)
    val scroll = rememberScrollState()
    Column {
        Row(Modifier.fillMaxWidth().testTag("tabs").horizontalScroll(scroll), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tabs.forEachIndexed { i, tab -> key(tab.id) {
                val sight = remember { BringIntoViewRequester() }
                // Chosen from elsewhere, or moved, it may be out of sight.
                if (tab.id == chosen) LaunchedEffect(i) { sight.bringIntoView() }
                val moves = {
                    listOfNotNull(
                        if (i > 0) ContextMenuItem(left) { onMove(tab.id, i - 1) } else null,
                        if (i < tabs.lastIndex) ContextMenuItem(right) { onMove(tab.id, i + 1) } else null,
                    )
                }
                ContextMenuArea(moves) {
                    FilterChip(
                        tab.id == chosen,
                        onClick = { onSelect(tab.id) },
                        modifier = Modifier.widthIn(max = TAB_MOST).bringIntoViewRequester(sight),
                        label = { Text(tab.name, fontWeight = if (tab.unread) FontWeight.Bold else null, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = icon?.let { { it(tab) } },
                        trailingIcon = if (tab.count > 0) ({ Count(tab.count) }) else null,
                    )
                }
            } }
        }
        // A mouse without a sideways wheel moves them with this, which also says that there are more.
        if (scroll.maxValue in 1..<Int.MAX_VALUE) HorizontalScrollbar(rememberScrollbarAdapter(scroll), Modifier.fillMaxWidth().padding(top = 2.dp))
    }
}

/** A longer name is cut: it is not to take the place of the others. */
private val TAB_MOST = 220.dp

@Composable
private fun Count(unread: Int) = Badge(containerColor = MaterialTheme.colorScheme.primary) { Text(if (unread > 99) "99+" else "$unread") }

@Composable
private fun SessionItem(
    entry: ListEntry,
    /** Whether its agent is to be seen: not where all of them are of the same one. */
    agentShown: Boolean,
    /** The folder it is in, when it has to be said. */
    folder: String?,
    unsent: Unsent?,
    chosen: Boolean,
    onClick: () -> Unit,
) {
    val row = (entry as? ListEntry.Persistent)?.row
    val weight = if (row?.shownUnread == true) FontWeight.Bold else FontWeight.Normal
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (chosen) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .selectable(chosen, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (agentShown) Avatar(entry.agent, entry.agentName, 36.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (row == null) Icon(MaskIcon, contentDescription = stringResource(Res.string.filter_ephemeral), Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Text(entry.name(), Modifier.weight(1f), fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(entry.time(), style = MaterialTheme.typography.labelSmall, color = muted)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    listOfNotNull(folder?.let { stringResource(Res.string.folder_in, it) }, entry.detail(showAgent = agentShown)).joinToString(" · "),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                when {
                    row == null -> Unit
                    row.confirming -> CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    row.unread > 0 -> Count(row.unread)
                }
            }
            unsent?.Notice()
        }
    }
}

private fun ListEntry.time() = when (this) {
    is ListEntry.Persistent -> shortTime(row.updatedAt)
    is ListEntry.Temporary -> shortTime(row.updatedAt)
}

/** Its last message, when it is to be shown, or who answers it and where. */
@Composable
private fun ListEntry.detail(showAgent: Boolean): String {
    val working = (this as? ListEntry.Persistent)?.row?.working == true
    val last = when (this) {
        is ListEntry.Persistent -> row.lastMessage
        is ListEntry.Temporary -> row.lastMessage
    }
    if (last != null && !working) {
        val kinds = AttachmentKind.entries.associateWith { stringResource(it.label()) }
        return previewLine(last, agentName, stringResource(Res.string.preview_you), kinds::getValue)
    }
    return when (this) {
        is ListEntry.Persistent -> rowDetail(row.agentName, row.serverAlias, if (working) stringResource(Res.string.session_working) else null, showAgent)
        is ListEntry.Temporary -> stringResource(Res.string.ephemeral_row_detail, rowDetail(row.agentName, row.serverAlias, working = null, showAgent))
    }
}

/** What did not reach a server; the refused ones first, as they need the person. Null with nothing to say. */
@Composable
private fun Unsent.text(): String? = listOfNotNull(
    if (refused > 0) pluralStringResource(Res.plurals.unsent_refused, refused, refused) else null,
    if (waiting > 0) pluralStringResource(Res.plurals.unsent_waiting, waiting, waiting) else null,
).joinToString(" · ").ifEmpty { null }

/** Said under a session, or under the folded folder that hides it. */
@Composable
internal fun Unsent.Notice() {
    text()?.let { Told(it, if (refused > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
}

@Composable
private fun Told(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)

/** Starts a session, or an ephemeral, with an agent. */
internal fun SessionsViewModel.create(with: NewSessionChoice, ephemeral: Boolean) =
    if (ephemeral) createEphemeral(with.key.serverId, with.key.agentId) else create(with.key.serverId, with.key.agentId)

/** Starts a session or an ephemeral: at once with the only agent there is, or with the one chosen from a menu. */
@Composable
private fun NewSession(state: SessionsUiState, commands: SessionCommands, onCreate: (NewSessionChoice, ephemeral: Boolean) -> Unit) {
    val choices = state.newSession.choices
    val can = choices.isNotEmpty() && !state.creating
    // Which of both is being started.
    var ephemeral by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    fun choose(isEphemeral: Boolean) {
        ephemeral = isEphemeral
        choosing = true
    }
    fun start(isEphemeral: Boolean) = choices.singleOrNull()?.let { onCreate(it, isEphemeral) } ?: choose(isEphemeral)
    LaunchedEffect(commands.asked) {
        when (commands.asked) {
            SessionCommands.Ask.NEW -> choose(isEphemeral = false)
            SessionCommands.Ask.NEW_EPHEMERAL -> choose(isEphemeral = true)
            else -> return@LaunchedEffect
        }
        commands.asked = null
    }
    Box {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { start(isEphemeral = false) }, Modifier.weight(1f), enabled = can) { Text(stringResource(Res.string.new_session)) }
            OutlinedIconButton(onClick = { start(isEphemeral = true) }, enabled = can) { Icon(MaskIcon, contentDescription = stringResource(Res.string.new_ephemeral)) }
        }
        DropdownMenu(choosing, onDismissRequest = { choosing = false }) {
            choices.forEach { choice ->
                DropdownMenuItem(
                    text = { Text(listOfNotNull(choice.name, choice.serverAlias).joinToString(" · ")) },
                    onClick = {
                        choosing = false
                        onCreate(choice, ephemeral)
                    },
                )
            }
        }
    }
}

private fun OverallStatus.label(): StringResource = when (this) {
    OverallStatus.CONNECTED -> Res.string.status_connected
    OverallStatus.CHECKING -> Res.string.status_checking
    OverallStatus.OFFLINE -> Res.string.status_offline
    OverallStatus.ATTENTION -> Res.string.status_attention
    OverallStatus.UNPAIRED -> Res.string.status_unpaired
}

/** The color of a server in that state. */
private fun OverallStatus.color(): Color = when (this) {
    OverallStatus.CONNECTED -> ServerStatus.ONLINE
    OverallStatus.CHECKING -> null
    OverallStatus.OFFLINE -> ServerStatus.OFFLINE
    OverallStatus.ATTENTION -> ServerStatus.REVOKED
    OverallStatus.UNPAIRED -> ServerStatus.UNPAIRED
}.color()
