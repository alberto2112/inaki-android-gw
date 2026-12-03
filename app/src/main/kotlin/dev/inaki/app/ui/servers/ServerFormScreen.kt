package dev.inaki.app.ui.servers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.inaki.app.R
import dev.inaki.app.ui.common.StatusChip
import dev.inaki.app.ui.common.label
import dev.inaki.app.ui.common.message
import dev.inaki.app.ui.common.scanQr
import dev.inaki.app.ui.common.tone

/** Mockup "EditarServidor", also used to add a server and to pair it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerFormScreen(
    viewModel: ServerFormViewModel,
    scanOnOpen: Boolean,
    pairOnOpen: Boolean,
    onBack: () -> Unit,
    onDone: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var scanUnavailable by rememberSaveable { mutableStateOf(false) }
    var askRemove by rememberSaveable { mutableStateOf(false) }
    var pairAgain by rememberSaveable { mutableStateOf(pairOnOpen) }
    val scan = {
        scanQr(
            context,
            onCode = { code -> viewModel.update { it.copy(code = code.trim()) } },
            onUnavailable = { scanUnavailable = true },
        )
    }

    LaunchedEffect(state.done) { if (state.done) onDone() }
    LaunchedEffect(Unit) { if (scanOnOpen) scan() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (state.id == null) R.string.form_add_title else R.string.form_edit_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = state.alias,
                onValueChange = { value -> viewModel.update { it.copy(alias = value) } },
                label = { Text(stringResource(R.string.form_alias)) },
                placeholder = { Text(stringResource(R.string.form_alias_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.url,
                onValueChange = { value -> viewModel.update { it.copy(url = value) } },
                label = { Text(stringResource(R.string.form_url)) },
                placeholder = { Text(stringResource(R.string.form_url_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.port,
                onValueChange = { value -> viewModel.update { it.copy(port = value.filter(Char::isDigit)) } },
                label = { Text(stringResource(R.string.form_port)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )

            HorizontalDivider()
            Text(stringResource(R.string.form_pairing), style = MaterialTheme.typography.titleSmall)
            val pairing = state.pairing
            if (pairing != null && !pairAgain) {
                Text(stringResource(R.string.server_paired_as, pairing.user.name, pairing.user.role))
                TextButton(onClick = { pairAgain = true }) { Text(stringResource(R.string.form_pair_other)) }
            } else {
                OutlinedTextField(
                    value = state.code,
                    onValueChange = { value -> viewModel.update { it.copy(code = value) } },
                    label = { Text(stringResource(R.string.form_code)) },
                    placeholder = { Text(stringResource(R.string.form_code_hint)) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                    // A code, not prose: no autocorrect or suggestions rewriting it.
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Ascii,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(onClick = scan) { Text(stringResource(R.string.form_scan)) }
                if (scanUnavailable) Text(stringResource(R.string.form_scan_unavailable), style = MaterialTheme.typography.bodySmall)
            }

            state.problem?.let { Text(stringResource(it.message()), color = MaterialTheme.colorScheme.error) }

            Button(onClick = viewModel::save, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                if (state.busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text(stringResource(if (state.code.isBlank()) R.string.form_save else R.string.form_save_and_pair))
            }

            if (state.id != null && pairing != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = viewModel::check, enabled = !state.busy) { Text(stringResource(R.string.form_test)) }
                    state.status?.let { StatusChip(it.label(), it.tone()) }
                }
            }
            if (state.id != null) {
                TextButton(onClick = { askRemove = true }, enabled = !state.busy) {
                    Text(stringResource(R.string.form_remove), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    state.confirmFingerprint?.let { fingerprint ->
        AlertDialog(
            onDismissRequest = viewModel::rejectFingerprint,
            title = { Text(stringResource(R.string.fingerprint_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.fingerprint_body))
                    Text(fingerprint, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleMedium)
                }
            },
            confirmButton = { TextButton(onClick = viewModel::confirmFingerprint) { Text(stringResource(R.string.fingerprint_match)) } },
            dismissButton = { TextButton(onClick = viewModel::rejectFingerprint) { Text(stringResource(R.string.fingerprint_no_match)) } },
        )
    }

    if (askRemove) {
        AlertDialog(
            onDismissRequest = { askRemove = false },
            title = { Text(stringResource(R.string.form_remove_title, state.alias)) },
            text = { Text(stringResource(R.string.form_remove_body)) },
            confirmButton = {
                TextButton(onClick = { askRemove = false; viewModel.remove() }) {
                    Text(stringResource(R.string.form_remove_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { askRemove = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
