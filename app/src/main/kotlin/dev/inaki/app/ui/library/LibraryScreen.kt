package dev.inaki.app.ui.library

import android.content.Intent
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import dev.inaki.app.R
import dev.inaki.app.ui.player.MiniPlayerStrip
import dev.inaki.app.ui.chat.AttachmentActions
import dev.inaki.app.ui.chat.AudioBubble
import dev.inaki.app.ui.chat.AudioControls
import dev.inaki.app.ui.chat.FileIcon
import dev.inaki.app.ui.chat.ImageViewer
import dev.inaki.app.ui.chat.ViewerOrigin
import dev.inaki.app.ui.chat.typeLabel
import dev.inaki.app.ui.chat.MediaImageLoader
import dev.inaki.app.ui.chat.MicIcon
import dev.inaki.app.ui.chat.PauseIcon
import dev.inaki.app.ui.chat.formatDuration
import dev.inaki.app.ui.chat.shareIntent
import dev.inaki.app.ui.chat.viewIntent
import dev.inaki.app.ui.common.DismissibleSnackbarHost
import dev.inaki.app.ui.common.ServerIcon
import dev.inaki.app.ui.common.showTimed
import dev.inaki.core.api.Attachment
import dev.inaki.core.api.FileKind
import dev.inaki.core.api.FilesOrder
import dev.inaki.core.api.FileOrigin
import dev.inaki.core.api.LibraryFile
import dev.inaki.core.library.DayBucket
import dev.inaki.core.library.groupByDay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/**
 * The media library (media-library S5-S7): a server's files grouped by day with filter chips, or,
 * with [LibraryState.lockedSession], one chat's files with that chat locked in as a chip.
 * [lockedTitle] is the locked chat's title until the cached sessions say it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    onBack: () -> Unit,
    lockedTitle: String? = null,
    /**
     * "Ir al mensaje": opens the chat of a file on the message that holds it (media-library S8).
     * [messageId] is never null here: the button is disabled for a file with no message.
     */
    onGoToMessage: (serverId: String, sessionId: String, messageId: Long?, title: String?) -> Unit = { _, _, _, _ -> },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var picking by rememberSaveable { mutableStateOf(false) }
    // The file id on show in the full-screen viewer (photos, videos) or in the sheet (audio, documents).
    var viewing by rememberSaveable { mutableStateOf<String?>(null) }
    var sheet by rememberSaveable { mutableStateOf<String?>(null) }
    val zone = remember { ZoneId.systemDefault() }
    val imageLoader = remember(context) { MediaImageLoader.get(context) }
    // A file is saved where the person picks, through the system's save dialog.
    var saving by remember { mutableStateOf<Attachment?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val file = saving
        saving = null
        if (uri != null && file != null) viewModel.saveAttachment(file, uri.toString())
    }
    val inboxTitle = stringResource(R.string.inbox_title)
    val goTo: (LibraryFile) -> Unit = { file ->
        viewing = null
        sheet = null
        // The chat opens with its title already in the top bar, as it does from the session list.
        val chat = state.chats.firstOrNull { it.sessionId == file.sessionId }
        onGoToMessage(state.serverId, file.sessionId, file.messageId, chat?.title ?: inboxTitle.takeIf { chat?.inbox == true })
    }

    // Back folds the search away before it leaves the screen.
    BackHandler(enabled = state.searching, onBack = viewModel::closeSearch)

    // The cached file is handed to the system's app; if there is none, the person is told.
    LaunchedEffect(state.openRequest) {
        val request = state.openRequest ?: return@LaunchedEffect
        val intent = if (request.share) Intent.createChooser(shareIntent(context, request), null) else viewIntent(context, request)
        val started = runCatching { context.startActivity(intent) }.isSuccess
        viewModel.openHandled(noApp = !started)
    }

    val problem = state.problem
    val message = problem?.let { problemText(it) }
    val retry = stringResource(R.string.chat_retry)
    LaunchedEffect(problem) {
        if (problem == null || message == null) return@LaunchedEffect
        val action = if (problem == LibraryProblem.LoadFailed) retry else null
        val result = snackbar.showTimed(message, action)
        if (result == SnackbarResult.ActionPerformed) viewModel.retry() else viewModel.problemShown()
    }

    val locked = state.lockedSession
    val lockedChat = locked?.let { id -> state.chats.firstOrNull { it.sessionId == id } }
    val lockedName = lockedChat?.let { chatName(it) } ?: lockedTitle ?: stringResource(R.string.session_untitled)

    Scaffold(
        topBar = { Column {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                title = {
                    if (state.searching) {
                        SearchField(state.search, viewModel::setSearch)
                    } else {
                        Column {
                            Text(
                                stringResource(if (locked != null) R.string.library_chat_title else R.string.library_title),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Text(
                                if (locked != null) lockedName else state.serverAlias.orEmpty(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                actions = {
                    if (locked == null && !state.searching && state.servers.size > 1) {
                        ServerSwitch(state.servers, state.serverId, viewModel::selectServer)
                    }
                    if (!state.searching) {
                        val oldest = state.order == FilesOrder.OLDEST
                        IconButton(onClick = viewModel::toggleOrder) {
                            Icon(
                                SortIcon,
                                contentDescription = stringResource(if (oldest) R.string.library_sort_oldest else R.string.library_sort_newest),
                                // Upside down: the short line (the oldest) on top.
                                modifier = Modifier.graphicsLayer { scaleY = if (oldest) -1f else 1f },
                            )
                        }
                    }
                    IconButton(onClick = { if (state.searching) viewModel.closeSearch() else viewModel.openSearch() }) {
                        Icon(
                            if (state.searching) Icons.Default.Close else Icons.Default.Search,
                            contentDescription = stringResource(if (state.searching) R.string.search_close else R.string.library_search),
                        )
                    }
                },
            )
            MiniPlayerStrip()
        } },
        snackbarHost = { DismissibleSnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            FilterChips(
                state = state,
                lockedName = lockedName,
                onType = viewModel::setType,
                onOrigin = viewModel::toggleOrigin,
                onChat = { picking = true },
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    !state.loaded && state.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    state.loaded && state.files.isEmpty() -> EmptyState(state.hasFilters, viewModel::clearFilters)
                    state.loaded -> Timeline(state, viewModel, zone, imageLoader, onTile = { viewing = it.fileId }, onRow = { sheet = it.fileId })
                }
            }
        }
    }

    // The viewer pages the library's photos and videos as filtered now, oldest first like the chat's, and
    // asks for older ones through the library's own cursor.
    val media = remember(state.files) { state.files.filter { it.isTile }.reversed() }
    viewing?.let { id ->
        val attachments = remember(media) { media.map { it.toAttachment() } }
        val byId = remember(media) { media.associateBy { it.fileId } }
        val start = attachments.indexOfFirst { it.fileId == id }
        // The file is gone (the filters changed under it): nothing to show.
        if (start < 0) viewing = null
        else ImageViewer(
            attachments,
            start,
            libraryActions(viewModel, state, imageLoader) { file ->
                saving = file
                save.launch(file.name)
            },
            onClose = { viewing = null },
            olderCursor = state.list.nextCursor,
            loadingOlder = state.loadingMore,
            onLoadOlder = viewModel::loadMore,
            origin = { attachment -> byId[attachment.fileId]?.let { viewerOrigin(context, it, state, zone) } ?: ViewerOrigin(null, "", "?", false) },
            onGoToMessage = { attachment -> byId[attachment.fileId]?.let(goTo) },
            onSave = { file ->
                saving = file
                save.launch(file.name)
            },
        )
    }
    sheet?.let { id ->
        val file = state.files.firstOrNull { it.fileId == id }
        if (file == null) sheet = null
        else FileSheet(
            file = file,
            state = state,
            viewModel = viewModel,
            origin = viewerOrigin(context, file, state, zone),
            onGoToMessage = { goTo(file) },
            onSave = {
                saving = file.toAttachment()
                save.launch(file.name)
            },
            onDismiss = { sheet = null },
        )
    }

    if (picking) {
        ChatPicker(
            chats = state.chats,
            selected = state.chat,
            onPick = {
                viewModel.setChat(it)
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}

@Composable
private fun problemText(problem: LibraryProblem): String = when (problem) {
    LibraryProblem.LoadFailed -> stringResource(R.string.library_load_failed)
    LibraryProblem.PlaybackFailed -> stringResource(R.string.library_play_failed)
    is LibraryProblem.OpenFailed -> stringResource(R.string.chat_media_unavailable, problem.name)
    is LibraryProblem.NoAppToOpen -> stringResource(R.string.chat_file_no_app, problem.name)
    is LibraryProblem.FileSaved -> stringResource(R.string.chat_file_saved, problem.name)
    is LibraryProblem.SaveFailed -> stringResource(R.string.chat_file_save_failed, problem.name)
}

/** What a chat is called: its title, or what the session list calls it while it has none. */
@Composable
internal fun chatName(chat: LibraryChat): String =
    chat.title ?: stringResource(if (chat.inbox) R.string.inbox_title else R.string.session_untitled)

@Composable
private fun SearchField(value: String, onValue: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    TextField(
        value = value,
        onValueChange = onValue,
        placeholder = { Text(stringResource(R.string.library_search_hint)) },
        singleLine = true,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
    )
}

/** The library's server switch (S5): the server on screen, and a menu of the others. */
@Composable
private fun ServerSwitch(servers: List<LibraryServer>, current: String, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val alias = servers.firstOrNull { it.id == current }?.alias.orEmpty()
    val label = stringResource(R.string.library_switch_server)
    Box {
        AssistChip(
            onClick = { open = true },
            label = { Text(alias, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 96.dp)) },
            leadingIcon = { Icon(ServerIcon, contentDescription = null, Modifier.size(18.dp)) },
            trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = null, Modifier.size(18.dp)) },
            modifier = Modifier.semantics { contentDescription = label },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            servers.forEach { server ->
                DropdownMenuItem(
                    text = { Text(server.alias) },
                    leadingIcon = {
                        if (server.id == current) Icon(Icons.Default.Check, contentDescription = null)
                        else Spacer(Modifier.size(24.dp))
                    },
                    onClick = {
                        open = false
                        onSelect(server.id)
                    },
                )
            }
        }
    }
}

/** The chips, scrollable in one row: the locked chat, the type, Míos, Del agente and the Chat picker. */
@Composable
private fun FilterChips(
    state: LibraryState,
    lockedName: String,
    onType: (FileKind?) -> Unit,
    onOrigin: (FileOrigin) -> Unit,
    onChat: () -> Unit,
) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state.lockedSession != null) {
            // The chat of this library: always on, with no way to remove it.
            val locked = stringResource(R.string.library_chip_locked)
            FilterChip(
                selected = true,
                onClick = {},
                label = { Text(lockedName, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp)) },
                leadingIcon = { Icon(Icons.Default.Lock, contentDescription = locked, Modifier.size(18.dp)) },
                modifier = Modifier.testTag("chip:locked"),
            )
        }
        TypeChip(R.string.library_chip_all, null, state.type, onType)
        TypeChip(R.string.library_chip_photos, FileKind.IMAGE, state.type, onType)
        TypeChip(R.string.library_chip_videos, FileKind.VIDEO, state.type, onType)
        TypeChip(R.string.library_chip_audio, FileKind.AUDIO, state.type, onType)
        TypeChip(R.string.library_chip_documents, FileKind.DOCUMENT, state.type, onType)
        OriginChip(R.string.library_chip_mine, FileOrigin.USER, state.origin, onOrigin)
        OriginChip(R.string.library_chip_agent, FileOrigin.AGENT, state.origin, onOrigin)
        if (state.lockedSession == null) {
            val chat = state.chats.firstOrNull { it.sessionId == state.chat }
            FilterChip(
                selected = state.chat != null,
                onClick = onChat,
                label = {
                    Text(
                        if (chat != null) chatName(chat) else stringResource(R.string.library_chip_chat),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 180.dp),
                    )
                },
                leadingIcon = if (state.chat != null) ({ Icon(Icons.Default.Check, contentDescription = null, Modifier.size(18.dp)) }) else null,
                trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = null, Modifier.size(18.dp)) },
                modifier = Modifier.testTag("chip:chat"),
            )
        }
    }
}

