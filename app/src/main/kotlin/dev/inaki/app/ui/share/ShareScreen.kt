package dev.inaki.app.ui.share

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.inaki.app.R
import dev.inaki.app.ui.agents.AgentAvatarOf
import dev.inaki.app.ui.chat.FileIcon
import dev.inaki.app.ui.common.InboxIcon
import dev.inaki.app.ui.library.AudioIcon
import dev.inaki.app.ui.library.PhotoIcon
import dev.inaki.app.ui.library.VideoIcon
import dev.inaki.app.ui.player.MiniPlayerStrip
import dev.inaki.app.ui.sessions.AgentTile
import dev.inaki.app.ui.sessions.ListEntry
import dev.inaki.app.ui.sessions.NewSessionChoice
import dev.inaki.app.ui.sessions.SessionRow
import dev.inaki.app.ui.sessions.TILE_AVATAR
import dev.inaki.app.ui.sessions.Tile
import dev.inaki.app.ui.sessions.TileGrid
import dev.inaki.app.ui.sessions.shortTime
import dev.inaki.app.ui.sessions.spoken
import dev.inaki.app.ui.theme.InakiTheme
import dev.inaki.core.devicetools.AgentKey
import java.util.Locale

/** With more agents than this, the last tile unfolds the rest. */
private const val MAX_AGENTS = 8

/** The newest sessions shown before asking for all of them. */
private const val RECENT = 5

/** The most thumbnails when several files are shared. */
private const val MAX_THUMBS = 3

