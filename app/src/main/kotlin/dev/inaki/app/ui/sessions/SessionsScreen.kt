package dev.inaki.app.ui.sessions

import androidx.compose.ui.platform.LocalResources
import dev.inaki.app.notifications.AttachmentKind
import dev.inaki.app.notifications.labelRes
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import dev.inaki.app.data.view.FolderStyle
import dev.inaki.app.data.view.ListStyle
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.TabRow
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.unit.sp
import dev.inaki.app.ui.common.InboxIcon
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.inaki.app.R
import dev.inaki.app.ui.player.MiniPlayerStrip
import dev.inaki.app.ui.library.LibraryIcon
import dev.inaki.app.ui.common.ConnectionColors
import dev.inaki.app.ui.common.DismissibleSnackbarHost
import dev.inaki.app.ui.common.MaskIcon
import dev.inaki.app.ui.common.ServersStatusButton
import dev.inaki.app.ui.common.Tone
import dev.inaki.app.ui.common.color
import dev.inaki.app.ui.common.detail
import dev.inaki.app.ui.common.label
import dev.inaki.app.ui.common.needsServers
import dev.inaki.app.ui.common.tone
import dev.inaki.app.ui.agents.AgentAvatarOf
import dev.inaki.app.ui.servers.ServerIcon
import dev.inaki.app.ui.servers.StatusDot
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.servers.ServerStatus
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt
import dev.inaki.app.ui.common.SmsIcon
import dev.inaki.app.ui.common.renewalText
import androidx.compose.ui.graphics.vector.ImageVector

