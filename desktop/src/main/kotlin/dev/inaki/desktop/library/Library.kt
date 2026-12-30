package dev.inaki.desktop.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.library.LibraryChat
import dev.inaki.app.ui.library.LibraryProblem
import dev.inaki.app.ui.library.LibraryState
import dev.inaki.app.ui.library.LibraryViewModel
import dev.inaki.core.api.Attachment
import dev.inaki.core.api.FileKind
import dev.inaki.core.api.FileOrigin
import dev.inaki.core.api.FilesOrder
import dev.inaki.core.api.LibraryFile
import dev.inaki.core.artifacts.ArtifactResult
import dev.inaki.core.artifacts.isArtifact
import dev.inaki.desktop.artifacts.ArtifactPanel
import dev.inaki.desktop.artifacts.BesideChat
import dev.inaki.desktop.artifacts.PanelWidth
import dev.inaki.desktop.artifacts.artifactPort
import dev.inaki.desktop.chat.CheckIcon
import dev.inaki.desktop.chat.DownIcon
import dev.inaki.desktop.chat.FileActions
import dev.inaki.desktop.chat.PictureViewer
import dev.inaki.desktop.chat.PreviousIcon
import dev.inaki.desktop.chat.SoundActions
import dev.inaki.desktop.chat.isPicture
import dev.inaki.desktop.files.LocalSystemFiles
import dev.inaki.desktop.resources.*
import java.io.IOException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * The files of a server by day, or those of one of its sessions: to look for them, see them, hear
 * them, open them, keep them and go to the message they came with.
 */
@Composable
internal fun Library(
    library: OpenLibrary,
    /** The server on screen answers. */
    online: (server: String) -> Boolean,
    panel: PanelWidth,
    unpack: suspend (server: String, file: Attachment, LibraryViewModel) -> ArtifactResult?,
    commands: LibraryCommands,
    /** Something is over everything, and what is behind is not to be changed. */
    onCovered: (Boolean) -> Unit,
    onBack: () -> Unit,
    onGoTo: (server: String, LibraryFile) -> Unit,
) {
    val viewModel = library.viewModel
    val state by viewModel.state.collectAsState()
    val system = LocalSystemFiles.current
    val scope = rememberCoroutineScope()
    val notices = remember { SnackbarHostState() }
    var looking by remember { mutableStateOf<String?>(null) }
    var artifact by remember(state.serverId) { mutableStateOf<LibraryFile?>(null) }
    var picking by remember { mutableStateOf(false) }

    val byId = remember(state.files) { state.files.associateBy { it.fileId } }
    val pictures = remember(state.files) { state.files.map { it.toAttachment() }.filter { it.isPicture } }
    // Gone with its session, or with a filter: there is nothing to look at.
    val shown = pictures.firstOrNull { it.fileId == looking }

    val files = FileActions(
        online = online(state.serverId),
        opening = state.opening,
        image = viewModel::original,
        onLook = { looking = it.fileId },
        onOpen = { file -> if (file.isArtifact) artifact = byId[file.fileId] else viewModel.openAttachment(file) },
        onSave = { file ->
            scope.launch {
                try {
                    system.askWhereToSave(file.name)?.let { viewModel.saveAttachment(file, it.path) }
                } catch (_: IOException) {
                    viewModel.notSaved(file)
                }
            }
        },
        sound = SoundActions(
            state.playing,
            onToggle = { file -> byId[file.fileId]?.let(viewModel::toggleAudio) },
            onToggleVoice = {},
            viewModel::playbackProgress,
            viewModel::seekPlayback,
        ),
    )
    val goTo = { file: LibraryFile -> onGoTo(state.serverId, file) }

    LaunchedEffect(state.openRequest) {
        val request = state.openRequest ?: return@LaunchedEffect
        viewModel.openHandled(noApp = !system.open(request.file))
    }
    Problems(state, viewModel, notices)
    val covered = shown != null || picking
    DisposableEffect(covered) {
        onCovered(covered)
        onDispose { onCovered(false) }
    }

    BesideChat(
        panel,
        beside = artifact?.let { open ->
            {
                ArtifactPanel(
                    open.toAttachment(),
                    version = null,
                    // The address it has beside its conversation: what it saved is there.
                    port = artifactPort("${state.serverId}/${open.sessionId}/${open.name}"),
                    open = { unpack(state.serverId, it, viewModel) },
                    online = files.online,
                    onLatest = {},
                    onClose = { artifact = null },
                )
            }
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            Header(state, viewModel, commands, onBack)
            Filters(state, viewModel, onChat = { picking = true })
            HorizontalDivider(Modifier.padding(top = 8.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.loaded && state.files.isEmpty() -> Nothing(state, viewModel::clearFilters)
                    state.loaded -> Timeline(state, viewModel, library.place(state.serverId to state.list.query), files, goTo)
                    state.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    else -> Message(stringResource(Res.string.library_load_failed)) {
                        OutlinedButton(onClick = viewModel::retry) { Text(stringResource(Res.string.chat_retry)) }
                    }
                }
                SnackbarHost(notices, Modifier.align(Alignment.BottomCenter))
            }
        }
    }

    if (shown != null) {
        // The ones after the last that is loaded.
        LaunchedEffect(shown.fileId, pictures.size) { if (pictures.takeLast(NEAR_END).any { it.fileId == shown.fileId }) viewModel.loadMore() }
        PictureViewer(
            shown, pictures, files, notices,
            onShow = { looking = it.fileId },
            onClose = { looking = null },
            about = byId[shown.fileId]?.let { origin(it, state) },
            onGoTo = byId[shown.fileId]?.takeIf { it.messageId != null }?.let { file -> { goTo(file) } },
        )
    }
    if (picking) {
        ChatPicker(
            state.chats,
            state.chat,
            onPick = {
                picking = false
                viewModel.setChat(it)
            },
            onDismiss = { picking = false },
        )
    }
}