/**
 * What was shared and where to leave it: a new session with an agent, on top, or one to go on
 * with. The bar below always says where it goes, takes a comment and sends; nothing is created
 * before that.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareScreen(viewModel: ShareViewModel, onClose: () -> Unit, onServers: () -> Unit, onOpened: (ShareTarget) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var allAgents by rememberSaveable { mutableStateOf(false) }
    var allSessions by rememberSaveable { mutableStateOf(false) }
    var inboxes by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.opened) { state.opened?.let(onOpened) }
    // Back closes the search; without one it gives up the share, like the close button.
    BackHandler { if (state.query != null) viewModel.setQuery(null) else onClose() }

    val nowhere = state.loaded && state.agents.isEmpty() && state.conversations.isEmpty() && state.sections.inbox.isEmpty() && state.query == null
    Scaffold(
        topBar = { Column {
            TopAppBar(
                title = { Text(stringResource(R.string.share_title)) },
                navigationIcon = {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cancel)) }
                },
            )
            MiniPlayerStrip()
        } },
        bottomBar = { if (!nowhere) SendBar(state, viewModel::setComment, viewModel::send) },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp)) {
            // The search leaves room for what it finds, over the keyboard.
            if (state.query == null) item { Shared(state) }
            if (nowhere) {
                item { NoTargets(onServers) }
                return@LazyColumn
            }
            if (state.query == null && state.agents.isNotEmpty()) {
                item { NewHeader(state.ephemeral, viewModel::setEphemeral) }
                item {
                    Agents(state, allAgents, onMore = { allAgents = true }) {
                        viewModel.select(ShareTarget.New(it.key.serverId, it.key.agentId, state.ephemeral))
                    }
                }
            }
            conversations(state, allSessions, onAll = { allSessions = true }, viewModel::setQuery, viewModel::select)
            if (state.query == null) inboxes(state, inboxes, onFold = { inboxes = !inboxes }, viewModel::select)
        }
    }
}

@Composable
private fun NoTargets(onServers: () -> Unit) {
    Column(Modifier.padding(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.new_session_no_targets))
        Button(onClick = onServers, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.open_servers)) }
    }
}

@Composable
private fun Header(text: String, action: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        action()
    }
}

@Composable
private fun NewHeader(ephemeral: Boolean, onEphemeral: (Boolean) -> Unit) {
    Header(stringResource(R.string.share_new_with)) {
        InakiTheme(ephemeral = ephemeral) {
            val colors = MaterialTheme.colorScheme
            FilterChip(
                selected = ephemeral,
                onClick = { onEphemeral(!ephemeral) },
                label = { Text(stringResource(R.string.new_session_ephemeral)) },
                leadingIcon = if (ephemeral) { { Icon(Icons.Filled.Check, contentDescription = null, Modifier.size(FilterChipDefaults.IconSize)) } } else null,
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = colors.surfaceVariant,
                    selectedLabelColor = colors.primary,
                    selectedLeadingIconColor = colors.primary,
                ),
            )
        }
    }
}

@Composable
private fun Agents(state: ShareState, all: Boolean, onMore: () -> Unit, onSelect: (NewSessionChoice) -> Unit) {
    val folded = !all && state.agents.size > MAX_AGENTS
    val shown = if (folded) state.agents.take(MAX_AGENTS - 1) else state.agents
    val chosen = (state.selected as? ShareTarget.New)?.let { AgentKey(it.serverId, it.agentId) }
    // The null at the end is the tile that unfolds the rest.
    TileGrid(if (folded) shown + null else shown) { choice, modifier ->
        if (choice == null) {
            val rest = state.agents.size - shown.size
            Tile(
                stringResource(R.string.share_more_agents),
                pluralStringResource(R.plurals.share_agent_count, rest, rest),
                modifier.clip(RowShape).clickable(role = Role.Button, onClick = onMore),
            ) {
                Mark(Modifier.size(TILE_AVATAR)) { Icon(Icons.Filled.Add, contentDescription = null) }
            }
        } else {
            val selected = choice.key == chosen
            val status = choice.status.spoken()
            AgentTile(
                choice,
                modifier.choice(selected) { onSelect(choice) }.semantics { status?.let { stateDescription = it } },
            )
        }
    }
}

private fun LazyListScope.conversations(
    state: ShareState,
    all: Boolean,
    onAll: () -> Unit,
    onQuery: (String?) -> Unit,
    onSelect: (ShareTarget) -> Unit,
) {
    val query = state.query
    if (state.conversations.isEmpty() && query == null) return
    item {
        Header(stringResource(R.string.share_continue)) {
            IconButton(onClick = { onQuery(if (query == null) "" else null) }) {
                Icon(
                    if (query == null) Icons.Filled.Search else Icons.Filled.Close,
                    contentDescription = stringResource(if (query == null) R.string.search_open else R.string.search_close),
                )
            }
        }
    }
    if (query != null) {
        item {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocus() }
            OutlinedTextField(
                value = query,
                onValueChange = onQuery,
                placeholder = { Text(stringResource(R.string.sessions_search)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).focusRequester(focus),
            )
        }
        if (state.conversations.isEmpty()) item { Text(stringResource(R.string.sessions_empty_search), Modifier.padding(vertical = 16.dp)) }
    }
    val folded = !all && query.isNullOrBlank() && state.conversations.size > RECENT
    items(if (folded) state.conversations.take(RECENT) else state.conversations) { entry ->
        when (entry) {
            is ListEntry.Persistent -> entry.row.let { row ->
                val target = ShareTarget.Session(row.serverId, row.sessionId, row.title)
                val agent = state.agentLabel(row.agentName, row.serverAlias)
                Destination(
                    AgentKey(row.serverId, row.agentId),
                    row.agentName,
                    row.title ?: stringResource(R.string.session_untitled),
                    "$agent · ${shortTime(row.updatedAt)}",
                    selected = state.selected == target,
                ) { onSelect(target) }
            }
            is ListEntry.Temporary -> entry.row.let { row ->
                val target = ShareTarget.Ephemeral(row.serverId, row.ephId)
                val agent = state.agentLabel(row.agentName, row.serverAlias)
                Destination(
                    AgentKey(row.serverId, row.agentId),
                    row.agentName,
                    row.title ?: stringResource(R.string.ephemeral_untitled),
                    "$agent · ${shortTime(row.updatedAt)}",
                    selected = state.selected == target,
                    ephemeral = true,
                ) { onSelect(target) }
            }
        }
    }
    if (folded) {
        item {
            TextButton(onClick = onAll, modifier = Modifier.padding(start = 42.dp)) {
                Text(stringResource(R.string.share_see_all, state.conversations.size))
            }
        }
    }
}

/** The inboxes, folded in one row; a single one needs no folding. */
private fun LazyListScope.inboxes(state: ShareState, unfolded: Boolean, onFold: () -> Unit, onSelect: (ShareTarget) -> Unit) {
    val rows = state.sections.inbox
    if (rows.size > 1) {
        item {
            val label = stringResource(if (unfolded) R.string.inbox_fold else R.string.inbox_unfold)
            Line(Modifier.clip(RowShape).clickable(onClickLabel = label, role = Role.Button, onClick = onFold)) {
                Mark(Modifier.size(40.dp)) { Icon(InboxIcon, contentDescription = null, Modifier.size(20.dp)) }
                Lines(stringResource(R.string.share_inboxes), pluralStringResource(R.plurals.share_agent_count, rows.size, rows.size), Modifier.weight(1f))
                Icon(if (unfolded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, contentDescription = null)
            }
        }
    }
    if (rows.size == 1 || unfolded) {
        items(rows) { row ->
            val target = row.target()
            val agent = state.agentLabel(row.agentName, row.serverAlias)
            Destination(
                AgentKey(row.serverId, row.agentId),
                row.agentName,
                stringResource(R.string.share_inbox_of, agent),
                // The server, unless the title already tells it.
                row.serverAlias?.takeIf { agent == row.agentName } ?: stringResource(R.string.share_inbox_detail),
                selected = state.selected == target,
            ) { onSelect(target) }
        }
    }
}

private fun SessionRow.target() = ShareTarget.Session(serverId, sessionId, title)

/** The agent's name, with its server when another agent has the same one. */
private fun ShareState.agentLabel(name: String, serverAlias: String?): String =
    if (agents.count { it.name == name } > 1) listOfNotNull(name, serverAlias).joinToString(" · ") else name

private val RowShape = RoundedCornerShape(16.dp)

/** One of the places to choose from, tinted once chosen. */
@Composable
private fun Modifier.choice(selected: Boolean, onSelect: () -> Unit): Modifier =
    clip(RowShape)
        .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
        .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RowShape) else Modifier)
        .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)

