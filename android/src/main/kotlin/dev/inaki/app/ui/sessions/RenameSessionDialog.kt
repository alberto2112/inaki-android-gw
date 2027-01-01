package dev.inaki.app.ui.sessions

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import dev.inaki.app.R
import dev.inaki.core.servers.SessionDirectory

/**
 * Asks for a session's new title, from the chat's menu or a long press on its title. The
 * field starts with the current title selected, so typing replaces it.
 */
@Composable
fun RenameSessionDialog(
    current: String?,
    busy: Boolean,
    onConfirm: (title: String) -> Unit,
    onDismiss: () -> Unit,
) = NameDialog(
    title = stringResource(R.string.rename_title),
    label = stringResource(R.string.rename_label),
    confirm = stringResource(R.string.rename_save),
    current = current,
    busy = busy,
    onConfirm = onConfirm,
    onDismiss = onDismiss,
)

/**
 * Asks for a name, for a session, a folder or this device; [current] starts selected, so typing replaces it.
 * [refusal] says why a name cannot be, and [hint] what will happen with it. [usable] tells whether
 * it can be confirmed: by default, one that is not blank nor the [current] one.
 */
@Composable
internal fun NameDialog(
    title: String,
    label: String,
    confirm: String,
    current: String?,
    onConfirm: (name: String) -> Unit,
    onDismiss: () -> Unit,
    busy: Boolean = false,
    refusal: (String) -> String? = { null },
    hint: (String) -> String? = { null },
    max: Int = SessionDirectory.MAX_TITLE,
    usable: (String) -> Boolean = { canRename(it, current) },
) {
    val start = current.orEmpty()
    var draft by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(start, TextRange(0, start.length)))
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val refused = refusal(draft.text.trim())
    val told = refused ?: hint(draft.text.trim())
    val valid = usable(draft.text) && refused == null

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { if (it.text.length <= max) draft = it },
                label = { Text(label) },
                singleLine = true,
                isError = refused != null,
                supportingText = told?.let { { Text(it) } },
                enabled = !busy,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (valid && !busy) onConfirm(draft.text) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = {
            if (busy) {
                CircularProgressIndicator(Modifier.size(24.dp))
            } else {
                TextButton(onClick = { onConfirm(draft.text) }, enabled = valid) {
                    Text(confirm)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.cancel)) }
        },
    )
}
