package dev.inaki.app.ui.sessions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.inaki.app.R
import dev.inaki.app.ui.common.FolderIcon
import dev.inaki.app.ui.common.SmsIcon
import dev.inaki.app.ui.common.listeningState
import androidx.compose.ui.platform.LocalResources

/** The menu or dialog open over the sessions list, if any (session-folders S6). */
@Composable
internal fun ListMenus(state: SessionsUiState, viewModel: SessionsViewModel) {
    val close = viewModel::closeMenu
    fun folder(id: Long) = state.book.folders.firstOrNull { it.id == id }
    val exists = stringResource(R.string.folder_exists)
    val existsGoes = stringResource(R.string.folder_exists_goes)
    when (val menu = state.menu) {
        null -> Unit
        is ListMenu.Session -> Sheet(menu.title ?: untitled(menu.item.ephemeral), close) {
            Option(FolderIcon, stringResource(R.string.folder_move), side = state.book.folderOf(menu.item)?.name) {
                viewModel.openMenu(ListMenu.Move(menu.item, menu.title))
            }
            menu.row?.let { row ->
                // While the last mark is on its way another one would be dropped, as with the swipe.
                if (!row.sending) {
                    Option(Icons.Default.Email, stringResource(if (row.shownUnread) R.string.mark_read else R.string.mark_unread)) {
                        close()
                        viewModel.toggleUnread(row)
                    }
                }
                row.sms?.let { sms ->
                    Option(SmsIcon, stringResource(R.string.sms_listen_renew), detail = LocalResources.current.listeningState(sms)) { viewModel.renew(sms) }
                }
                Option(Icons.Default.Edit, stringResource(R.string.chat_rename)) {
                    close()
                    viewModel.askRename(row)
                }
            }
        }
        is ListMenu.Move -> Sheet(stringResource(R.string.folder_move), close, detail = menu.title ?: untitled(menu.item.ephemeral)) {
            val current = state.book.folderOf(menu.item)?.id
            state.book.folders.forEach { folder ->
                val here = folder.id == current
                Option(FolderIcon, folder.name, side = if (here) stringResource(R.string.folder_current) else null) {
                    if (here) close() else viewModel.moveTo(menu.item, folder.id)
                }
            }
            if (current != null) Option(Icons.Default.Close, stringResource(R.string.folder_take_out)) { viewModel.moveTo(menu.item, null) }
            Option(Icons.Default.Add, stringResource(R.string.folder_new), tint = MaterialTheme.colorScheme.primary) {
                viewModel.openMenu(ListMenu.NewFolder(menu.item))
            }
        }
        is ListMenu.NewFolder -> NameDialog(
            title = stringResource(R.string.folder_new),
            label = stringResource(R.string.folder_name),
            confirm = stringResource(R.string.folder_create),
            current = null,
            onConfirm = { viewModel.createFolder(it, menu.item) },
            onDismiss = close,
            hint = { name -> existsGoes.takeIf { state.book.folders.any { it.name == name } } },
        )
        is ListMenu.Folder -> folder(menu.folderId)?.let { folder ->
            val total = state.folders.firstOrNull { it.id == folder.id }?.total ?: 0
            Sheet(folder.name, close, detail = pluralStringResource(R.plurals.folder_total, total, total)) {
                Option(Icons.Default.Edit, stringResource(R.string.folder_rename)) { viewModel.openMenu(ListMenu.RenameFolder(folder.id)) }
                if (state.folderAbove(folder.id) != null) {
                    Option(Icons.Default.KeyboardArrowUp, stringResource(R.string.folder_up)) { viewModel.moveFolderUp(folder.id) }
                }
                Option(Icons.Default.Delete, stringResource(R.string.folder_delete), tint = MaterialTheme.colorScheme.error) {
                    viewModel.openMenu(ListMenu.DeleteFolder(folder.id))
                }
            }
        }
        is ListMenu.RenameFolder -> folder(menu.folderId)?.let { folder ->
            NameDialog(
                title = stringResource(R.string.folder_rename),
                label = stringResource(R.string.folder_name),
                confirm = stringResource(R.string.rename_save),
                current = folder.name,
                onConfirm = { viewModel.renameFolder(folder.id, it) },
                onDismiss = close,
                refusal = { name -> exists.takeIf { state.book.folders.any { it.id != folder.id && it.name == name } } },
            )
        }
        is ListMenu.DeleteFolder -> folder(menu.folderId)?.let { folder ->
            AlertDialog(
                onDismissRequest = close,
                title = { Text(stringResource(R.string.folder_delete_title, folder.name)) },
                text = { Text(stringResource(R.string.folder_delete_detail)) },
                confirmButton = {
                    TextButton(onClick = { viewModel.deleteFolder(folder.id) }) {
                        Text(stringResource(R.string.folder_delete), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }
}

@Composable
private fun untitled(ephemeral: Boolean) = stringResource(if (ephemeral) R.string.ephemeral_untitled else R.string.session_untitled)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(title: String, onDismiss: () -> Unit, detail: String? = null, options: @Composable () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                detail?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            options()
        }
    }
}

/** One line of a menu, with what it is set to now at the [side], or under its name as its [detail]. */
@Composable
private fun Option(
    icon: ImageVector,
    label: String,
    side: String? = null,
    detail: String? = null,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = detail?.let { { Text(it) } },
        leadingContent = { Icon(icon, contentDescription = null, tint = tint) },
        trailingContent = side?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 8.dp),
    )
}
