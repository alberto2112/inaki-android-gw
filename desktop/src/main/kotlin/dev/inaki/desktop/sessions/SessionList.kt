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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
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
import dev.inaki.desktop.resources.*
import dev.inaki.desktop.servers.color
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
    onServers: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxHeight()) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(8.dp).background(state.overall.color(), CircleShape))
                Text(stringResource(state.overall.label()), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                TextButton(onClick = onServers) { Text(stringResource(Res.string.servers_title)) }
            }
            // With some server connected the light is green: the ones that are not have to be told.
            val away = servers.filter { it.status == ServerStatus.OFFLINE }.map { it.server.alias }
            if (state.overall == OverallStatus.CONNECTED && away.isNotEmpty()) {
                Told(stringResource(Res.string.sessions_offline, away.joinToString()))
            }
            unsent.values.fold(Unsent(), Unsent::plus).text()?.let { Told(it) }
            NewSession(state, onCreate = actions::create)
            OutlinedTextField(
                value = state.query,
                onValueChange = {
                    // A search looks in every folder, so they step aside while there is one.
                    if (it.isEmpty()) actions.closeSearch() else {
                        actions.openSearch()
                        actions.setQuery(it)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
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
        val drag = rememberSessionDrag(list, state)
        DragScroll(drag, list)
        Box(Modifier.weight(1f).clipToBounds().dragsSessions(drag) { row, target -> actions.moveTo(row.folderItem, target.folderId) }) {
            LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                fun sessions(rows: List<SessionRow>, inThread: Boolean = false) = items(rows, key = { it.itemKey }) { row ->
                    val inbox = state.isInbox(row)
                    val toggle = stringResource(row.toggleLabel())
                    val rename = stringResource(Res.string.session_rename)
                    val move = stringResource(Res.string.folder_move)
                    val folder = if (state.searching) state.book.folderOf(row.folderItem)?.name else null
                    ContextMenuArea(
                        items = {
                            listOfNotNull(
                                ContextMenuItem(toggle) { onToggleUnread(row) },
                                if (inbox) null else ContextMenuItem(rename) { actions.askRename(row) },
                                if (inbox) null else ContextMenuItem(move) { actions.askFolder(row, state) },
                            )
                        },
                    ) {
                        Box((if (inThread) Modifier.inThread() else Modifier).alpha(if (drag.row?.key == row.key) 0.4f else 1f)) {
                            SessionItem(row, inbox, folder, unsent[row.key], chosen = row.key == chosen, onClick = { onChoose(row) })
                        }
                    }
                }
                sessions(state.sections.inbox)
                state.folders.forEach { group ->
                    item(key = folderKey(group.id)) {
                        val waiting = group.rows.mapNotNull { unsent[it.key] }.fold(Unsent(), Unsent::plus)
                        FolderItem(group, first = state.folderAbove(group.id) == null, waiting, target = drag.target == Target(group.id), actions)
                    }
                    if (!group.folded) sessions(group.rows, inThread = true)
                }
                // With every session in a folder it only shows to take one out.
                if (state.folders.isNotEmpty() && (state.sections.persistent.isNotEmpty() || drag.filed)) {
                    item(key = ConversationsKey) { ConversationsLine(target = drag.target == Target(null)) }
                }
                sessions(state.sections.persistent)
            }
            Dragged(drag)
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
private fun NewSession(state: SessionsUiState, onCreate: (serverId: String, agentId: String) -> Unit) {
    val choices = state.newSession.choices
    var choosing by remember { mutableStateOf(false) }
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
