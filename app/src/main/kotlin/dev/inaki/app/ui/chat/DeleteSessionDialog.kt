package dev.inaki.app.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.inaki.app.R

/**
 * The mockup's delete dialog (S4). It first asks plainly; when the server answers that there
 * are unlearned messages, it offers "Learn and delete", "Delete without learning" or cancel.
 */
@Composable
fun DeleteSessionDialog(
    title: String,
    agentName: String,
    dialog: DeleteDialog,
    working: Boolean,
    onConfirm: (consolidate: Boolean?) -> Unit,
    onDismiss: () -> Unit,
) {
    val danger = MaterialTheme.colorScheme.error
    AlertDialog(
        onDismissRequest = { if (!dialog.busy) onDismiss() },
        icon = { Icon(Icons.Filled.Delete, contentDescription = null, tint = danger) },
        title = { Text(stringResource(R.string.delete_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(stringResource(R.string.delete_body, title))
                dialog.pending?.let { pending ->
                    Notice(pluralStringResource(R.plurals.delete_unlearned, pending, pending, agentName), MaterialTheme.colorScheme.surfaceVariant)
                }
                if (working) Notice(stringResource(R.string.delete_working, agentName), Color(0xFFFFF4E0))
            }
        },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (dialog.busy) {
                    CircularProgressIndicator(Modifier.size(28.dp).align(Alignment.CenterHorizontally))
                } else if (dialog.pending == null) {
                    DangerButton(stringResource(R.string.delete_confirm)) { onConfirm(null) }
                } else {
                    DangerButton(stringResource(R.string.delete_learn)) { onConfirm(true) }
                    OutlinedButton(
                        onClick = { onConfirm(false) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = danger),
                        border = androidx.compose.foundation.BorderStroke(1.dp, danger),
                    ) { Text(stringResource(R.string.delete_no_learn)) }
                }
                TextButton(onClick = onDismiss, enabled = !dialog.busy, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.cancel))
                }
            }
        },
    )
}

@Composable
private fun DangerButton(label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
    ) { Text(label) }
}

@Composable
private fun Notice(text: String, background: Color) {
    Surface(shape = RoundedCornerShape(12.dp), color = background) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(text, style = MaterialTheme.typography.bodySmall, color = Color(0xFF1A1B21))
        }
    }
}