/** What went wrong and what was saved. That there is nothing to show is told in its place. */
@Composable
private fun Problems(state: LibraryState, viewModel: LibraryViewModel, notices: SnackbarHostState) {
    val problem = state.problem
    val text = when (problem) {
        null -> ""
        LibraryProblem.LoadFailed -> stringResource(Res.string.library_load_failed)
        LibraryProblem.PlaybackFailed -> stringResource(Res.string.audio_failed)
        is LibraryProblem.OpenFailed -> stringResource(Res.string.file_unavailable, problem.name)
        is LibraryProblem.NoAppToOpen -> stringResource(Res.string.file_no_app, problem.name)
        is LibraryProblem.FileSaved -> stringResource(Res.string.file_saved, problem.name)
        is LibraryProblem.SaveFailed -> stringResource(Res.string.file_not_saved, problem.name)
    }
    val retry = stringResource(Res.string.chat_retry)
    LaunchedEffect(problem, text) {
        if (problem == null || text.isEmpty()) return@LaunchedEffect
        val again = problem == LibraryProblem.LoadFailed
        if (again && !viewModel.state.value.loaded) return@LaunchedEffect viewModel.problemShown()
        val answer = notices.showSnackbar(text, actionLabel = retry.takeIf { again })
        if (answer == SnackbarResult.ActionPerformed) viewModel.retry() else viewModel.problemShown()
    }
}

