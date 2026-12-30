package dev.inaki.desktop.sessions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.chat.ChatViewModel
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.app.ui.sessions.SessionRow
import dev.inaki.app.ui.sessions.SessionsViewModel
import dev.inaki.app.ui.sessions.rowDetail
import dev.inaki.desktop.Unsent
import dev.inaki.desktop.artifacts.PanelWidth
import dev.inaki.desktop.audio.Audio
import dev.inaki.desktop.audio.AudioMenu
import dev.inaki.desktop.audio.ListeningStrip
import dev.inaki.desktop.audio.listeningMinutes
import dev.inaki.desktop.chat.Chat
import dev.inaki.desktop.chat.Connection
import dev.inaki.desktop.chat.DeleteIcon
import dev.inaki.desktop.chat.Picking
import dev.inaki.desktop.library.LibraryCommands
import dev.inaki.desktop.library.LibraryIcon
import dev.inaki.desktop.rememberViewModel
import dev.inaki.desktop.resources.*
import dev.inaki.desktop.voice.VoiceNote
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** A conversation to show, on one of its messages when it is known. */
internal class GoTo(val session: Pair<String, String>, val message: Long?)

/** The sessions of every server on the left, the [chosen] one (its server and its id) on the right. */
@Composable
internal fun Sessions(
    viewModel: SessionsViewModel,
    servers: List<ServerView>,
    unsent: Map<Pair<String, String>, Unsent>,
    chat: (serverId: String, sessionId: String, title: String?, message: Long?) -> ChatViewModel,
    audio: Audio,
    picking: (session: Pair<String, String>) -> Picking,
    voice: (session: Pair<String, String>) -> VoiceNote,
    panel: PanelWidth,
    chosen: Pair<String, String>?,
    onChoose: (Pair<String, String>?) -> Unit,
    /** What was asked to show last, until [onGone] says it was. */
    goTo: GoTo?,
    onGone: () -> Unit,
    onServers: () -> Unit,
    onReconnect: () -> Unit,
    commands: SessionCommands,
    library: LibraryCommands,
) {
    val state by viewModel.state.collectAsState()
    // A search would hide it.
    LaunchedEffect(goTo) { if (goTo != null && state.row(goTo.session) == null) viewModel.closeSearch() }
    val notices = remember { SnackbarHostState() }

    LaunchedEffect(state.opened) {
        state.opened?.let {
            onChoose(it.serverId to it.session.id)
            viewModel.openedHandled()
        }
    }
    Notice(state.createFailed, Res.string.new_session_failed, notices)
    Notice(state.renameFailed, Res.string.rename_failed, notices)
    Notice(state.unreadFailed, Res.string.unread_failed, notices)

    // Asked from the list: it opens, so what is about to be deleted is in sight.
    var deleting by remember { mutableStateOf<Pair<String, String>?>(null) }
    Box(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize()) {
            SessionList(
                state = state,
                servers = servers,
                unsent = unsent,
                chosen = chosen,
                actions = viewModel,
                onChoose = { onChoose(it.key) },
                onToggleUnread = commands::toggleUnread,
                onDelete = {
                    onChoose(it.key)
                    deleting = it.key
                },
                onServers = onServers,
                onLibrary = library.open,
                commands = commands,
                modifier = Modifier.width(LIST_WIDTH),
            )
            VerticalDivider()
            // The search narrows the list, not what is open on the right.
            var last by remember { mutableStateOf<SessionRow?>(null) }
            val shown = state.row(chosen) ?: last?.takeIf { it.key == chosen && state.query.isNotBlank() }
            LaunchedEffect(shown) { last = shown }
            Box(Modifier.weight(1f)) {
                if (shown == null) Hint(Res.string.session_choose) else {
                    val asked = goTo?.takeIf { it.session == shown.key }
                    // The one a new conversation opened on needs nothing else.
                    val first = remember(shown.key) { asked }
                    val conversation = rememberViewModel(shown.key) { chat(shown.serverId, shown.sessionId, shown.title, first?.message) }
                    DisposableEffect(shown, conversation) {
                        val open = SessionCommands.Open(shown, conversation)
                        commands.onScreen = open
                        onDispose { if (commands.onScreen === open) commands.onScreen = null }
                    }
                    LaunchedEffect(asked) {
                        if (asked == null) return@LaunchedEffect
                        if (asked !== first) asked.message?.let(conversation::focusOn)
                        onGone()
                    }
                    LaunchedEffect(deleting, conversation) {
                        if (deleting == shown.key) conversation.askDelete()
                        deleting = null
                    }
                    val scope = rememberCoroutineScope()
                    val inbox = state.isInbox(shown)
                    ChosenSession(shown, inbox, viewModel, audio, commands::toggleUnread, onFiles = { library.openOf(shown.key) }, onMove = { viewModel.askFolder(shown, state) }, onDelete = conversation::askDelete) {
                        // Another session starts from nothing: its own draft, its own place in the list.
                        key(shown.key) {
                            val connection = servers.firstOrNull { it.server.id == shown.serverId }?.let { Connection(it.server.alias, it.status) }
                            Chat(
                                conversation, shown.name(inbox), shown.agentName, connection, picking(shown.key), voice(shown.key), shown.key, panel,
                                onSent = { scope.launch { audio.listening.reopen(shown.serverId, shown.sessionId, at = System.currentTimeMillis()) } },
                                onDeleted = { onChoose(null) }, onServers, onReconnect, onCovered = { commands.covered = it },
                            )
                        }
                    }
                }
            }
        }
        SnackbarHost(notices, Modifier.align(Alignment.BottomCenter))
    }
    state.renaming?.let { row ->
        NameDialog(
            title = stringResource(Res.string.rename_title),
            label = stringResource(Res.string.rename_label),
            confirm = stringResource(Res.string.form_save),
            current = row.title,
            onConfirm = viewModel::confirmRename,
            onDismiss = viewModel::dismissRename,
            busy = state.renameBusy,
        )
    }
    FolderDialogs(state, viewModel)
}

