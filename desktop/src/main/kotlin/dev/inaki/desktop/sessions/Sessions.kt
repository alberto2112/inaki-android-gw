package dev.inaki.desktop.sessions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import dev.inaki.app.ui.chat.ChatViewModel
import dev.inaki.app.ui.chat.EphemeralChatViewModel
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.app.ui.sessions.ListEntry
import dev.inaki.app.ui.sessions.SessionKind
import dev.inaki.app.ui.sessions.SessionRow
import dev.inaki.app.ui.sessions.SessionsUiState
import dev.inaki.app.ui.sessions.SessionsViewModel
import dev.inaki.app.ui.sessions.rowDetail
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.desktop.ActionButton
import dev.inaki.desktop.DragEdge
import dev.inaki.desktop.EDGE
import dev.inaki.desktop.Unsent
import dev.inaki.desktop.agents.Avatar
import dev.inaki.desktop.artifacts.PanelWidth
import dev.inaki.desktop.audio.Audio
import dev.inaki.desktop.audio.AudioMenu
import dev.inaki.desktop.audio.ListeningStrip
import dev.inaki.desktop.audio.listeningMinutes
import dev.inaki.desktop.chat.Chat
import dev.inaki.desktop.chat.Connection
import dev.inaki.desktop.chat.DeleteIcon
import dev.inaki.desktop.chat.EditIcon
import dev.inaki.desktop.chat.EphemeralChat
import dev.inaki.desktop.chat.InstructionsIcon
import dev.inaki.desktop.chat.Picking
import dev.inaki.desktop.chat.ReadIcon
import dev.inaki.desktop.chat.UnreadIcon
import dev.inaki.desktop.library.LibraryCommands
import dev.inaki.desktop.library.LibraryIcon
import dev.inaki.desktop.rememberViewModel
import dev.inaki.desktop.resources.*
import dev.inaki.desktop.voice.VoiceNote
import kotlinx.coroutines.flow.first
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
    ephemeral: (session: Pair<String, String>) -> EphemeralChatViewModel,
    audio: Audio,
    picking: (session: Pair<String, String>) -> Picking,
    voice: (session: Pair<String, String>) -> VoiceNote,
    panel: PanelWidth,
    width: ListWidth,
    chosen: Pair<String, String>?,
    onChoose: (Pair<String, String>?) -> Unit,
    /** What was asked to show last, until [onGone] says it was. */
    goTo: GoTo?,
    onGone: () -> Unit,
    onServers: () -> Unit,
    onReconnect: () -> Unit,
    commands: SessionCommands,
    library: LibraryCommands,
    onSettings: () -> Unit,
    onAgent: (AgentKey) -> Unit,
    onInstructions: (session: Pair<String, String>) -> Unit,
) {
    val state by viewModel.state.collectAsState()
    // It may be asked for before the list has it, as with a notification clicked while the app starts:
    // it is waited for, unless the person goes to another one.
    var sought by remember { mutableStateOf<Pair<String, String>?>(null) }
    LaunchedEffect(goTo) { goTo?.let { sought = it.session } }
    LaunchedEffect(sought, chosen) {
        sought?.takeIf { it == chosen }?.let { viewModel.reveal(it) }
        sought = null
    }
    val notices = remember { SnackbarHostState() }

    LaunchedEffect(state.opened) {
        state.opened?.let {
            onChoose(it.serverId to it.session.id)
            viewModel.selectKind(SessionKind.PERSISTENT)
            viewModel.selectTabOf(AgentKey(it.serverId, it.session.agentId))
            viewModel.openedHandled()
        }
    }
    LaunchedEffect(state.openedEphemeral) {
        state.openedEphemeral?.let {
            onChoose(it.serverId to it.ephId)
            viewModel.selectKind(SessionKind.EPHEMERAL)
            viewModel.selectTabOf(AgentKey(it.serverId, it.agentId))
            viewModel.openedHandled()
        }
    }
    Notice(state.createFailed, Res.string.new_session_failed, notices)
    Notice(state.renameFailed, Res.string.rename_failed, notices)
    Notice(state.unreadFailed, Res.string.unread_failed, notices)

    // Asked from the list: it opens, so what is about to be deleted is in sight.
    var deleting by remember { mutableStateOf<Pair<String, String>?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val room = maxWidth
        val taken = width.within(room)
        Row(Modifier.fillMaxSize()) {
            SessionList(
                state = state,
                servers = servers,
                unsent = unsent,
                chosen = chosen,
                actions = viewModel,
                onChoose = { onChoose(it) },
                onToggleUnread = commands::toggleUnread,
                onDelete = {
                    onChoose(it)
                    deleting = it
                },
                onServers = onServers,
                onLibrary = library.open,
                onSettings = onSettings,
                commands = commands,
                modifier = Modifier.width(taken),
            )
            VerticalDivider()
            // The list may leave it out: it is still open.
            val shown = state.entry(chosen)
            Box(Modifier.weight(1f)) {
                val connection = servers.firstOrNull { it.server.id == chosen?.first }?.let { Connection(it.server.alias, it.status) }
                // Another session starts from nothing: its own draft, its own place in the list.
                if (shown == null) Hint(Res.string.session_choose) else key(shown.key) {
                    val asked = goTo?.takeIf { it.session == shown.key }
                    val toDelete = deleting == shown.key
                    LaunchedEffect(deleting) { deleting = null }
                    when (shown) {
                        is ListEntry.Persistent -> OpenSession(shown, state, viewModel, chat, audio, picking(shown.key), voice(shown.key), panel, connection, asked, onGone, toDelete, onDeleted = { onChoose(null) }, onServers, onReconnect, commands, library, onAgent, onInstructions)
                        is ListEntry.Temporary -> OpenEphemeral(shown, state, viewModel, ephemeral(shown.key), picking(shown.key), voice(shown.key), connection, asked, onGone, toDelete, onClosed = { onChoose(null) }, onServers, onReconnect, commands, onAgent)
                    }
                }
            }
        }
        // Over the line and a little of both sides, which keep their room.
        DragEdge({ width.drag(it, room) }, Modifier.offset(x = taken - EDGE / 2).testTag("list edge"), onDone = { width.keep(room) })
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

/** Shows a session in the list as soon as it is there, whatever the list is narrowed to. */
private suspend fun SessionsViewModel.reveal(session: Pair<String, String>) {
    val now = state.first { it.entry(session) != null }
    if ((now.pinned + now.folders.flatMap { it.entries } + now.loose).any { it.key == session }) return
    closeSearch()
    now.entry(session)?.let {
        selectKind(if (it is ListEntry.Temporary) SessionKind.EPHEMERAL else SessionKind.PERSISTENT)
        selectTabOf(it.agent)
    }
}

/** Whichever tabs there are, the one with what [agent] has. */
private fun SessionsViewModel.selectTabOf(agent: AgentKey) {
    selectServer(agent.serverId)
    selectAgent(agent)
}

/** The conversation of a session, asking whether to delete it when it is [toDelete]. */
@Composable
private fun OpenSession(
    shown: ListEntry.Persistent,
    state: SessionsUiState,
    viewModel: SessionsViewModel,
    chat: (serverId: String, sessionId: String, title: String?, message: Long?) -> ChatViewModel,
    audio: Audio,
    picking: Picking,
    voice: VoiceNote,
    panel: PanelWidth,
    connection: Connection?,
    asked: GoTo?,
    onGone: () -> Unit,
    toDelete: Boolean,
    onDeleted: () -> Unit,
    onServers: () -> Unit,
    onReconnect: () -> Unit,
    commands: SessionCommands,
    library: LibraryCommands,
    onAgent: (AgentKey) -> Unit,
    onInstructions: (session: Pair<String, String>) -> Unit,
) {
    val row = shown.row
    // The one a new conversation opened on needs nothing else.
    val first = remember { asked }
    val conversation = rememberViewModel(row.key) { chat(row.serverId, row.sessionId, row.title, first?.message) }
    OnScreen(commands, shown, conversation, conversation::askDelete) { conversation.state.value.delete != null }
    LaunchedEffect(toDelete) { if (toDelete) conversation.askDelete() }
    LaunchedEffect(asked) {
        if (asked == null) return@LaunchedEffect
        if (asked !== first) asked.message?.let(conversation::focusOn)
        onGone()
    }
    val scope = rememberCoroutineScope()
    ChosenSession(
        shown, viewModel, audio, commands::toggleUnread,
        onAgent = { onAgent(shown.agent) },
        onFiles = { library.openOf(row.key) },
        onInstructions = { onInstructions(row.key) },
        onMove = { viewModel.askFolder(shown, state) },
        onDelete = conversation::askDelete,
    ) {
        Chat(
            conversation, row.name(shown.inbox), row.agentName, connection, picking, voice, row.key, panel,
            onSent = { scope.launch { audio.listening.reopen(row.serverId, row.sessionId, at = System.currentTimeMillis()) } },
            onDeleted, onServers, onReconnect, onCovered = { commands.covered = it },
        )
    }
}

/** The conversation of an ephemeral, asking whether to close it when it is [toClose]. */
@Composable
private fun OpenEphemeral(
    shown: ListEntry.Temporary,
    state: SessionsUiState,
    viewModel: SessionsViewModel,
    conversation: EphemeralChatViewModel,
    picking: Picking,
    voice: VoiceNote,
    connection: Connection?,
    asked: GoTo?,
    onGone: () -> Unit,
    toClose: Boolean,
    onClosed: () -> Unit,
    onServers: () -> Unit,
    onReconnect: () -> Unit,
    commands: SessionCommands,
    onAgent: (AgentKey) -> Unit,
) {
    val row = shown.row
    OnScreen(commands, shown, conversation, conversation::askClose) { conversation.state.value.confirmClose }
    LaunchedEffect(toClose) { if (toClose) conversation.askClose() }
    LaunchedEffect(asked) { if (asked != null) onGone() }
    Column(Modifier.fillMaxSize()) {
        Header(shown, rowDetail(row.agentName, row.serverAlias, stringResource(Res.string.ephemeral_kind), showAgent = true), onAgent = { onAgent(shown.agent) }) {
            ActionButton(FolderIcon, stringResource(Res.string.folder_move)) { viewModel.askFolder(shown, state) }
            OutlinedButton(onClick = conversation::askClose) { Text(stringResource(Res.string.ephemeral_close)) }
        }
        HorizontalDivider()
        EphemeralChat(conversation, row.agentName, connection, picking, voice, onClosed, onServers, onReconnect)
    }
}

/** Tells the menu of the app what is on the right while it is. */
@Composable
private fun OnScreen(commands: SessionCommands, entry: ListEntry, conversation: ViewModel, askDelete: () -> Unit, asking: () -> Boolean) {
    DisposableEffect(entry, conversation) {
        val open = SessionCommands.Open(entry, askDelete, asking)
        commands.onScreen = open
        onDispose { if (commands.onScreen === open) commands.onScreen = null }
    }
}

/** What is open, with what can be done with it. */
@Composable
private fun Header(entry: ListEntry, detail: String, onAgent: () -> Unit, actions: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    val agent = stringResource(Res.string.agent_open, entry.agentName)
    Avatar(entry.agent, entry.agentName, 40.dp, Modifier.clip(CircleShape).clickable(onClickLabel = agent, role = Role.Button, onClick = onAgent).semantics { contentDescription = agent })
    Column(Modifier.weight(1f)) {
        Text(entry.name(), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            detail,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    actions()
}

/** Its name, who answers it, and what can be done with it, over its [conversation]. */
@Composable
private fun ChosenSession(
    shown: ListEntry.Persistent,
    viewModel: SessionsViewModel,
    audio: Audio,
    onToggleUnread: (SessionRow) -> Unit,
    onAgent: () -> Unit,
    onFiles: () -> Unit,
    onInstructions: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    conversation: @Composable () -> Unit,
) {
    val row = shown.row
    val minutes by listeningMinutes(audio.listening, row.key)
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        Header(shown, rowDetail(row.agentName, row.serverAlias, working = null, showAgent = true), onAgent) {
            AudioMenu(audio, row.key, listening = minutes != null)
            ActionButton(LibraryIcon, stringResource(Res.string.library_chat_title), onClick = onFiles)
            ActionButton(InstructionsIcon, stringResource(Res.string.instructions_title), onClick = onInstructions)
            ActionButton(if (row.shownUnread) ReadIcon else UnreadIcon, stringResource(row.toggleLabel()), enabled = !row.sending) { onToggleUnread(row) }
            if (!shown.inbox) {
                ActionButton(EditIcon, stringResource(Res.string.session_rename)) { viewModel.askRename(row) }
                ActionButton(FolderIcon, stringResource(Res.string.folder_move), onClick = onMove)
            }
            ActionButton(DeleteIcon, stringResource(Res.string.chat_delete), onClick = onDelete)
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
