package dev.inaki.app.ui.sessions

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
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
import dev.inaki.app.ui.common.ConnectionColors
import dev.inaki.app.ui.common.DismissibleSnackbarHost
import dev.inaki.app.ui.common.ServersStatusButton
import dev.inaki.app.ui.common.Tone
import dev.inaki.app.ui.common.color
import dev.inaki.app.ui.common.detail
import dev.inaki.app.ui.common.label
import dev.inaki.app.ui.common.needsServers
import dev.inaki.app.ui.common.tone
import dev.inaki.app.ui.servers.ServerAvatarOf
import dev.inaki.core.servers.ServerStatus
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

/** Mockup "Main (Sesiones)": every server's sessions in one list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionsScreen(
    viewModel: SessionsViewModel,
    onOpen: (serverId: String, sessionId: String, title: String?) -> Unit,
    onOpenEphemeral: (serverId: String, ephId: String) -> Unit,
    onServers: () -> Unit,
    onSettings: (() -> Unit)? = null,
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
        if (state.createFailed) snackbar.showSnackbar(failed)
    }
    val unreadFailed = stringResource(R.string.unread_failed)
    LaunchedEffect(state.unreadFailed) {
        if (state.unreadFailed) snackbar.showSnackbar(unreadFailed)
    }
    val renameFailed = stringResource(R.string.chat_rename_failed)
    LaunchedEffect(state.renameFailed) {
        if (state.renameFailed) snackbar.showSnackbar(renameFailed)
    }
    state.renaming?.let { row ->
        RenameSessionDialog(
            current = row.title,
            busy = state.renameBusy,
            onConfirm = viewModel::confirmRename,
            onDismiss = viewModel::dismissRename,
        )
    }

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
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    IconButton(onClick = { if (state.searching) viewModel.closeSearch() else viewModel.openSearch() }) {
                        Icon(
                            if (state.searching) Icons.Default.Close else Icons.Default.Search,
                            contentDescription = stringResource(if (state.searching) R.string.search_close else R.string.search_open),
                        )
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
        },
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
                ServerTabs(state.tabs, state.selectedServer, onSelect = viewModel::selectServer, onMove = viewModel::moveServer)
            }
            PullToRefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = viewModel::refresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                SessionList(
                    state,
                    onOpen = { row -> onOpen(row.serverId, row.sessionId, row.title) },
                    onOpenEphemeral = { row -> onOpenEphemeral(row.serverId, row.ephId) },
                    onRename = viewModel::askRename,
                    onToggleUnread = viewModel::toggleUnread,
                )
            }
        }
    }

    if (sheetOpen) {
        NewSessionSheet(
            targets = state.targets,
            onCreate = { serverId, agentId, ephemeral ->
                if (ephemeral) viewModel.createEphemeral(serverId, agentId) else viewModel.create(serverId, agentId)
            },
            onDismiss = { sheetOpen = false },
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
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
 * A long press lifts a tab; dropping it elsewhere saves the new order.
 */
@Composable
private fun ServerTabs(tabs: List<ServerTab>, selected: String?, onSelect: (String) -> Unit, onMove: (String, Int) -> Unit) {
    val index = tabs.indexOfFirst { it.serverId == selected }.coerceAtLeast(0)
    val haptics = LocalHapticFeedback.current
    // Where each tab sits in the row (left edge, width), to tell which slot a dragged tab is over.
    val bounds = remember { mutableStateMapOf<String, Pair<Float, Float>>() }
    var dragging by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val currentTabs by rememberUpdatedState(tabs)
    val move by rememberUpdatedState(onMove)
    fun dropIndex(id: String): Int {
        val (left, width) = bounds[id] ?: return currentTabs.indexOfFirst { it.serverId == id }
        val center = left + width / 2 + dragOffset
        val others = currentTabs.filter { it.serverId != id }
        return others.count { other -> bounds[other.serverId]?.let { (l, w) -> l + w / 2 < center } ?: false }
    }
    ScrollableTabRow(selectedTabIndex = index, edgePadding = 16.dp) {
        tabs.forEachIndexed { i, tab ->
            val description = if (tab.unread) stringResource(R.string.tab_unread, tab.alias) else tab.alias
            val lifted = dragging == tab.serverId
            Tab(
                selected = i == index,
                onClick = { onSelect(tab.serverId) },
                modifier = Modifier
                    .onGloballyPositioned { bounds[tab.serverId] = it.positionInParent().x to it.size.width.toFloat() }
                    .zIndex(if (lifted) 1f else 0f)
                    .graphicsLayer {
                        translationX = if (lifted) dragOffset else 0f
                        if (lifted) {
                            scaleX = 1.05f
                            scaleY = 1.05f
                            alpha = 0.85f
                        }
                    }
                    .pointerInput(tab.serverId) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                dragging = tab.serverId
                                dragOffset = 0f
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                dragOffset += amount.x
                            },
                            onDragEnd = {
                                val to = dropIndex(tab.serverId)
                                dragging = null
                                dragOffset = 0f
                                move(tab.serverId, to)
                            },
                            onDragCancel = {
                                dragging = null
                                dragOffset = 0f
                            },
                        )
                    }
                    .semantics { contentDescription = description },
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        // The avatar, with the status as a dot on its corner, like a presence mark.
                        Box {
                            ServerAvatarOf(tab.serverId, tab.alias, 22.dp)
                            Box(
                                Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(9.dp)
                                    .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape)
                                    .background(tab.status.toneColor(), CircleShape),
                            )
                        }
                        Text(
                            tab.alias,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = if (tab.unread) FontWeight.Bold else null,
                        )
                        if (tab.unread) Badge()
                    }
                },
            )
        }
    }
}

