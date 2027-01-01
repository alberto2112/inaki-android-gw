package dev.inaki.app.ui.sessions

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.inaki.app.R
import dev.inaki.app.data.view.FolderStyle
import dev.inaki.app.ui.agents.AgentAvatarOf
import dev.inaki.app.ui.common.FolderIcon
import dev.inaki.core.devicetools.AgentKey

/**
 * A folder and, unfolded, its sessions, in the look chosen in Settings (session-folders S7).
 * [row] draws one session; the look only decides what goes around it.
 */
@Composable
internal fun FolderBlock(
    group: FolderGroup,
    style: FolderStyle,
    /** Outside an agent's tab, where saying which agents are inside adds something. */
    showAgents: Boolean,
    onToggle: () -> Unit,
    onMenu: () -> Unit,
    row: @Composable (entry: ListEntry, divider: Boolean) -> Unit,
) {
    val header = Modifier.combinedClickable(
        onClickLabel = stringResource(if (group.folded) R.string.folder_unfold else R.string.folder_fold),
        onLongClickLabel = stringResource(R.string.folder_options),
        onLongClick = onMenu,
        onClick = onToggle,
    )
    when (style) {
        FolderStyle.CARD -> CardFolder(group, showAgents, header, row)
        FolderStyle.HEADER -> HeaderFolder(group, header, row)
        FolderStyle.THREAD -> ThreadFolder(group, showAgents, header, row)
    }
}

/** Under the folders: hides those with nothing unread, or says how many are hidden and brings them back. */
@Composable
internal fun ReadFoldersLine(state: SessionsUiState, onToggle: () -> Unit) {
    val read = state.readFolders
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onToggle)
            .padding(horizontal = labelInset())
            .heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Chevron(state.readFoldersHidden, MaterialTheme.colorScheme.primary)
        Text(
            when {
                !state.readFoldersHidden -> stringResource(R.string.folders_hide_read)
                state.shownFolders.isEmpty() -> pluralStringResource(R.plurals.folders_hidden, read, read)
                else -> pluralStringResource(R.plurals.folders_hidden_more, read, read)
            },
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/** Its sessions, unfolding under the header. */
@Composable
private fun Sessions(group: FolderGroup, spacing: Dp, dividers: Boolean, modifier: Modifier = Modifier, row: @Composable (ListEntry, Boolean) -> Unit) {
    // Vertical only: the default outside a Column also scales from a corner.
    AnimatedVisibility(visible = !group.folded && group.entries.isNotEmpty(), enter = expandVertically(), exit = shrinkVertically()) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(spacing)) {
            group.entries.forEachIndexed { i, entry ->
                key(entry.listKey) { row(entry, dividers && i < group.entries.lastIndex) }
            }
        }
    }
}

@Composable
private fun CardFolder(group: FolderGroup, showAgents: Boolean, header: Modifier, row: @Composable (ListEntry, Boolean) -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        // Airy rows run edge to edge, so there the container brings its own margin.
        Modifier
            .then(if (cards()) Modifier else Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
            .fillMaxWidth()
            .clip(shape)
            .background(FolderTint),
    ) {
        FolderLine(
            group,
            detail = when {
                group.working -> countAndWorking(group)
                showAgents -> (listOf(folderCount(group)) + agentNames(group)).joinToString(" · ")
                else -> folderCount(group)
            },
            modifier = header.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
        ) { FolderMark(44.dp) }
        Sessions(
            group,
            spacing = if (cards()) 6.dp else 0.dp,
            dividers = true,
            modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 6.dp).clip(RoundedCornerShape(18.dp)),
            row = row,
        )
    }
}

@Composable
private fun HeaderFolder(group: FolderGroup, header: Modifier, row: @Composable (ListEntry, Boolean) -> Unit) {
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .then(header)
                .padding(horizontal = labelInset(), vertical = 4.dp)
                .heightIn(min = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(FolderIcon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    group.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (group.shownUnread) FontWeight.Bold else null,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Text(
                    if (group.folded && group.working) countAndWorking(group) else folderCount(group),
                    style = MaterialTheme.typography.labelMedium,
                    color = DetailColor,
                    maxLines = 1,
                )
                FolderBadge(group)
            }
            Chevron(group.folded)
        }
        Sessions(group, spacing = if (cards()) 8.dp else 0.dp, dividers = true, modifier = Modifier.padding(top = if (cards()) 4.dp else 0.dp), row = row)
    }
}

