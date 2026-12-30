package dev.inaki.desktop.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.chat.DeleteDialog
import dev.inaki.desktop.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Asks before deleting the session. When the server answers that the agent has not learned all of
 * it yet, it asks again: to learn it first, or not.
 */
@Composable
internal fun DeleteSession(title: String, agent: String, dialog: DeleteDialog, working: Boolean, onConfirm: (consolidate: Boolean?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = { if (!dialog.busy) onDismiss() },
        title = { Text(stringResource(Res.string.delete_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(Res.string.delete_body, title))
                dialog.pending?.let { Text(pluralStringResource(Res.plurals.delete_unlearned, it, it, agent)) }
                if (working) Text(stringResource(Res.string.delete_working, agent))
            }
        },
        confirmButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (dialog.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                if (dialog.pending == null) {
                    Delete(Res.string.delete_confirm, !dialog.busy) { onConfirm(null) }
                } else {
                    Delete(Res.string.delete_no_learn, !dialog.busy) { onConfirm(false) }
                    Delete(Res.string.delete_learn, !dialog.busy) { onConfirm(true) }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !dialog.busy) { Text(stringResource(Res.string.cancel)) } },
    )
}

@Composable
private fun Delete(text: StringResource, enabled: Boolean, onClick: () -> Unit) = TextButton(onClick, enabled = enabled) {
    Text(stringResource(text), color = if (enabled) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}