@Composable
private fun TypeChip(label: Int, kind: FileKind?, current: FileKind?, onType: (FileKind?) -> Unit) {
    val on = kind == current
    FilterChip(
        selected = on,
        onClick = { onType(kind) },
        label = { Text(stringResource(label)) },
        leadingIcon = if (on && kind != null) ({ Icon(Icons.Default.Check, contentDescription = null, Modifier.size(18.dp)) }) else null,
    )
}

@Composable
private fun OriginChip(label: Int, origin: FileOrigin, current: FileOrigin?, onOrigin: (FileOrigin) -> Unit) {
    val on = origin == current
    FilterChip(
        selected = on,
        onClick = { onOrigin(origin) },
        label = { Text(stringResource(label)) },
        leadingIcon = if (on) ({ Icon(Icons.Default.Check, contentDescription = null, Modifier.size(18.dp)) }) else null,
    )
}

/** The chat picker (S6): "all chats", then every chat of the server, newest first. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatPicker(chats: List<LibraryChat>, selected: String?, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text(
            stringResource(R.string.library_pick_chat),
            Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            style = MaterialTheme.typography.titleLarge,
        )
        LazyColumn(Modifier.padding(bottom = 16.dp)) {
            item(key = "all") { PickerRow(stringResource(R.string.library_all_chats), selected == null) { onPick(null) } }
            items(chats, key = { it.sessionId }) { chat ->
                PickerRow(chatName(chat), selected == chat.sessionId) { onPick(chat.sessionId) }
            }
        }
    }
}

@Composable
private fun PickerRow(text: String, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(12.dp))
            .background(if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
        if (on) Icon(Icons.Default.Check, contentDescription = null)
    }
}

/** No file matches: say so, and offer to remove the filters when there are some to remove. */
@Composable
private fun EmptyState(hasFilters: Boolean, onClear: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.library_empty), style = MaterialTheme.typography.titleMedium)
        if (hasFilters) OutlinedButton(onClick = onClear) { Text(stringResource(R.string.library_clear_filters)) }
    }
}