@Composable
private fun Header(state: LibraryState, viewModel: LibraryViewModel, commands: LibraryCommands, onBack: () -> Unit) {
    val search = remember { FocusRequester() }
    LaunchedEffect(commands.searching) {
        if (!commands.searching) return@LaunchedEffect
        search.requestFocus()
        commands.searching = false
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 24.dp, top = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IconButton(onClick = onBack) { Icon(PreviousIcon, contentDescription = stringResource(Res.string.library_back)) }
        Column(Modifier.weight(1f)) {
            val locked = state.lockedSession
            Text(
                stringResource(if (locked == null) Res.string.library_title else Res.string.library_chat_title),
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (locked != null) Below(state.chats.firstOrNull { it.sessionId == locked }?.shownName().orEmpty())
            else if (state.servers.size > 1) ServerSwitch(state, viewModel::selectServer)
            else Below(state.serverAlias.orEmpty())
        }
        TextButton(onClick = viewModel::toggleOrder) {
            Text(stringResource(if (state.order == FilesOrder.NEWEST) Res.string.library_sort_newest else Res.string.library_sort_oldest))
        }
        OutlinedTextField(
            value = state.search,
            onValueChange = viewModel::setSearch,
            modifier = Modifier.widthIn(max = 260.dp).focusRequester(search),
            label = { Text(stringResource(Res.string.library_search)) },
            singleLine = true,
        )
    }
}

@Composable
private fun Below(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)

/** The server on screen, and the others to change to. */
@Composable
private fun ServerSwitch(state: LibraryState, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = stringResource(Res.string.library_switch_server)) { open = true },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Below(state.serverAlias.orEmpty())
            Icon(DownIcon, contentDescription = null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            state.servers.forEach { server ->
                DropdownMenuItem(
                    text = { Text(server.alias) },
                    trailingIcon = { if (server.id == state.serverId) Icon(CheckIcon, contentDescription = null, Modifier.size(18.dp)) },
                    onClick = {
                        open = false
                        onSelect(server.id)
                    },
                )
            }
        }
    }
}

@Composable
private fun Filters(state: LibraryState, viewModel: LibraryViewModel, onChat: () -> Unit) {
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val kinds = listOf(
            null to Res.string.library_chip_all,
            FileKind.IMAGE to Res.string.library_chip_photos,
            FileKind.VIDEO to Res.string.library_chip_videos,
            FileKind.AUDIO to Res.string.library_chip_audio,
            FileKind.DOCUMENT to Res.string.library_chip_documents,
        )
        kinds.forEach { (kind, name) -> Chip(stringResource(name), state.type == kind) { viewModel.setType(kind) } }
        val origins = listOf(FileOrigin.USER to Res.string.library_chip_mine, FileOrigin.AGENT to Res.string.library_chip_agent)
        origins.forEach { (origin, name) -> Chip(stringResource(name), state.origin == origin) { viewModel.toggleOrigin(origin) } }
        // The files of one conversation are of that one.
        if (state.lockedSession == null) {
            val chat = state.chats.firstOrNull { it.sessionId == state.chat }
            Chip(chat?.shownName() ?: stringResource(Res.string.library_chip_chat), state.chat != null, more = true, onChat)
        }
    }
}

@Composable
private fun Chip(name: String, on: Boolean, more: Boolean = false, onClick: () -> Unit) = FilterChip(
    selected = on,
    onClick = onClick,
    label = { Text(name, Modifier.widthIn(max = 180.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) },
    trailingIcon = if (more) ({ Icon(DownIcon, contentDescription = null, Modifier.size(18.dp)) }) else null,
)

/** Every session of the server, the last one used first, or all of them at once. */
@Composable
private fun ChatPicker(chats: List<LibraryChat>, chosen: String?, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.library_pick_chat)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                item { Option(stringResource(Res.string.library_all_chats), chosen == null) { onPick(null) } }
                items(chats, key = { it.sessionId }) { chat -> Option(chat.shownName(), chat.sessionId == chosen) { onPick(chat.sessionId) } }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) } },
    )
}

@Composable
private fun Option(name: String, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (on) Icon(CheckIcon, contentDescription = null, Modifier.size(18.dp))
    }
}

@Composable
private fun Nothing(state: LibraryState, onClear: () -> Unit) =
    if (state.hasFilters) Message(stringResource(Res.string.library_empty)) { OutlinedButton(onClick = onClear) { Text(stringResource(Res.string.library_clear_filters)) } }
    else Message(stringResource(Res.string.library_no_files)) {}

@Composable
private fun Message(text: String, action: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
        action()
    }
}

/** What the list of sessions calls it. */
@Composable
internal fun LibraryChat.shownName(): String =
    title?.takeIf { it.isNotBlank() } ?: stringResource(if (inbox) Res.string.inbox_title else Res.string.session_untitled)

/** How many before the last ask for more. */
internal const val NEAR_END = 12
