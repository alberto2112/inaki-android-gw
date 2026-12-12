package dev.inaki.app.ui.sessions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.inaki.app.R
import dev.inaki.core.servers.SessionDirectory
import dev.inaki.core.servers.SessionInstructions

/** Whether [draft] can be saved over the session's [current] instructions: changed and within the limit. */
internal fun canSaveInstructions(draft: String, current: String): Boolean {
    val trimmed = draft.trim()
    return trimmed.length <= SessionDirectory.MAX_INSTRUCTIONS && trimmed != current.trim()
}

/**
 * Edits a session's own instructions, from the chat's menu. [current] is null while they are
 * read (a spinner shows); saving an empty text removes them.
 */
@Composable
fun SessionInstructionsDialog(
    current: SessionInstructions?,
    busy: Boolean,
    onConfirm: (text: String) -> Unit,
    onDismiss: () -> Unit,
) {
    // Starts over once the instructions arrive (they are null while being read).
    var draft by rememberSaveable(current) { mutableStateOf(current?.text.orEmpty()) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.instructions_title)) },
        text = {
            if (current == null) {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                Editor(draft, { draft = it }, current.pending, busy)
            }
        },
        confirmButton = {
            when {
                busy -> CircularProgressIndicator(Modifier.size(24.dp))
                current != null -> TextButton(
                    onClick = { onConfirm(draft) },
                    enabled = canSaveInstructions(draft, current.text),
                ) {
                    Text(stringResource(R.string.rename_save))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun Editor(draft: String, onDraft: (String) -> Unit, pending: Boolean, busy: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.instructions_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (pending) {
            Text(
                stringResource(R.string.instructions_pending),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
        OutlinedTextField(
            value = draft,
            onValueChange = { if (it.length <= SessionDirectory.MAX_INSTRUCTIONS) onDraft(it) },
            label = { Text(stringResource(R.string.instructions_label)) },
            supportingText = {
                Text(stringResource(R.string.instructions_count, draft.length, SessionDirectory.MAX_INSTRUCTIONS))
            },
            minLines = 4,
            maxLines = 10,
            enabled = !busy,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