/** Mockup "Main (Sesiones)": every server's sessions in one list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionsScreen(
    viewModel: SessionsViewModel,
    onOpen: (serverId: String, sessionId: String, title: String?) -> Unit,
    onOpenEphemeral: (serverId: String, ephId: String) -> Unit,
    onServers: () -> Unit,
    onSettings: (() -> Unit)? = null,
    /** Opens the media library of a server (media-library S5). */
    onLibrary: ((serverId: String) -> Unit)? = null,
    /** How rows are drawn (list-styles): spaced cards or flat rows with hairlines. */
    listStyle: ListStyle = ListStyle.CARDS,
    /** How the folders of the list look (session-folders S7). */
    folderStyle: FolderStyle = FolderStyle.THREAD,
    /** Opens a server's page: a tap on its tab when that tab is already the one on screen. */
    onOpenServer: (serverId: String) -> Unit = {},
    /** Opens an agent's page: a tap on its tab when that tab is already the one on screen. */
    onOpenAgent: (AgentKey) -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var sheetOpen by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val failed = stringResource(R.string.new_session_failed)

    LaunchedEffect(state.opened) {
        state.opened?.let {
            sheetOpen = false
            viewModel.openedHandled()
            onOpen(it.serverId, it.session.id, it.session.title)
        }
    }
    LaunchedEffect(state.openedEphemeral) {
        state.openedEphemeral?.let {
            sheetOpen = false
            viewModel.openedHandled()
            onOpenEphemeral(it.serverId, it.ephId)
        }
    }
    LaunchedEffect(state.createFailed) {
        if (state.createFailed) {
            // The sheet would cover the message.
            sheetOpen = false
            snackbar.showSnackbar(failed)
        }
    }
    val unreadFailed = stringResource(R.string.unread_failed)
    LaunchedEffect(state.unreadFailed) {
        if (state.unreadFailed) snackbar.showSnackbar(unreadFailed)
    }
    val renameFailed = stringResource(R.string.chat_rename_failed)
    LaunchedEffect(state.renameFailed) {
        if (state.renameFailed) snackbar.showSnackbar(renameFailed)
    }
    val resources = LocalResources.current
    LaunchedEffect(state.renewed) {
        state.renewed?.let { (session, result) ->
            snackbar.showSnackbar(resources.renewalText(session, result))
            viewModel.renewalShown()
        }
    }
    state.renaming?.let { row ->
        RenameSessionDialog(
            current = row.title,
            busy = state.renameBusy,
            onConfirm = viewModel::confirmRename,
            onDismiss = viewModel::dismissRename,
        )
    }

    ListMenus(state, viewModel)

    var explaining by rememberSaveable { mutableStateOf(false) }
    if (explaining) {
        StatusDetailDialog(
            status = state.overall,
            onServers = { explaining = false; onServers() },
            onDismiss = { explaining = false },
        )
    }
    // Back folds the search away before it leaves the screen.
    BackHandler(enabled = state.searching, onBack = viewModel::closeSearch)

    Scaffold(
        topBar = { Column {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    IconButton(onClick = { if (state.searching) viewModel.closeSearch() else viewModel.openSearch() }) {
                        Icon(
                            if (state.searching) Icons.Default.Close else Icons.Default.Search,
                            contentDescription = stringResource(if (state.searching) R.string.search_close else R.string.search_open),
                        )
                    }
                    // Between the search and the servers: every file of the server (media-library S5).
                    val library = state.libraryServer
                    if (onLibrary != null && library != null) {
                        IconButton(onClick = { onLibrary(library) }) {
                            Icon(LibraryIcon, contentDescription = stringResource(R.string.library_title))
                        }
                    }
                    // One button for the servers and how they answer: the dot is the state (S5, S6).
                    ServersStatusButton(status = state.overall, onClick = onServers, onLongClick = { explaining = true })
                    onSettings?.let {
                        IconButton(onClick = it) {
                            Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.settings_title))
                        }
                    }
                },
            )
            MiniPlayerStrip()
        } },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { sheetOpen = true },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.new_session)) },
            )
        },
        snackbarHost = { DismissibleSnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            AnimatedVisibility(visible = state.searching, enter = expandVertically(), exit = shrinkVertically()) {
                SearchPanel(state, onQuery = viewModel::setQuery, onFilter = viewModel::setFilter)
            }
            if (state.tabs.isNotEmpty()) {
                ServerTabs(state.tabs, state.selectedServer, onSelect = viewModel::selectServer, onReselect = onOpenServer, onMove = viewModel::moveServer)
            } else if (state.agentTabs.isNotEmpty()) {
                AgentTabs(state.agentTabs, state.selectedAgent, onSelect = viewModel::selectAgent, onReselect = onOpenAgent, onMove = viewModel::moveAgent)
            } else if (state.byKind) {
                KindTabs(state, onSelect = viewModel::selectKind)
            }
            PullToRefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = viewModel::refresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                CompositionLocalProvider(LocalListStyle provides listStyle) { SessionList(
                    state,
                    folderStyle,
                    onOpen = { row -> onOpen(row.serverId, row.sessionId, row.title) },
                    onOpenEphemeral = { row -> onOpenEphemeral(row.serverId, row.ephId) },
                    onMenu = viewModel::openMenu,
                    onToggleFolder = viewModel::toggleFolder,
                    onToggleUnread = viewModel::toggleUnread,
                    onToggleInbox = viewModel::toggleInbox,
                ) }
            }
        }
    }

    if (sheetOpen) {
        NewSessionSheet(
            layout = state.newSession,
            onCreate = { serverId, agentId, ephemeral ->
                if (ephemeral) viewModel.createEphemeral(serverId, agentId) else viewModel.create(serverId, agentId)
            },
            onDismiss = { sheetOpen = false },
            // From the ephemerals' tab, what is wanted is another one.
            initiallyEphemeral = state.byKind && state.kind == SessionKind.EPHEMERAL,
            busy = state.creating,
            onServers = { sheetOpen = false; onServers() },
        )
    }
}

/** The search field and the filters, unfolded together from the top bar (server-tabs S3, S4). */
@Composable
private fun SearchPanel(state: SessionsUiState, onQuery: (String) -> Unit, onFilter: (SessionFilter) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column {
        OutlinedTextField(
            value = state.query,
            onValueChange = onQuery,
            placeholder = { Text(stringResource(R.string.sessions_search)) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp).focusRequester(focus),
        )
        // Without server tabs the kind tabs already filter (chat-list-cards S3).
        if (!state.byKind) Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SessionFilter.entries.forEach { filter ->
                FilterChip(
                    selected = state.filter == filter,
                    onClick = { onFilter(filter) },
                    label = { Text(stringResource(filter.label())) },
                )
            }
        }
    }
}

/**
 * One tab per server, with its status color and a dot when something is unread (S2).
 * A tap on the tab on screen opens the server's page; a long press lifts a tab, and
 * dropping it elsewhere saves the new order.
 */
