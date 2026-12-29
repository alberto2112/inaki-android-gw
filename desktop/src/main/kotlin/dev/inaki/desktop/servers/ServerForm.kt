package dev.inaki.desktop.servers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.servers.ServerFormState
import dev.inaki.app.ui.servers.ServerFormViewModel
import dev.inaki.core.tls.PairingCode
import dev.inaki.desktop.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The form with [text] pasted as its code. The text of a QR that says where the server is also fills
 * the address of a NEW server; one already saved is never moved by a code.
 */
fun ServerFormState.withCode(text: String): ServerFormState {
    val pasted = copy(code = text)
    val code = PairingCode.parse(text)
    val address = code?.address?.takeIf { id == null } ?: return pasted
    // An alias taken from an address follows it; one the person wrote stays.
    val ownAlias = alias.takeUnless { it.isBlank() || it == url.removePrefix("https://") }
    return pasted.copy(
        url = address,
        port = code.port?.toString().orEmpty(),
        alias = ownAlias ?: address.removePrefix("https://"),
    )
}

/** Adds or edits a server, and pairs it. Enter saves and Escape leaves. */
@Composable
fun ServerForm(viewModel: ServerFormViewModel, pairOnOpen: Boolean, onClose: () -> Unit) {
    val state by viewModel.state.collectAsState()
    var pairAgain by remember { mutableStateOf(pairOnOpen) }
    var askRemove by remember { mutableStateOf(false) }
    // Said as it was opened: saving gives a new server its id before the pairing ends.
    val adding = remember { state.id == null }
    val first = remember { FocusRequester() }
    // Leaving in the middle of a pairing could lose a token the server has just spent.
    val leave = { if (!state.busy) onClose() }

    LaunchedEffect(state.done) { if (state.done) onClose() }
    LaunchedEffect(Unit) { first.requestFocus() }

    @Composable
    fun Field(value: String, label: StringResource, hint: StringResource? = null, modifier: Modifier = Modifier, code: Boolean = false, onChange: (String) -> Unit) =
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            label = { Text(stringResource(label)) },
            placeholder = hint?.let { { Text(stringResource(it)) } },
            singleLine = true,
            enabled = !state.busy,
            textStyle = MaterialTheme.typography.bodyLarge.let { if (code) it.copy(fontFamily = FontFamily.Monospace) else it },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { viewModel.save() }),
            modifier = modifier.fillMaxWidth(),
        )

    Box(
        Modifier.fillMaxSize()
            .onKeyEvent { event -> (event.key == Key.Escape && event.type == KeyEventType.KeyDown).also { if (it) leave() } }
            .verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(Modifier.padding(24.dp).widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(if (adding) Res.string.form_add_title else Res.string.form_edit_title),
                style = MaterialTheme.typography.headlineSmall,
            )
            Field(state.alias, Res.string.form_alias, Res.string.form_alias_hint, Modifier.focusRequester(first)) { value ->
                viewModel.update { it.copy(alias = value) }
            }
            Field(state.url, Res.string.form_url, Res.string.form_url_hint) { value -> viewModel.update { it.copy(url = value) } }
            Field(state.port, Res.string.form_port) { value -> viewModel.update { it.copy(port = value.filter(Char::isDigit)) } }

            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            Text(stringResource(Res.string.form_pairing), style = MaterialTheme.typography.titleSmall)
            val pairing = state.pairing
            if (pairing != null && !pairAgain) {
                Text(stringResource(Res.string.server_paired_as, pairing.user.name, pairing.user.role))
                TextButton(onClick = { pairAgain = true }, enabled = !state.busy) { Text(stringResource(Res.string.form_pair_other)) }
            } else {
                Field(state.code, Res.string.form_code, Res.string.form_code_hint, code = true) { value -> viewModel.update { it.withCode(value) } }
            }

            state.problem?.let { Text(stringResource(it.message()), color = MaterialTheme.colorScheme.error) }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = viewModel::save, enabled = !state.busy) {
                    Text(stringResource(if (state.code.isBlank()) Res.string.form_save else Res.string.form_save_and_pair))
                }
                TextButton(onClick = leave, enabled = !state.busy) { Text(stringResource(Res.string.cancel)) }
                if (state.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }

            if (state.id != null) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                if (pairing != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = viewModel::check, enabled = !state.busy) {
                            Text(stringResource(if (state.checking) Res.string.form_testing else Res.string.form_test))
                        }
                        state.status?.let { StatusMark(it) }
                    }
                }
                TextButton(onClick = { askRemove = true }, enabled = !state.busy) {
                    Text(stringResource(Res.string.form_remove), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    state.confirmFingerprint?.let { fingerprint ->
        AlertDialog(
            onDismissRequest = viewModel::rejectFingerprint,
            title = { Text(stringResource(Res.string.fingerprint_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(Res.string.fingerprint_body))
                    SelectionContainer { Text(fingerprint, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleMedium) }
                }
            },
            confirmButton = { TextButton(onClick = viewModel::confirmFingerprint) { Text(stringResource(Res.string.fingerprint_match)) } },
            dismissButton = { TextButton(onClick = viewModel::rejectFingerprint) { Text(stringResource(Res.string.fingerprint_no_match)) } },
        )
    }

    if (askRemove) {
        AlertDialog(
            onDismissRequest = { askRemove = false },
            title = { Text(stringResource(Res.string.form_remove_title, state.alias)) },
            text = { Text(stringResource(Res.string.form_remove_body)) },
            confirmButton = {
                TextButton(onClick = { askRemove = false; viewModel.remove() }) {
                    Text(stringResource(Res.string.form_remove_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { askRemove = false }) { Text(stringResource(Res.string.cancel)) } },
        )
    }
}