@Composable
private fun Timeline(
    state: LibraryState,
    viewModel: LibraryViewModel,
    zone: ZoneId,
    imageLoader: coil3.ImageLoader,
    onTile: (LibraryFile) -> Unit,
    onRow: (LibraryFile) -> Unit,
) {
    val items = remember(state.files) { timelineOf(groupByDay(state.files, Instant.now(), zone)) }
    val bucketOf = remember(items) {
        buildMap {
            var current: DayBucket = DayBucket.Today
            items.forEach { item ->
                when (item) {
                    is TimelineHeader -> current = item.bucket
                    is TimelineTiles -> Unit
                    is TimelineRow -> put(item.file.fileId, current)
                }
            }
        }
    }
    val listState = rememberLazyListState()
    // Endless scroll: near the last line, the next older page comes in.
    val nearEnd by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - NEAR_END
        }
    }
    LaunchedEffect(nearEnd, state.list.nextCursor, items.size) { if (nearEnd) viewModel.loadMore() }

    LazyColumn(Modifier.fillMaxSize().testTag("library:list"), state = listState) {
        items(items, key = { it.key }) { item ->
            when (item) {
                is TimelineHeader -> DayHeader(item)
                is TimelineTiles -> TileRow(item.files, state, viewModel, imageLoader, onTile)
                is TimelineRow -> FileRow(
                    file = item.file,
                    state = state,
                    bucket = bucketOf[item.file.fileId] ?: DayBucket.Today,
                    zone = zone,
                    onOpen = { onRow(item.file) },
                    onPlay = { viewModel.toggleAudio(item.file) },
                )
            }
        }
        if (state.loadingMore) {
            item(key = "more") {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            }
        }
    }
}