@Composable
private fun ServerTabs(
    tabs: List<ServerTab>,
    selected: String?,
    onSelect: (String) -> Unit,
    onReselect: (String) -> Unit,
    onMove: (String, Int) -> Unit,
) {
    DraggableTabs(tabs, key = { it.serverId }, description = { tabDescription(it.alias, it.unread, it.count) }, selected, onSelect, onReselect, onMove) { tab ->
        // The generic server mark, with the status as a dot on its corner (per-agent-device-tools S13).
        TabLabel(tab.alias, tab.unread, tab.count) { ServerIcon(tab.status, 22.dp) }
    }
}

/**
 * One tab per agent: its avatar with its server's status on the corner, its name, and the
 * unread count. A tap on the tab on screen opens the agent's page; reordered like the server
 * tabs, with an order of its own.
 */
@Composable
private fun AgentTabs(
    tabs: List<AgentTab>,
    selected: AgentKey?,
    onSelect: (AgentKey) -> Unit,
    onReselect: (AgentKey) -> Unit,
    onMove: (AgentKey, Int) -> Unit,
) {
    DraggableTabs(tabs, key = { it.key }, description = { tabDescription(it.label, it.unread, it.count) }, selected, onSelect, onReselect, onMove) { tab ->
        TabLabel(tab.label, tab.unread, tab.count) {
            Box {
                AgentAvatarOf(tab.key, tab.name, 22.dp)
                StatusDot(tab.status, 22.dp, Modifier.align(Alignment.BottomEnd))
            }
        }
    }
}

/** A tab's mark, its text (bold while something is unread) and the count the server confirmed. */
@Composable
private fun TabLabel(text: String, unread: Boolean, count: Int, mark: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        mark()
        Text(
            text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontWeight = if (unread) FontWeight.Bold else null,
        )
        // The count the server confirmed; a dot when only a mark waits to be sent (S5).
        when {
            count > 0 -> Badge { Text(count.toString()) }
            unread -> Badge()
        }
    }
}

/** What a tab says to accessibility: its text and what is unread in it. */
@Composable
private fun tabDescription(label: String, unread: Boolean, count: Int): String = when {
    count > 0 -> pluralStringResource(R.plurals.tab_unread_count, count, label, count)
    unread -> stringResource(R.string.tab_unread, label)
    else -> label
}

/**
 * A scrollable tab row: a tap selects a tab, a tap on the one already selected hands it to
 * [onReselect], and a long press lifts a tab; dropping it elsewhere hands its new index to [onMove].
 */
@Composable
private fun <T, K> DraggableTabs(
    tabs: List<T>,
    key: (T) -> K,
    description: @Composable (T) -> String,
    selected: K?,
    onSelect: (K) -> Unit,
    onReselect: (K) -> Unit,
    onMove: (K, Int) -> Unit,
    label: @Composable (T) -> Unit,
) {
    val index = tabs.indexOfFirst { key(it) == selected }.coerceAtLeast(0)
    val haptics = LocalHapticFeedback.current
    // Where each tab sits in the row (left edge, width), to tell which slot a dragged tab is over.
    val bounds = remember { mutableStateMapOf<K, Pair<Float, Float>>() }
    var dragging by remember { mutableStateOf<K?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val currentTabs by rememberUpdatedState(tabs)
    val move by rememberUpdatedState(onMove)
    fun dropIndex(id: K): Int {
        val (left, width) = bounds[id] ?: return currentTabs.indexOfFirst { key(it) == id }
        val center = left + width / 2 + dragOffset
        val others = currentTabs.filter { key(it) != id }
        return others.count { other -> bounds[key(other)]?.let { (l, w) -> l + w / 2 < center } ?: false }
    }
    ScrollableTabRow(selectedTabIndex = index, edgePadding = 16.dp) {
        tabs.forEachIndexed { i, tab ->
            val id = key(tab)
            val described = description(tab)
            val lifted = dragging == id
            Tab(
                selected = i == index,
                onClick = { if (i == index) onReselect(id) else onSelect(id) },
                modifier = Modifier
                    .onGloballyPositioned { bounds[id] = it.positionInParent().x to it.size.width.toFloat() }
                    .zIndex(if (lifted) 1f else 0f)
                    .graphicsLayer {
                        translationX = if (lifted) dragOffset else 0f
                        if (lifted) {
                            scaleX = 1.05f
                            scaleY = 1.05f
                            alpha = 0.85f
                        }
                    }
                    .pointerInput(id) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                dragging = id
                                dragOffset = 0f
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                dragOffset += amount.x
                            },
                            onDragEnd = {
                                val to = dropIndex(id)
                                dragging = null
                                dragOffset = 0f
                                move(id, to)
                            },
                            onDragCancel = {
                                dragging = null
                                dragOffset = 0f
                            },
                        )
                    }
                    .semantics { contentDescription = described },
                text = { label(tab) },
            )
        }
    }
}

