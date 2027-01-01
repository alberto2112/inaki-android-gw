package dev.inaki.desktop.sessions

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.sessions.FolderGroup
import dev.inaki.app.ui.sessions.ListEntry
import dev.inaki.app.ui.sessions.ListMenu
import dev.inaki.app.ui.sessions.SessionsUiState
import dev.inaki.app.ui.sessions.SessionsViewModel
import dev.inaki.app.ui.sessions.readFolders
import dev.inaki.app.ui.sessions.shownFolders
import dev.inaki.desktop.Question
import dev.inaki.desktop.Unsent
import dev.inaki.desktop.chat.CloseIcon
import dev.inaki.desktop.chat.DownIcon
import dev.inaki.desktop.chat.glyph
import dev.inaki.desktop.resources.*
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

// Material glyphs (Apache 2.0).
internal val FolderIcon by lazy {
    glyph("Folder", "M10,4H4C2.9,4 2.01,4.9 2.01,6L2,18c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V8c0,-1.1 -0.9,-2 -2,-2h-8L10,4z")
}
private val AddIcon by lazy { glyph("Add", "M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z") }

/** Asks where to file a session: in one of the folders there are, or in the first one. */
internal fun SessionsViewModel.askFolder(entry: ListEntry, state: SessionsUiState) = openMenu(
    if (state.book.folders.isEmpty()) ListMenu.NewFolder(entry.folderItem) else ListMenu.Move(entry.folderItem, entry.title),
)

/** Behind what a dragged session would go to. */
@Composable
internal fun dropColor(target: Boolean): Color = if (target) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent

/**
 * A folder's own line. Folded it names its newest unread session, and tells what its sessions have [unsent].
 * It is the [target] while a session is dragged over it.
 */
