package dev.inaki.desktop.sessions

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import dev.inaki.desktop.Question
import dev.inaki.desktop.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * Asks for a name, for a session, a folder or this device; the [current] one starts selected, so typing replaces it.
 * [refusal] says why a name cannot be, and [hint] what will happen with it. [usable] tells whether
 * it can be confirmed: by default, one that is not blank nor the [current] one.
 */
@Composable
internal fun NameDialog(
    title: String,
    label: String,
    confirm: String,
    current: String?,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    busy: Boolean = false,
    refusal: (String) -> String? = { null },
    hint: (String) -> String? = { null },
    max: Int = SessionDirectory.MAX_TITLE,
    usable: (String) -> Boolean = { canRename(it, current) },
) {
    var draft by remember { mutableStateOf(TextFieldValue(current.orEmpty(), TextRange(0, current.orEmpty().length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val refused = refusal(draft.text.trim())
    val told = refused ?: hint(draft.text.trim())
    val valid = usable(draft.text) && refused == null && !busy

    Question(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { if (it.text.length <= max) draft = it },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                enabled = !busy,
                label = { Text(label) },
                singleLine = true,
                isError = refused != null,
                supportingText = told?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (valid) onConfirm(draft.text) }),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(draft.text) }, enabled = valid) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(Res.string.cancel)) } },
    )
}