/** Persistent and ephemeral, each with its unread count, when servers are not in tabs (S3, S4). */
@Composable
private fun KindTabs(state: SessionsUiState, onSelect: (SessionKind) -> Unit) {
    TabRow(selectedTabIndex = state.kind.ordinal) {
        SessionKind.entries.forEach { kind ->
            val count = if (kind == SessionKind.PERSISTENT) state.persistentUnread else state.ephemeralUnread
            val label = stringResource(if (kind == SessionKind.PERSISTENT) R.string.filter_persistent else R.string.filter_ephemeral)
            val description = if (count > 0) pluralStringResource(R.plurals.tab_unread_count, count, label, count) else label
            Tab(
                selected = state.kind == kind,
                onClick = { onSelect(kind) },
                modifier = Modifier.semantics { contentDescription = description },
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(label, fontWeight = if (count > 0) FontWeight.Bold else null)
                        if (count > 0) Badge { Text(count.toString()) }
                    }
                },
            )
        }
    }
}

/** The long press on the status icon: what the state means and what to do (S6). */
@Composable
private fun StatusDetailDialog(status: OverallStatus, onServers: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Info, contentDescription = null, tint = status.color()) },
        title = { Text(stringResource(status.label())) },
        text = { Text(stringResource(status.detail())) },
        confirmButton = {
            if (status.needsServers) {
                TextButton(onClick = onServers) { Text(stringResource(R.string.open_servers)) }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) }
            }
        },
        dismissButton = if (status.needsServers) {
            { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } }
        } else null,
    )
}