@Composable
private fun Destination(key: AgentKey, agent: String, title: String, detail: String, selected: Boolean, ephemeral: Boolean = false, onSelect: () -> Unit) {
    Line(Modifier.choice(selected, onSelect)) {
        AgentAvatarOf(key, agent, 40.dp)
        Lines(title, detail, Modifier.weight(1f))
        if (ephemeral) {
            InakiTheme(ephemeral = true) {
                Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.primary) {
                    Text(
                        stringResource(R.string.new_session_ephemeral),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        }
        if (selected) Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun Line(modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        content = content,
    )
}

@Composable
private fun Lines(title: String, detail: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A round quiet mark where an avatar would be. */
@Composable
private fun Mark(modifier: Modifier, icon: @Composable () -> Unit) {
    Surface(modifier, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHighest, contentColor = MaterialTheme.colorScheme.onSurfaceVariant) {
        Box(contentAlignment = Alignment.Center) { icon() }
    }
}

/** Where it goes, in words: its name and what it is. */
private data class Going(val key: AgentKey, val agent: String, val name: String, val detail: String, val ephemeral: Boolean)

@Composable
private fun ShareState.going(): Going? = when (val target = selected) {
    null -> null
    is ShareTarget.New -> {
        val agent = agents.firstOrNull { it.key == AgentKey(target.serverId, target.agentId) }
        val name = agent?.name ?: target.agentId
        Going(
            AgentKey(target.serverId, target.agentId),
            name,
            agentLabel(name, agent?.serverAlias),
            stringResource(if (target.ephemeral) R.string.share_destination_new_ephemeral else R.string.share_destination_new),
            target.ephemeral,
        )
    }
    is ShareTarget.Session -> {
        val inbox = sections.inbox.firstOrNull { it.serverId == target.serverId && it.sessionId == target.sessionId }
        val row = inbox ?: sections.persistent.firstOrNull { it.serverId == target.serverId && it.sessionId == target.sessionId }
        row?.let {
            val agent = agentLabel(it.agentName, it.serverAlias)
            Going(
                AgentKey(it.serverId, it.agentId),
                it.agentName,
                if (inbox != null) stringResource(R.string.share_inbox_of, agent) else it.title ?: stringResource(R.string.session_untitled),
                if (inbox != null) stringResource(R.string.chat_kind_inbox) else agent,
                ephemeral = false,
            )
        }
    }
    is ShareTarget.Ephemeral -> sections.ephemeral.firstOrNull { it.serverId == target.serverId && it.ephId == target.ephId }?.let {
        Going(AgentKey(it.serverId, it.agentId), it.agentName, it.title ?: stringResource(R.string.ephemeral_untitled), agentLabel(it.agentName, it.serverAlias), ephemeral = true)
    }
}

/** Always in sight: where it goes, the comment and Send, dark when it goes to an ephemeral. */
@Composable
private fun SendBar(state: ShareState, onComment: (String) -> Unit, onSend: () -> Unit) {
    val going = state.going()
    InakiTheme(ephemeral = going?.ephemeral == true) {
        val colors = MaterialTheme.colorScheme
        Surface(color = if (going?.ephemeral == true) colors.surface else colors.surfaceContainer, contentColor = colors.onSurface) {
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.createFailed) {
                    Text(
                        stringResource(R.string.new_session_failed),
                        color = colors.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                Row(
                    Modifier.heightIn(min = 24.dp).padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    going?.let { AgentAvatarOf(it.key, it.agent, 24.dp) }
                    Text(
                        going?.let { destination(it) } ?: buildAnnotatedString { append(stringResource(R.string.share_choose)) },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextField(
                        value = state.comment,
                        onValueChange = onComment,
                        placeholder = { Text(stringResource(R.string.share_comment)) },
                        shape = RoundedCornerShape(24.dp),
                        maxLines = 4,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = colors.surfaceContainerHighest,
                            unfocusedContainerColor = colors.surfaceContainerHighest,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    FilledIconButton(onClick = onSend, enabled = state.canSend && going != null, modifier = Modifier.padding(bottom = 4.dp).size(48.dp)) {
                        if (state.busy) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.share_send))
                        }
                    }
                }
            }
        }
    }
}

/** "To Nova · new conversation", with the name standing out. */
@Composable
private fun destination(going: Going) = buildAnnotatedString {
    append(stringResource(R.string.share_destination, going.name, going.detail))
    val start = stringResource(R.string.share_destination).indexOf("%1\$s")
    addStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium), start, start + going.name.length)
}

/** What was shared, in one compact card for the files and one for the text. */
@Composable
private fun Shared(state: ShareState) {
    val content = state.content
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (content.files.isNotEmpty()) {
            val single = content.files.singleOrNull()
            val sizes = content.files.map { it.size }
            val size = if (null in sizes) null else readableSize(sizes.filterNotNull().sum())
            val detail = when {
                state.tooLarge.isNotEmpty() ->
                    stringResource(R.string.share_too_large, if (single != null) size.orEmpty() else state.tooLarge.joinToString(", "))
                single != null -> listOfNotNull(stringResource(single.kind()), size).joinToString(" · ")
                else -> size.orEmpty()
            }
            Preview(
                title = single?.name ?: pluralStringResource(R.plurals.share_file_count, content.files.size, content.files.size),
                detail = detail,
                wrong = state.tooLarge.isNotEmpty(),
            ) { content.files.take(MAX_THUMBS).forEach { FileThumb(it) } }
        }
        content.text?.trim()?.takeIf { it.isNotEmpty() }?.let { text ->
            val link = remember(text) { sharedLink(text) }
            if (link != null) {
                Preview(link.site, link.rest) { Thumb { Icon(LinkIcon, contentDescription = null) } }
            } else {
                Preview(null, text) { Thumb { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) } }
            }
        }
    }
}