@Composable
internal fun FolderItem(group: FolderGroup, first: Boolean, unsent: Unsent, target: Boolean, actions: SessionsViewModel) {
    val rename = stringResource(Res.string.folder_rename)
    val up = stringResource(Res.string.folder_up)
    val delete = stringResource(Res.string.folder_delete)
    ContextMenuArea(
        items = {
            listOfNotNull(
                ContextMenuItem(rename) { actions.openMenu(ListMenu.RenameFolder(group.id)) },
                if (first) null else ContextMenuItem(up) { actions.moveFolderUp(group.id) },
                ContextMenuItem(delete) { actions.openMenu(ListMenu.DeleteFolder(group.id)) },
            )
        },
    ) {
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(dropColor(target))
                .clickable(onClickLabel = stringResource(if (group.folded) Res.string.folder_unfold else Res.string.folder_fold)) { actions.toggleFolder(group) }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(FolderIcon, contentDescription = null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    group.name,
                    fontWeight = if (group.shownUnread) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    group.detail(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (group.folded) unsent.Notice()
            }
            FolderBadge(group)
            val turn by animateFloatAsState(if (group.folded) -90f else 0f, label = "chevron")
            Icon(DownIcon, contentDescription = null, Modifier.size(20.dp).rotate(turn), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun FolderGroup.detail(): String {
    val headline = headline ?: return stringResource(Res.string.folder_empty)
    val count = pluralStringResource(Res.plurals.folder_sessions, entries.size, entries.size)
    return when {
        !folded -> count
        working && !shownUnread -> count + " · " + stringResource(Res.string.session_working)
        else -> headline.name()
    }
}

/** The unread total, folded or not; a dot when only a mark says something is unread. */
@Composable
private fun FolderBadge(group: FolderGroup) {
    val count = group.unread
    if (count > 0) {
        val said = pluralStringResource(Res.plurals.folder_unread, count, count)
        Badge(Modifier.semantics { contentDescription = said }, containerColor = MaterialTheme.colorScheme.primary) {
            Text(if (count > 99) "99+" else "$count")
        }
    } else if (group.shownUnread) {
        Badge(containerColor = MaterialTheme.colorScheme.primary)
    }
}

/** Hangs a session from the line that comes down from its folder's icon. */
@Composable
internal fun Modifier.inThread(): Modifier {
    val line = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    return padding(start = 21.dp)
        .drawBehind { drawLine(line, Offset(1.dp.toPx(), 0f), Offset(1.dp.toPx(), size.height), 2.dp.toPx()) }
        .padding(start = 6.dp)
}

/** Under the folders: hides those with nothing unread, or says how many are hidden and brings them back. */
@Composable
internal fun ReadFoldersLine(state: SessionsUiState, onToggle: () -> Unit) {
    val read = state.readFolders
    val turn by animateFloatAsState(if (state.readFoldersHidden) -90f else 0f, label = "chevron")
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(DownIcon, contentDescription = null, Modifier.size(20.dp).rotate(turn), tint = MaterialTheme.colorScheme.primary)
        Text(
            when {
                !state.readFoldersHidden -> stringResource(Res.string.folders_hide_read)
                state.shownFolders.isEmpty() -> pluralStringResource(Res.plurals.folders_hidden, read, read)
                else -> pluralStringResource(Res.plurals.folders_hidden_more, read, read)
            },
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/** Between the folders and the sessions in none. It is the [target] while a session is dragged out of its folder. */
@Composable
internal fun ConversationsLine(target: Boolean) {
    Row(
        Modifier.fillMaxWidth()
            .padding(top = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(dropColor(target))
            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(Res.string.section_conversations),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider(Modifier.weight(1f))
    }
}

/** The dialog about folders that is open, if any. */
@Composable
internal fun FolderDialogs(state: SessionsUiState, actions: SessionsViewModel) {
    val close = actions::closeMenu
    fun folder(id: Long) = state.book.folders.firstOrNull { it.id == id }
    val exists = stringResource(Res.string.folder_exists)
    val existsGoes = stringResource(Res.string.folder_exists_goes)
    when (val menu = state.menu) {
        is ListMenu.Move -> MoveDialog(menu, state, actions)
        is ListMenu.NewFolder -> NameDialog(
            title = stringResource(Res.string.folder_new),
            label = stringResource(Res.string.folder_name),
            confirm = stringResource(Res.string.folder_create),
            current = null,
            onConfirm = { actions.createFolder(it, menu.item) },
            onDismiss = close,
            hint = { name -> existsGoes.takeIf { state.book.folders.any { it.name == name } } },
        )
        is ListMenu.RenameFolder -> folder(menu.folderId)?.let { folder ->
            NameDialog(
                title = stringResource(Res.string.folder_rename),
                label = stringResource(Res.string.folder_name),
                confirm = stringResource(Res.string.form_save),
                current = folder.name,
                onConfirm = { actions.renameFolder(folder.id, it) },
                onDismiss = close,
                refusal = { name -> exists.takeIf { state.book.folders.any { it.id != folder.id && it.name == name } } },
            )
        }
        is ListMenu.DeleteFolder -> folder(menu.folderId)?.let { folder ->
            Question(
                onDismissRequest = close,
                title = { Text(stringResource(Res.string.folder_delete_title, folder.name)) },
                text = { Text(stringResource(Res.string.folder_delete_detail)) },
                confirmButton = {
                    TextButton(onClick = { actions.deleteFolder(folder.id) }) {
                        Text(stringResource(Res.string.folder_delete), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = { TextButton(onClick = close) { Text(stringResource(Res.string.cancel)) } },
            )
        }
        // What the phone asks from a sheet is in the right-click menus here.
        is ListMenu.Session, is ListMenu.Folder, null -> Unit
    }
}

@Composable
private fun MoveDialog(menu: ListMenu.Move, state: SessionsUiState, actions: SessionsViewModel) {
    val current = state.book.folderOf(menu.item)?.id
    Question(
        onDismissRequest = actions::closeMenu,
        title = { Text(stringResource(Res.string.folder_move)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(menu.title?.takeIf { it.isNotBlank() } ?: stringResource(if (menu.item.ephemeral) Res.string.ephemeral_untitled else Res.string.session_untitled), Modifier.padding(bottom = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                state.book.folders.forEach { folder ->
                    val here = folder.id == current
                    Option(FolderIcon, folder.name, side = if (here) stringResource(Res.string.folder_current) else null) {
                        if (here) actions.closeMenu() else actions.moveTo(menu.item, folder.id)
                    }
                }
                if (current != null) Option(CloseIcon, stringResource(Res.string.folder_take_out)) { actions.moveTo(menu.item, null) }
                Option(AddIcon, stringResource(Res.string.folder_new)) { actions.openMenu(ListMenu.NewFolder(menu.item)) }
            }
        },
        confirmButton = { TextButton(onClick = actions::closeMenu) { Text(stringResource(Res.string.cancel)) } },
    )
}

@Composable
private fun Option(icon: ImageVector, label: String, side: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        side?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
    }
}