@Composable
private fun SessionList(
    state: SessionsUiState,
    folderStyle: FolderStyle,
    onOpen: (SessionRow) -> Unit,
    onOpenEphemeral: (EphemeralRow) -> Unit,
    onMenu: (ListMenu) -> Unit,
    onToggleFolder: (FolderGroup) -> Unit,
    onToggleUnread: (SessionRow) -> Unit,
    onToggleInbox: () -> Unit,
) {
    val sections = state.sections
    val inboxTitle = stringResource(R.string.inbox_title)
    val untitled = stringResource(R.string.session_untitled)
    @Composable
    fun Persistent(row: SessionRow, inbox: Boolean, pinned: Boolean = false, divider: Boolean = false) {
        SwipeToToggleUnread(row, onToggleUnread) {
            SessionCard(
                row,
                state.serverAvatars,
                showAgent = state.showAgent,
                title = row.title ?: if (inbox) inboxTitle else untitled,
                pinned = pinned,
                divider = divider,
                onClick = { onOpen(row) },
                // The inbox stays out of folders and keeps its name, so it has no menu (session-folders S6).
                onLongClick = if (inbox) null else ({ onMenu(ListMenu.Session(row.folderItem, row.title, row)) }),
                folder = if (state.searching) state.book.folderOf(row.folderItem)?.name else null,
            )
        }
    }

    @Composable
    fun Temporary(row: EphemeralRow, dimmed: Boolean, divider: Boolean) {
        EphemeralCard(
            row,
            state.serverAvatars,
            state.showAgent,
            dimmed = dimmed,
            divider = divider,
            onClick = { onOpenEphemeral(row) },
            onLongClick = { onMenu(ListMenu.Session(row.folderItem, row.title, row = null)) },
            folder = if (state.searching) state.book.folderOf(row.folderItem)?.name else null,
        )
    }
    // Mixed with the rest, an ephemeral without its avatar's mask wears a darker card and grey text (S5).
    val dimmed = !state.byKind && !state.serverAvatars

    /** The folders, between the inbox and the rest (session-folders S4). */
    fun LazyListScope.folders() = items(state.folders, key = { "folder/${it.id}" }) { group ->
        FolderBlock(
            group,
            folderStyle,
            showAgents = state.serverAvatars,
            onToggle = { onToggleFolder(group) },
            onMenu = { onMenu(ListMenu.Folder(group.id)) },
        ) { entry, divider ->
            when (entry) {
                is ListEntry.Persistent -> Persistent(entry.row, inbox = false, divider = divider)
                is ListEntry.Temporary -> Temporary(entry.row, dimmed, divider)
            }
        }
    }
    // The kind tab decides what shows without server tabs; with them, one list by date (S3, S5).
    val showInbox = state.byKind && state.kind == SessionKind.PERSISTENT
    val showEphemeralOnly = state.byKind && state.kind == SessionKind.EPHEMERAL
    val empty = state.folders.isEmpty() && when {
        showInbox -> sections.inbox.isEmpty() && sections.persistent.isEmpty()
        showEphemeralOnly -> sections.ephemeral.isEmpty()
        else -> sections.inbox.isEmpty() && sections.persistent.isEmpty() && sections.ephemeral.isEmpty()
    }
    LazyColumn(
        Modifier.fillMaxSize().background(if (cards()) ListTint else MaterialTheme.colorScheme.surface),
        contentPadding = PaddingValues(start = gutter(), end = gutter(), top = if (cards()) 8.dp else 0.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(if (cards()) 8.dp else 0.dp),
    ) {
        if (empty) {
            item {
                val text = when {
                    showEphemeralOnly || state.filter == SessionFilter.EPHEMERAL && !state.byKind -> R.string.ephemeral_empty
                    state.query.isNotBlank() -> R.string.sessions_empty_search
                    state.overall == OverallStatus.UNPAIRED -> R.string.sessions_unpaired
                    else -> R.string.sessions_empty
                }
                Text(
                    stringResource(text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 48.dp),
                )
            }
        }
        when {
            showInbox -> {
                if (sections.inbox.isNotEmpty()) {
                    item(key = "inbox-header") {
                        InboxHeader(
                            count = sections.inbox.size,
                            unread = sections.inbox.sumOf { it.unread },
                            folded = state.inboxFolded,
                            onToggle = onToggleInbox,
                        )
                    }
                    if (!state.inboxFolded) {
                        itemsIndexed(sections.inbox, key = { _, it -> "inbox/${it.serverId}/${it.sessionId}" }) { i, row ->
                            Persistent(row, inbox = true, divider = i < sections.inbox.lastIndex)
                        }
                    }
                }
                folders()
                if (sections.persistent.isNotEmpty()) {
                    if (sections.inbox.isNotEmpty() || state.folders.isNotEmpty()) item(key = "separator") { ListSeparator() }
                    itemsIndexed(sections.persistent, key = { _, it -> "${it.serverId}/${it.sessionId}" }) { i, row ->
                        Persistent(row, inbox = false, divider = i < sections.persistent.lastIndex)
                    }
                }
            }
            showEphemeralOnly -> {
                folders()
                if (state.folders.isNotEmpty() && sections.ephemeral.isNotEmpty()) item(key = "separator") { ListSeparator() }
                itemsIndexed(sections.ephemeral, key = { _, it -> "eph/${it.serverId}/${it.ephId}" }) { i, row ->
                    Temporary(row, dimmed = false, divider = i < sections.ephemeral.lastIndex)
                }
            }
            else -> {
                fun LazyListScope.rows(entries: List<ListEntry>) = itemsIndexed(entries, key = { _, entry -> entry.listKey }) { i, entry ->
                    val divider = i < entries.lastIndex
                    when (entry) {
                        is ListEntry.Persistent -> Persistent(entry.row, inbox = entry.inbox, pinned = entry.inbox, divider = divider)
                        is ListEntry.Temporary -> Temporary(entry.row, dimmed, divider)
                    }
                }
                if (state.folders.isEmpty()) {
                    rows(sections.byDate())
                } else {
                    val (inbox, rest) = sections.byDate().partition { it is ListEntry.Persistent && it.inbox }
                    rows(inbox)
                    folders()
                    if (rest.isNotEmpty()) item(key = "separator") { ListSeparator() }
                    rows(rest)
                }
            }
        }
    }
}

/** The inbox group's header: folds the group, and while folded carries its unread count (S3). */
@Composable
private fun InboxHeader(count: Int, unread: Int, folded: Boolean, onToggle: () -> Unit) {
    val turn by animateFloatAsState(if (folded) -90f else 0f, label = "chevron")
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClickLabel = stringResource(if (folded) R.string.inbox_unfold else R.string.inbox_fold), onClick = onToggle)
            .padding(start = labelInset(), end = labelInset(), top = 8.dp, bottom = 0.dp)
            .heightIn(min = 36.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.section_inbox).uppercase(),
            style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.sp),
            color = MaterialTheme.colorScheme.primary,
        )
        Text(count.toString(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (folded && unread > 0) Badge { Text(unread.toString()) }
        Box(Modifier.weight(1f))
        Icon(
            Icons.Default.KeyboardArrowDown,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp).rotate(turn),
        )
    }
}

