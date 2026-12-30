package dev.inaki.desktop.sessions

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.sessions.OverallStatus
import dev.inaki.app.ui.sessions.SessionRow
import dev.inaki.app.ui.sessions.SessionsUiState
import dev.inaki.app.ui.sessions.SessionsViewModel
import dev.inaki.app.ui.sessions.folderAbove
import dev.inaki.app.ui.sessions.folderItem
import dev.inaki.app.ui.sessions.rowDetail
import dev.inaki.app.ui.sessions.shortTime
import dev.inaki.core.servers.ServerStatus
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.desktop.Unsent
import dev.inaki.desktop.library.LibraryIcon
import dev.inaki.desktop.resources.*
import dev.inaki.desktop.servers.color
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** How a session is told apart: its server and its id there. */
internal val SessionRow.key get() = serverId to sessionId

internal fun SessionsUiState.row(key: Pair<String, String>?): SessionRow? =
    (sections.inbox + folders.flatMap { it.rows } + sections.persistent).firstOrNull { it.key == key }

internal fun SessionsUiState.isInbox(row: SessionRow) = sections.inbox.any { it.key == row.key }

@Composable
internal fun SessionRow.name(inbox: Boolean): String =
    title?.takeIf { it.isNotBlank() } ?: stringResource(if (inbox) Res.string.inbox_title else Res.string.session_untitled)

internal fun SessionRow.toggleLabel(): StringResource =
    if (shownUnread) Res.string.session_mark_read else Res.string.session_mark_unread

/** Which line of the list [key] is, counting the ones that are not sessions; null when it shows none. */
private fun SessionsUiState.placeOf(key: Pair<String, String>?): Int? {
    val lines = buildList {
        addAll(sections.inbox.map { it.key })
        folders.forEach { group ->
            add(null)
            if (!group.folded) addAll(group.rows.map { it.key })
        }
        if (folders.isNotEmpty() && sections.persistent.isNotEmpty()) add(null)
        addAll(sections.persistent.map { it.key })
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
    onChoose: (SessionRow) -> Unit,
    onToggleUnread: (SessionRow) -> Unit,
    onDelete: (SessionRow) -> Unit,
    onServers: () -> Unit,
    onLibrary: () -> Unit,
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
                Text(stringResource(state.overall.label()), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                IconButton(onClick = onLibrary, enabled = state.libraryServer != null) { Icon(LibraryIcon, contentDescription = stringResource(Res.string.library_title)) }
                TextButton(onClick = onServers) { Text(stringResource(Res.string.servers_title)) }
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
        }
        if (state.sections.inbox.isEmpty() && state.sections.persistent.isEmpty() && state.folders.isEmpty()) {
            // While the servers are being asked there may be sessions on their way: nothing is said yet.
            if (state.query.isNotBlank()) Hint(Res.string.sessions_empty_search)
            else if (state.overall != OverallStatus.CHECKING) Hint(Res.string.sessions_empty)
        }
        val list = rememberLazyListState()
        // Chosen with a key it may be further than what is seen; with the mouse it is under it.
        LaunchedEffect(commands.reached) {
            state.placeOf(commands.reached ?: return@LaunchedEffect)?.let { list.bringIntoView(it) }
            commands.reached = null
        }
        LazyColumn(Modifier.weight(1f), list, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            fun sessions(rows: List<SessionRow>, inThread: Boolean = false) = items(rows, key = { "${it.serverId}/${it.sessionId}" }) { row ->
                val inbox = state.isInbox(row)
                val toggle = stringResource(row.toggleLabel())
                val rename = stringResource(Res.string.session_rename)
                val move = stringResource(Res.string.folder_move)
                val delete = stringResource(Res.string.chat_delete)
                val folder = if (state.searching) state.book.folderOf(row.folderItem)?.name else null
                ContextMenuArea(
                    items = {
                        listOfNotNull(
                            ContextMenuItem(toggle) { onToggleUnread(row) },
                            if (inbox) null else ContextMenuItem(rename) { actions.askRename(row) },
                            if (inbox) null else ContextMenuItem(move) { actions.askFolder(row, state) },
                            ContextMenuItem(delete) { onDelete(row) },
                        )
                    },
                ) {
                    Box(if (inThread) Modifier.inThread() else Modifier) {
                        SessionItem(row, inbox, folder, unsent[row.key], chosen = row.key == chosen, onClick = { onChoose(row) })
                    }
                }
            }
            sessions(state.sections.inbox)
            state.folders.forEach { group ->
                item(key = "folder/${group.id}") {
                    val waiting = group.rows.mapNotNull { unsent[it.key] }.fold(Unsent(), Unsent::plus)
                    FolderItem(group, first = state.folderAbove(group.id) == null, waiting, actions)
                }
                if (!group.folded) sessions(group.rows, inThread = true)
            }
            if (state.folders.isNotEmpty() && state.sections.persistent.isNotEmpty()) item(key = "conversations") { ConversationsLine() }
            sessions(state.sections.persistent)
        }
    }
}

@Composable
private fun SessionItem(
    row: SessionRow,
    inbox: Boolean,
    /** The folder it is in, when it has to be said. */
    folder: String?,
    unsent: Unsent?,
    chosen: Boolean,
    onClick: () -> Unit,
) {
    val weight = if (row.shownUnread) FontWeight.Bold else FontWeight.Normal
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (chosen) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .selectable(chosen, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(row.name(inbox), Modifier.weight(1f), fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(shortTime(row.updatedAt), style = MaterialTheme.typography.labelSmall, color = muted)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val working = if (row.working) stringResource(Res.string.session_working) else null
            Text(
                listOfNotNull(folder?.let { stringResource(Res.string.folder_in, it) }, rowDetail(row.agentName, row.serverAlias, working, showAgent = true)).joinToString(" · "),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            when {
                row.confirming -> CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                row.unread > 0 -> Badge(containerColor = MaterialTheme.colorScheme.primary) { Text(if (row.unread > 99) "99+" else "${row.unread}") }
            }
        }
        unsent?.Notice()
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

/** Starts a session: at once with the only agent there is, or with the one chosen from a menu. */
@Composable
private fun NewSession(state: SessionsUiState, commands: SessionCommands, onCreate: (serverId: String, agentId: String) -> Unit) {
    val choices = state.newSession.choices
    var choosing by remember { mutableStateOf(false) }
    LaunchedEffect(commands.asked) {
        if (commands.asked != SessionCommands.Ask.NEW) return@LaunchedEffect
        choosing = true
        commands.asked = null
    }
    Box {
        Button(
            onClick = { choices.singleOrNull()?.let { onCreate(it.key.serverId, it.key.agentId) } ?: run { choosing = true } },
            modifier = Modifier.fillMaxWidth(),
            enabled = choices.isNotEmpty() && !state.creating,
        ) { Text(stringResource(Res.string.new_session)) }
        DropdownMenu(choosing, onDismissRequest = { choosing = false }) {
            choices.forEach { choice ->
                DropdownMenuItem(
                    text = { Text(listOfNotNull(choice.name, choice.serverAlias).joinToString(" · ")) },
                    onClick = {
                        choosing = false
                        onCreate(choice.key.serverId, choice.key.agentId)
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