/** Its name, who answers it, and what can be done with it, over its [conversation]. */
@Composable
private fun ChosenSession(
    row: SessionRow,
    inbox: Boolean,
    viewModel: SessionsViewModel,
    audio: Audio,
    onToggleUnread: (SessionRow) -> Unit,
    onFiles: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    conversation: @Composable () -> Unit,
) {
    val minutes by listeningMinutes(audio.listening, row.key)
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(row.name(inbox), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    rowDetail(row.agentName, row.serverAlias, working = null, showAgent = true),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            AudioMenu(audio, row.key, listening = minutes != null)
            IconButton(onClick = onFiles) { Icon(LibraryIcon, contentDescription = stringResource(Res.string.library_chat_title)) }
            TextButton(onClick = { onToggleUnread(row) }, enabled = !row.sending) { Text(stringResource(row.toggleLabel())) }
            if (!inbox) {
                TextButton(onClick = { viewModel.askRename(row) }) { Text(stringResource(Res.string.session_rename)) }
                IconButton(onClick = onMove) { Icon(FolderIcon, contentDescription = stringResource(Res.string.folder_move)) }
            }
            IconButton(onClick = onDelete) { Icon(DeleteIcon, contentDescription = stringResource(Res.string.chat_delete)) }
        }
        HorizontalDivider()
        minutes?.let { ListeningStrip(it, onTurnOff = { scope.launch { audio.listening.turnOff(row.serverId, row.sessionId) } }) }
        conversation()
    }
}

@Composable
internal fun Hint(text: StringResource) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(text), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Notice(failed: Boolean, text: StringResource, notices: SnackbarHostState) {
    val message = stringResource(text)
    LaunchedEffect(failed) { if (failed) notices.showSnackbar(message) }
}

private val LIST_WIDTH = 340.dp
