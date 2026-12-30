package dev.inaki.desktop.sessions

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import dev.inaki.app.ui.sessions.canRename
import dev.inaki.core.servers.SessionDirectory
import dev.inaki.desktop.resources.*
import org.jetbrains.compose.resources.stringResource

/** Asks for a name, for a session or a folder; the [current] one starts selected, so typing replaces it. */
@Composable
internal fun NameDialog(
    title: String,
    label: String,
    confirm: String,
    current: String?,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    busy: Boolean = false,
) {
    var draft by remember { mutableStateOf(TextFieldValue(current.orEmpty(), TextRange(0, current.orEmpty().length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val valid = canRename(draft.text, current) && !busy

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { if (it.text.length <= SessionDirectory.MAX_TITLE) draft = it },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                enabled = !busy,
                label = { Text(label) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (valid) onConfirm(draft.text) }),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(draft.text) }, enabled = valid) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(Res.string.cancel)) } },
    )
}