/** Between the inbox group and the rest of the conversations (S3). */
@Composable
private fun ListSeparator() {
    Row(
        Modifier.fillMaxWidth().padding(start = labelInset(), end = labelInset(), top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.section_conversations).uppercase(),
            style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(Modifier.weight(1f).height(1.dp).background(SeparatorLine))
    }
}

/**
 * Swiping a session from right to left flips it between read and unread, as mail apps do:
 * a quarter of the row's width is enough (a tick says so), and on release the row springs back.
 */
@Composable
private fun SwipeToToggleUnread(row: SessionRow, onToggle: (SessionRow) -> Unit, content: @Composable () -> Unit) {
    val current by rememberUpdatedState(row)
    val haptics = LocalHapticFeedback.current
    var width by remember { mutableIntStateOf(0) }
    var drag by remember { mutableFloatStateOf(0f) }
    var armed by remember { mutableStateOf(false) }
    val threshold = width * SWIPE_THRESHOLD
    val label = stringResource(if (row.shownUnread) R.string.mark_read else R.string.mark_unread)
    val dragState = rememberDraggableState { delta ->
        // Past the threshold the row follows more slowly, up to half the width.
        val resisted = if (drag <= -threshold) delta * 0.4f else delta
        drag = (drag + resisted).coerceIn(-width * 0.5f, 0f)
        val past = width > 0 && drag <= -threshold
        if (past != armed) {
            armed = past
            if (past) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
        }
    }
    Box(
        Modifier
            .onSizeChanged { width = it.width }
            .then(if (floating()) Modifier.shadow(1.dp, CardShape).clip(CardShape) else Modifier)
            .semantics { customActions = listOf(CustomAccessibilityAction(label) { onToggle(current); true }) },
    ) {
        if (drag < 0f) {
            Row(
                Modifier.matchParentSize()
                    .background(if (armed) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End,
            ) {
                Text(
                    label,
                    color = if (armed) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        Box(
            Modifier
                .offset { IntOffset(drag.roundToInt(), 0) }
                .background(if (cards()) CardColor else MaterialTheme.colorScheme.surface)
                .draggable(
                    state = dragState,
                    orientation = Orientation.Horizontal,
                    enabled = !row.sending,
                    onDragStopped = {
                        if (armed) onToggle(current)
                        armed = false
                        animate(drag, 0f) { value, _ -> drag = value }
                    },
                ),
        ) { content() }
    }
}

/** How far, as a share of the row's width, a swipe must go to count. */
private const val SWIPE_THRESHOLD = 0.25f

/** The card's two lines and right column, shared by sessions and ephemerals (S1). */
@Composable
private fun CardContent(
    avatar: (@Composable () -> Unit)?,
    leading: (@Composable () -> Unit)?,
    title: String,
    bold: Boolean,
    titleColor: Color,
    time: String,
    timeAccent: Boolean,
    detail: String,
    detailColor: Color,
    trailing: @Composable () -> Unit,
    modifier: Modifier,
    divider: Boolean = false,
) {
    val cards = floating()
    val textPadding = if (LocalInThread.current) 9.dp else 14.dp
    val line = DividerLine
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (cards) 12.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        avatar?.invoke()
        // Airy rows: the hairline runs under the text only, from where the avatar ends (list-styles).
        Column(
            Modifier
                .weight(1f)
                .then(
                    if (cards) Modifier else Modifier
                        .drawBehind { if (divider) drawLine(line, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) }
                        .padding(vertical = textPadding),
                ),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                leading?.invoke()
                Text(
                    title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    time,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (timeAccent) FontWeight.SemiBold else null,
                    color = if (timeAccent) MaterialTheme.colorScheme.primary else DetailColor,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = detailColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                trailing()
            }
        }
    }
}

@Composable
private fun SessionCard(
    row: SessionRow,
    avatar: Boolean,
    showAgent: Boolean,
    title: String,
    pinned: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    divider: Boolean = false,
    /** The folder it is in, said while searching (session-folders S5). */
    folder: String? = null,
) {
    // The last message when the list shows it (S7); otherwise who answers and where.
    val you = stringResource(R.string.preview_you)
    val working = if (row.working) stringResource(R.string.session_working) else null
    val kindLabel = kindLabel()
    // Only while it listens, not once it is over (listen-sms S8).
    val listening = row.sms?.active == true
    val listeningMark = stringResource(R.string.sms_listen_mark)
    val detail = row.lastMessage?.let { previewLine(it, row.agentName, you, kindLabel) } ?: rowDetail(row.agentName, row.serverAlias, working, showAgent)
    CardContent(
        avatar = if (!avatar) null else ({
            val agent = AgentKey(row.serverId, row.agentId)
            if (listening) {
                BadgedAvatar(agent, row.agentName, SmsIcon, listeningMark, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary)
            } else {
                AgentAvatarOf(agent, row.agentName, avatarSize())
            }
        }),
        // The pinned inbox wears an inbox, not a pin: the pin is kept for a gesture of its own (S6).
        leading = if (pinned) ({
            Icon(InboxIcon, contentDescription = stringResource(R.string.inbox_pinned), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        }) else if (listening && !avatar) ({
            Icon(SmsIcon, contentDescription = listeningMark, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        }) else null,
        // Bold follows what the person asked for at once; the badge waits for the server.
        title = title,
        bold = row.shownUnread,
        titleColor = MaterialTheme.colorScheme.onSurface,
        time = shortTime(row.updatedAt),
        timeAccent = row.unread > 0,
        detail = inFolder(folder, detail),
        detailColor = when {
            row.working -> MaterialTheme.colorScheme.primary
            row.unread > 0 -> MaterialTheme.colorScheme.onSurface
            else -> DetailColor
        },
        trailing = {
            when {
                // The server has not confirmed the new read state yet: say so, do not guess it.
                row.confirming -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                row.unread > 0 -> Badge { Text(row.unread.toString()) }
            }
        },
        modifier = Modifier.combinedClickable(
            onLongClickLabel = onLongClick?.let { stringResource(R.string.session_options) },
            onLongClick = onLongClick,
            onClick = onClick,
        ),
        divider = divider,
    )
}

/** The agent's avatar with a small mark on its corner that says what kind of session it is. */
@Composable
private fun BadgedAvatar(agent: AgentKey, name: String, icon: ImageVector, label: String?, color: Color, content: Color) {
    Box {
        AgentAvatarOf(agent, name, avatarSize())
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .size(18.dp)
                .clip(CircleShape)
                .background(color)
                .border(1.5.dp, CardColor, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label, tint = content, modifier = Modifier.size(if (icon == MaskIcon) 13.dp else 10.dp))
        }
    }
}

/**
 * An ephemeral: with server avatars, the amber mask on the avatar (mockup Main); mixed with
 * the persistent sessions under server tabs, a darker card, grey text and a mask (S5).
 */
@Composable
private fun EphemeralCard(
    row: EphemeralRow,
    avatar: Boolean,
    showAgent: Boolean,
    dimmed: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    divider: Boolean = false,
    folder: String? = null,
) {
    val agent = rowDetail(row.agentName, row.serverAlias, working = null, showAgent)
    Box(
        Modifier
            .then(
                when {
                    !floating() -> Modifier.background(
                        when {
                            dimmed && !LocalInThread.current -> DimmedRowColor
                            cards() -> CardColor
                            else -> MaterialTheme.colorScheme.surface
                        },
                    )
                    dimmed -> Modifier.clip(CardShape).background(DimmedCardColor)
                    else -> Modifier.shadow(1.dp, CardShape).clip(CardShape).background(CardColor)
                },
            ),
    ) {
        CardContent(
            avatar = if (avatar) ({
                // The agent's avatar with a mask on its corner: kept on this device only.
                BadgedAvatar(AgentKey(row.serverId, row.agentId), row.agentName, MaskIcon, null, EphemeralAvatar, EphemeralAvatarContent)
            }) else null,
            leading = if (dimmed) ({
                Icon(MaskIcon, contentDescription = stringResource(R.string.ephemeral_mark), tint = DimmedDetail, modifier = Modifier.size(16.dp))
            }) else null,
            title = row.title ?: stringResource(R.string.ephemeral_untitled),
            bold = false,
            titleColor = if (dimmed) DimmedTitle else MaterialTheme.colorScheme.onSurface,
            time = shortTime(row.updatedAt),
            timeAccent = false,
            detail = inFolder(
                folder,
                row.lastMessage?.let { previewLine(it, row.agentName, stringResource(R.string.preview_you), kindLabel()) }
                    ?: stringResource(R.string.ephemeral_row_detail, agent),
            ),
            detailColor = if (dimmed) DimmedDetail else DetailColor,
            trailing = {},
            modifier = Modifier.combinedClickable(
                onLongClickLabel = stringResource(R.string.session_options),
                onLongClick = onLongClick,
                onClick = onClick,
            ),
            divider = divider,
        )
    }
}

/** A row's second line, with the folder it is in ahead of it when there is one to say. */
@Composable
private fun inFolder(folder: String?, detail: String) =
    folder?.let { stringResource(R.string.folder_in, it) + " · " + detail } ?: detail

/** Mockup "B · Tarjetas": cards on a tinted list, ephemerals darker under server tabs. */
internal val CardShape = RoundedCornerShape(18.dp)
private val ListTint = Color(0xFFF0F0F6)
internal val CardColor = Color.White
private val DimmedCardColor = Color(0xFFE6E5EC)

/** Mockup "A · Aire": flat rows on the surface, ephemerals on a grey band under server tabs. */
private val DimmedRowColor = Color(0xFFECEBF1)
private val DividerLine = Color(0xFFE7E6EE)

/** The list's look, set once for the whole list (list-styles). */
private val LocalListStyle = staticCompositionLocalOf { ListStyle.CARDS }

@Composable
internal fun cards() = LocalListStyle.current == ListStyle.CARDS

/** Inside a folder's thread, where rows are smaller and share the folder's own card (session-folders S7). */
internal val LocalInThread = staticCompositionLocalOf { false }

/** Rows that are cards of their own. */
@Composable
private fun floating() = cards() && !LocalInThread.current

/** Side margin of the list: cards float in from the edges, airy rows run edge to edge. */
@Composable
private fun gutter() = if (cards()) 12.dp else 0.dp

/** Start of a group label, lined up with the row content. */
@Composable
internal fun labelInset() = if (cards()) 4.dp else 16.dp

@Composable
internal fun avatarSize() = when {
    LocalInThread.current -> 34.dp
    cards() -> 44.dp
    else -> 48.dp
}

private val DimmedTitle = Color(0xFF55545E)
private val DimmedDetail = Color(0xFF62616C)
internal val DetailColor = Color(0xFF5B5C66)
private val SeparatorLine = Color(0xFFDEDDE6)
private val EphemeralAvatar = Color(0xFFFFE0A8)
private val EphemeralAvatarContent = Color(0xFF5A3F00)

private fun SessionFilter.label(): Int = when (this) {
    SessionFilter.ALL -> R.string.filter_all
    SessionFilter.PERSISTENT -> R.string.filter_persistent
    SessionFilter.EPHEMERAL -> R.string.filter_ephemeral
}

/** Time today, date otherwise; the raw text when the server sent something unexpected. */
internal fun shortTime(iso: String): String = runCatching {
    val local = OffsetDateTime.parse(iso).atZoneSameInstant(ZoneId.systemDefault())
    val formatter = if (local.toLocalDate() == LocalDate.now()) DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    else DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    local.format(formatter)
}.getOrDefault(iso)

/** Time today, date otherwise, for a moment kept on this device. */
internal fun shortTime(millis: Long): String {
    val local = java.time.Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    val formatter = if (local.toLocalDate() == LocalDate.now()) DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    else DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    return local.format(formatter)
}

/** A file kind's word in the app's language, for the last-message previews. */
@Composable
internal fun kindLabel(): (AttachmentKind) -> String {
    val resources = LocalResources.current
    return remember(resources) { { kind -> resources.getString(kind.labelRes) } }
}