private const val NEAR_END = 4

@Composable
private fun DayHeader(header: TimelineHeader) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
        Text(bucketTitle(header.bucket), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Text(
            pluralStringResource(R.plurals.library_files_count, header.count, header.count),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Hoy, Ayer, Esta semana, then the month's name (with its year once it is not this year's). */
@Composable
internal fun bucketTitle(bucket: DayBucket): String = when (bucket) {
    DayBucket.Today -> stringResource(R.string.library_today)
    DayBucket.Yesterday -> stringResource(R.string.library_yesterday)
    DayBucket.ThisWeek -> stringResource(R.string.library_this_week)
    is DayBucket.Month -> monthTitle(bucket.month, java.time.YearMonth.now(), LocalConfiguration.current.locales[0])
}

internal fun monthTitle(month: java.time.YearMonth, now: java.time.YearMonth, locale: Locale): String {
    val name = month.month.getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) }
    return if (month.year == now.year) name else "$name ${month.year}"
}

/** Three equal squares to a row, so a last row with fewer keeps the same size. */
@Composable
private fun TileRow(
    files: List<LibraryFile>,
    state: LibraryState,
    viewModel: LibraryViewModel,
    imageLoader: coil3.ImageLoader,
    onOpen: (LibraryFile) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 3.dp).padding(bottom = 3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        files.forEach { file ->
            Box(Modifier.weight(1f)) { Tile(file, state.durationOf(file), viewModel, imageLoader) { onOpen(file) } }
        }
        repeat(TILE_COLUMNS - files.size) { Spacer(Modifier.weight(1f)) }
    }
}