@Composable
private fun Preview(title: String?, detail: String, wrong: Boolean = false, thumbs: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RowShape,
        color = if (wrong) colors.errorContainer else colors.surfaceContainer,
        contentColor = if (wrong) colors.onErrorContainer else colors.onSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            thumbs()
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                title?.let { Text(it, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                if (detail.isNotEmpty()) {
                    Text(
                        detail,
                        style = if (title == null) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
                        // A problem is read whole; the rest is only a reminder.
                        maxLines = if (wrong) Int.MAX_VALUE else if (title == null) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun Thumb(content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.size(44.dp), shape = RoundedCornerShape(10.dp), color = colors.surfaceContainerHighest, contentColor = colors.onSurfaceVariant) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

/** A photo's thumbnail, over the icon that stays if it cannot be read; an icon for the rest. */
@Composable
private fun FileThumb(file: SharedFile) = Thumb {
    val icon = when {
        file.mime.startsWith("image/") -> PhotoIcon
        file.mime.startsWith("video/") -> VideoIcon
        file.mime.startsWith("audio/") -> AudioIcon
        else -> FileIcon
    }
    Icon(icon, contentDescription = null)
    if (file.mime.startsWith("image/")) {
        AsyncImage(model = file.ref, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

private fun SharedFile.kind(): Int = when {
    mime.startsWith("image/") -> R.string.share_kind_photo
    mime.startsWith("video/") -> R.string.share_kind_video
    mime.startsWith("audio/") -> R.string.share_kind_audio
    else -> R.string.share_kind_file
}

/** "2,3 MB" in the device's locale. */
private fun readableSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024))
    bytes >= 1024 -> String.format(Locale.getDefault(), "%d KB", bytes / 1024)
    else -> "$bytes B"
}

/** Material's "link" glyph (Apache 2.0); the icon set the app ships does not include it. */
private val LinkIcon: ImageVector by lazy {
    ImageVector.Builder("Link", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            addPathNodes(
                "M3.9,12c0,-1.71 1.39,-3.1 3.1,-3.1h4V7H7c-2.76,0 -5,2.24 -5,5s2.24,5 5,5h4v-1.9H7c-1.71,0 -3.1,-1.39 -3.1,-3.1z" +
                    "M8,13h8v-2H8v2z" +
                    "M17,7h-4v1.9h4c1.71,0 3.1,1.39 3.1,3.1s-1.39,3.1 -3.1,3.1h-4V17h4c2.76,0 5,-2.24 5,-5s-2.24,-5 -5,-5z",
            ),
            fill = SolidColor(Color.Black),
        )
        .build()
}