@Composable
private fun ServerStatus?.toneColor(): Color = when (tone()) {
    Tone.GOOD -> ConnectionColors.connected
    Tone.BAD -> MaterialTheme.colorScheme.error
    Tone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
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
    onOpen: (SessionRow) -> Unit,
    onOpenEphemeral: (EphemeralRow) -> Unit,
    onRename: (SessionRow) -> Unit,
    onToggleUnread: (SessionRow) -> Unit,
) {
    val sections = state.sections
    LazyColumn(Modifier.fillMaxSize()) {
        if (sections.inbox.isEmpty() && sections.persistent.isEmpty() && sections.ephemeral.isEmpty()) {
            item {
                val empty = when {
                    state.filter == SessionFilter.EPHEMERAL -> R.string.ephemeral_empty
                    state.query.isNotBlank() -> R.string.sessions_empty_search
                    state.overall == OverallStatus.UNPAIRED -> R.string.sessions_unpaired
                    else -> R.string.sessions_empty
                }
                Text(
                    stringResource(empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp),
                )
            }
        }
        if (sections.inbox.isNotEmpty()) {
            item { SectionHeader(R.string.section_inbox) }
            items(sections.inbox, key = { "inbox/${it.serverId}/${it.sessionId}" }) { row ->
                SwipeToToggleUnread(row, onToggleUnread) {
                    SessionRowItem(row, state.serverAvatars, title = row.title ?: stringResource(R.string.inbox_title), onClick = { onOpen(row) })
                }
            }
        }
        if (sections.persistent.isNotEmpty()) {
            item { SectionHeader(R.string.section_persistent) }
            items(sections.persistent, key = { "${it.serverId}/${it.sessionId}" }) { row ->
                SwipeToToggleUnread(row, onToggleUnread) {
                    SessionRowItem(
                        row,
                        state.serverAvatars,
                        title = row.title ?: stringResource(R.string.session_untitled),
                        onClick = { onOpen(row) },
                        onLongClick = { onRename(row) },
                    )
                }
            }
        }
        if (sections.ephemeral.isNotEmpty()) {
            item { SectionHeader(R.string.section_ephemeral) }
            items(sections.ephemeral, key = { "eph/${it.serverId}/${it.ephId}" }) { row ->
                EphemeralRowItem(row, state.serverAvatars, onClick = { onOpenEphemeral(row) })
            }
        }
        item { Box(Modifier.size(88.dp)) } // room for the FAB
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
                .background(MaterialTheme.colorScheme.surface)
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

@Composable
private fun SectionHeader(text: Int) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun SessionRowItem(row: SessionRow, avatar: Boolean, title: String, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .combinedClickable(
                onLongClickLabel = onLongClick?.let { stringResource(R.string.chat_rename) },
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (avatar) ServerAvatarOf(row.serverId, row.serverAlias.orEmpty(), 40.dp)
        Column(Modifier.weight(1f)) {
            // Bold follows what the person asked for at once; the badge waits for the server.
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (row.shownUnread) FontWeight.Bold else null,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val detail = buildList {
                add(row.agentName)
                row.serverAlias?.let(::add)
                if (row.working) add(stringResource(R.string.session_working))
            }.joinToString(" · ")
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = if (row.working) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(shortTime(row.updatedAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when {
                // The server has not confirmed the new read state yet: say so, do not guess it.
                row.confirming -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                row.unread > 0 -> Badge { Text(row.unread.toString()) }
            }
        }
    }
}

/** Mockup Main: amber lock on the server avatar, "agent · not kept on the server". */
@Composable
private fun EphemeralRowItem(row: EphemeralRow, avatar: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // The server's avatar with a lock on its corner: kept on this device only.
        if (avatar) Box {
            ServerAvatarOf(row.serverId, row.serverAlias.orEmpty(), 40.dp)
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(EphemeralAvatar)
                    .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = EphemeralAvatarContent, modifier = Modifier.size(11.dp))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                row.title ?: stringResource(R.string.ephemeral_untitled),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val agent = listOfNotNull(row.agentName, row.serverAlias).joinToString(" · ")
            Text(
                stringResource(R.string.ephemeral_row_detail, agent),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(shortTime(row.updatedAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val EphemeralAvatar = Color(0xFFFFE0A8)
private val EphemeralAvatarContent = Color(0xFF5A3F00)

private fun SessionFilter.label(): Int = when (this) {
    SessionFilter.ALL -> R.string.filter_all
    SessionFilter.PERSISTENT -> R.string.filter_persistent
    SessionFilter.EPHEMERAL -> R.string.filter_ephemeral
}

/** Time today, date otherwise; the raw text when the server sent something unexpected. */
private fun shortTime(iso: String): String = runCatching {
    val local = OffsetDateTime.parse(iso).atZoneSameInstant(ZoneId.systemDefault())
    val formatter = if (local.toLocalDate() == LocalDate.now()) DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    else DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    local.format(formatter)
}.getOrDefault(iso)

/** Time today, date otherwise, for a moment kept on this device. */
private fun shortTime(millis: Long): String {
    val local = java.time.Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    val formatter = if (local.toLocalDate() == LocalDate.now()) DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    else DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    return local.format(formatter)
}