@Composable
private fun Tile(file: LibraryFile, duration: Long?, viewModel: LibraryViewModel, imageLoader: coil3.ImageLoader, onClick: () -> Unit) {
    val video = file.kind == FileKind.VIDEO
    var failed by remember(file.fileId) { mutableStateOf(false) }
    val label = stringResource(if (video) R.string.library_video else R.string.library_photo, file.name)
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(2.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .semantics { contentDescription = label }
            .testTag("tile:${file.fileId}"),
        contentAlignment = Alignment.Center,
    ) {
        if (!video) {
            val model = remember(file.fileId, viewModel) { viewModel.thumbnail(file) }
            if (!failed) {
                AsyncImage(
                    model = model,
                    contentDescription = null,
                    imageLoader = imageLoader,
                    contentScale = ContentScale.Crop,
                    onState = { if (it is AsyncImagePainter.State.Error) failed = true },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            // No thumbnail (the server has none, or it is offline): the photo's glyph holds its place.
            if (failed) Icon(PhotoIcon, contentDescription = null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            // Videos get no thumbnail from the server: a play glyph, and the length when it is known.
            Icon(VideoIcon, contentDescription = null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            duration?.let { DurationBadge(formatDuration(it), Modifier.align(Alignment.BottomEnd)) }
        }
    }
}

@Composable
private fun DurationBadge(text: String, modifier: Modifier) {
    Surface(modifier.padding(4.dp), shape = RoundedCornerShape(6.dp), color = Color.Black.copy(alpha = 0.55f)) {
        Text(text, Modifier.padding(horizontal = 5.dp, vertical = 1.dp), color = Color.White, style = MaterialTheme.typography.labelSmall)
    }
}

/** An audio or a document: its kind's tile, its name and where it is from, and for audio a play button. */
@Composable
private fun FileRow(
    file: LibraryFile,
    state: LibraryState,
    bucket: DayBucket,
    zone: ZoneId,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
) {
    val audio = file.kind == FileKind.AUDIO
    val chat = state.chats.firstOrNull { it.sessionId == file.sessionId }
    val you = stringResource(R.string.preview_you)
    val context = LocalContext.current
    val meta = listOfNotNull(
        // The chat is the same in a chat's own library.
        if (state.lockedSession == null) chat?.let { chatName(it) } else null,
        when (file.fileOrigin) {
            FileOrigin.USER -> you
            FileOrigin.AGENT -> chat?.agentName
            null -> null
        },
        // The length once it is known (S10), the size until then.
        state.durationOf(file)?.let(::formatDuration) ?: file.size.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(context, it) },
        formatRowDate(file.createdAt, bucket, zone, LocalConfiguration.current.locales[0]),
    ).joinToString(" · ")
    val playing = state.playing?.takeIf { it.key == "file:${file.fileId}" }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp)
            .testTag("row:${file.fileId}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            Modifier.size(44.dp),
            shape = RoundedCornerShape(12.dp),
            color = if (audio) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.tertiaryContainer,
        ) {
            // A voice note is a microphone (audio-cascade S7); any other audio, a note.
            val glyph = when {
                audio && file.voice -> "voice" to MicIcon
                audio -> "audio" to AudioIcon
                else -> "file" to FileIcon
            }
            Box(Modifier.testTag("icon:${glyph.first}:${file.fileId}"), contentAlignment = Alignment.Center) {
                Icon(glyph.second, contentDescription = null, Modifier.size(22.dp))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(file.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.bodyLarge)
            Text(
                meta,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (audio) {
            FilledTonalIconButton(onClick = onPlay, modifier = Modifier.size(44.dp).testTag("play:${file.fileId}")) {
                when {
                    playing?.loading == true -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    playing != null && !playing.paused ->
                        Icon(PauseIcon, stringResource(R.string.chat_media_pause))
                    else -> Icon(Icons.Default.PlayArrow, stringResource(R.string.chat_media_play))
                }
            }
        }
    }
}

/** When a row's file was sent, in the shortest way its day bucket allows: the time, the weekday and time, or the date. */
internal fun formatRowDate(at: Instant, bucket: DayBucket, zone: ZoneId, locale: Locale): String {
    val local = at.atZone(zone)
    return when (bucket) {
        DayBucket.Today, DayBucket.Yesterday -> DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(local)
        DayBucket.ThisWeek -> DateTimeFormatter.ofPattern("EEE", locale).format(local) + ", " +
            DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(local)
        is DayBucket.Month -> DateTimeFormatter.ofPattern("d MMM", locale).format(local)
    }
}

/** What the viewer can do with the library's files: fetch, pin, show and hand them out. */
@Composable
private fun libraryActions(
    viewModel: LibraryViewModel,
    state: LibraryState,
    imageLoader: coil3.ImageLoader,
    onSave: (Attachment) -> Unit,
) = AttachmentActions(
    file = viewModel::fileOf,
    pin = viewModel::pinAttachment,
    playing = null,
    onAudio = {},
    onSave = onSave,
    image = viewModel::original,
    imageLoader = imageLoader,
    onOpenImage = {},
    onOpen = viewModel::openAttachment,
    opening = state.opening,
    onShare = viewModel::shareAttachment,
)

/** "Enviado por X", where it was sent and when, for the viewer's panel and the sheet's card. */
internal fun viewerOrigin(context: android.content.Context, file: LibraryFile, state: LibraryState, zone: ZoneId): ViewerOrigin {
    val chat = state.chats.firstOrNull { it.sessionId == file.sessionId }
    val chatLabel = chat?.title ?: context.getString(if (chat?.inbox == true) R.string.inbox_title else R.string.session_untitled)
    val sender = when (file.fileOrigin) {
        FileOrigin.USER -> context.getString(R.string.library_sent_by_you)
        FileOrigin.AGENT -> chat?.agentName?.let { context.getString(R.string.library_sent_by, it) }
        null -> null
    }
    val initial = when (file.fileOrigin) {
        FileOrigin.USER -> context.getString(R.string.preview_you)
        FileOrigin.AGENT -> chat?.agentName ?: chatLabel
        null -> chatLabel
    }.firstOrNull()?.uppercase() ?: "?"
    val date = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withLocale(Locale.getDefault()).format(file.createdAt.atZone(zone))
    return ViewerOrigin(sender, "$chatLabel · $date", initial, canGoToMessage = file.messageId != null)
}

/**
 * The sheet of an audio or a document (media-library S8): audio with the app-wide player, documents
 * with "Abrir con…", then who sent it and "Ir al mensaje".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileSheet(
    file: LibraryFile,
    state: LibraryState,
    viewModel: LibraryViewModel,
    origin: ViewerOrigin,
    onGoToMessage: () -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val audio = file.kind == FileKind.AUDIO
    val attachment = remember(file) { file.toAttachment() }
    val meta = listOfNotNull(
        state.durationOf(file)?.let(::formatDuration),
        file.size.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(context, it) },
        typeLabel(attachment),
    ).joinToString(" · ")
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            if (audio) {
                val controls = remember(viewModel) {
                    AudioControls(viewModel::playbackProgress, viewModel::seekPlayback, viewModel::stopPlayback)
                }
                AudioBubble(
                    title = file.name,
                    durationMs = state.durationOf(file),
                    playback = state.playing?.takeIf { it.key == "file:${file.fileId}" },
                    onToggle = { viewModel.toggleAudio(file) },
                    controls = controls,
                    contained = false,
                    restMeta = meta.ifEmpty { null },
                    fillWidth = true,
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Surface(Modifier.size(56.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.tertiaryContainer) {
                        Box(contentAlignment = Alignment.Center) { Icon(FileIcon, contentDescription = null, Modifier.size(26.dp)) }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(file.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.titleMedium)
                        if (meta.isNotEmpty()) {
                            Text(meta, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(Modifier.size(40.dp), shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(origin.initial, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        origin.sender?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
                        Text(
                            origin.where,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = onGoToMessage, enabled = origin.canGoToMessage, modifier = Modifier.weight(1f)) {
                    Icon(MessageIcon, contentDescription = null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.library_go_to_message))
                }
                if (audio) {
                    OutlinedButton(onClick = onSave, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.library_save)) }
                } else if (state.opening == file.fileId) {
                    Box(Modifier.weight(1f).height(40.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                } else {
                    OutlinedButton(onClick = { viewModel.openAttachment(attachment) }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.library_open_with))
                    }
                }
            }
        }
    }
}