@Composable
private fun ThreadFolder(group: FolderGroup, showAgents: Boolean, header: Modifier, row: @Composable (ListEntry, Boolean) -> Unit) {
    val mark = avatarSize()
    val ground = if (cards()) CardColor else MaterialTheme.colorScheme.surface
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (cards()) Modifier.shadow(1.dp, CardShape).clip(CardShape) else Modifier)
            .background(ground),
    ) {
        FolderLine(group, detail = threadDetail(group), modifier = header.padding(horizontal = 16.dp, vertical = 12.dp)) {
            val agents = group.entries.map { it.agent }.distinct()
            if (showAgents && agents.isNotEmpty()) AgentsMark(agents, mark, ground) else FolderMark(mark)
        }
        // The thread comes down from the middle of the mark, and the sessions hang from it.
        Sessions(
            group,
            spacing = 0.dp,
            dividers = false,
            modifier = Modifier
                .padding(start = 16.dp + mark / 2 - 1.dp, bottom = 8.dp)
                .drawBehind {
                    drawLine(ThreadLine, Offset(1.dp.toPx(), 0f), Offset(1.dp.toPx(), size.height - 12.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
                }
                .padding(start = 4.dp),
        ) { entry, divider ->
            CompositionLocalProvider(LocalInThread provides true) { row(entry, divider) }
        }
    }
}

/** What a thread says under its name: folded, its newest unread session; unfolded, how many there are. */
@Composable
private fun threadDetail(group: FolderGroup): String {
    val headline = group.headline
    if (!group.folded || headline == null) return folderCount(group)
    if (group.working && !group.shownUnread) return countAndWorking(group)
    val you = stringResource(R.string.preview_you)
    val (title, last) = when (headline) {
        is ListEntry.Persistent -> (headline.row.title ?: stringResource(R.string.session_untitled)) to
            headline.row.lastMessage?.let { previewLine(it, headline.row.agentName, you, kindLabel()) }
        is ListEntry.Temporary -> (headline.row.title ?: stringResource(R.string.ephemeral_untitled)) to
            headline.row.lastMessage?.let { previewLine(it, headline.row.agentName, you, kindLabel()) }
    }
    val rest = last ?: if (group.entries.size < group.total) stringResource(R.string.folder_partial, group.entries.size, group.total) else null
    return listOfNotNull(title, rest).joinToString(" · ")
}

/** The folder's own row: mark, name, detail, unread total and chevron. */
@Composable
private fun FolderLine(group: FolderGroup, detail: String, modifier: Modifier, mark: @Composable () -> Unit) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        mark()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                group.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (group.shownUnread) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                detail,
                style = MaterialTheme.typography.bodyMedium,
                color = DetailColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FolderBadge(group)
            Chevron(group.folded)
        }
    }
}

/** The unread total, folded or not (session-folders S2); a dot when only a mark waits to be sent. */
@Composable
private fun FolderBadge(group: FolderGroup) {
    val count = group.unread
    if (count > 0) {
        val said = pluralStringResource(R.plurals.folder_unread, count, count)
        Badge(Modifier.semantics { contentDescription = said }) { Text(if (count > 99) "99+" else count.toString()) }
    } else if (group.shownUnread) {
        Badge()
    }
}

@Composable
private fun Chevron(folded: Boolean, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    val turn by animateFloatAsState(if (folded) -90f else 0f, label = "chevron")
    Icon(
        Icons.Default.KeyboardArrowDown,
        contentDescription = null,
        tint = tint,
        modifier = Modifier.size(20.dp).rotate(turn),
    )
}

@Composable
private fun FolderMark(size: Dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(14.dp)).background(FolderMarkColor), contentAlignment = Alignment.Center) {
        Icon(FolderIcon, contentDescription = null, tint = FolderMarkContent, modifier = Modifier.size(size / 2))
    }
}

/** The folder's agents in the room of one avatar: up to four, or three and how many more. */
@Composable
private fun AgentsMark(agents: List<Pair<AgentKey, String>>, size: Dp, ground: Color) {
    if (agents.size == 1) return AgentAvatarOf(agents[0].first, agents[0].second, size)
    if (agents.size == 2) {
        val mini = size * 0.64f
        Box(Modifier.size(size)) {
            AgentAvatarOf(agents[0].first, agents[0].second, mini)
            Box(Modifier.align(Alignment.BottomEnd).border(2.dp, ground, CircleShape).padding(1.dp)) {
                AgentAvatarOf(agents[1].first, agents[1].second, mini)
            }
        }
        return
    }
    val mini = (size - 2.dp) / 2
    val shown = if (agents.size > 4) agents.take(3) else agents
    Column(Modifier.size(size), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        (0..1).forEach { line ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally)) {
                shown.drop(line * 2).take(2).forEach { (key, name) -> AgentAvatarOf(key, name, mini) }
                if (line == 1 && agents.size > 4) {
                    Box(Modifier.size(mini).clip(CircleShape).background(FolderMarkColor), contentAlignment = Alignment.Center) {
                        Text("+${agents.size - 3}", color = FolderMarkContent, fontSize = 9.sp, lineHeight = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

/** "3 sessions", or "1 of 3 sessions" when the rest are in other tabs (session-folders S3). */
@Composable
private fun folderCount(group: FolderGroup): String = when {
    group.total == 0 -> stringResource(R.string.folder_empty)
    group.entries.size < group.total -> pluralStringResource(R.plurals.folder_sessions_partial, group.total, group.entries.size, group.total)
    else -> pluralStringResource(R.plurals.folder_sessions, group.total, group.total)
}

@Composable
private fun countAndWorking(group: FolderGroup) = folderCount(group) + " · " + stringResource(R.string.session_working)

private fun agentNames(group: FolderGroup): List<String> =
    group.entries.map { it.agent.second }.distinct().takeIf { it.isNotEmpty() }?.let { listOf(it.joinToString(", ")) }.orEmpty()

private val ListEntry.agent: Pair<AgentKey, String>
    get() = when (this) {
        is ListEntry.Persistent -> AgentKey(row.serverId, row.agentId) to row.agentName
        is ListEntry.Temporary -> AgentKey(row.serverId, row.agentId) to row.agentName
    }

private val FolderTint = Color(0xFFE3E8F8)
private val FolderMarkColor = Color(0xFFDAE2FF)
private val FolderMarkContent = Color(0xFF3B5BA9)
private val ThreadLine = Color(0xFFB9C6EC)
