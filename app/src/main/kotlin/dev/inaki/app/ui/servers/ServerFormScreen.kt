package dev.inaki.app.ui.servers

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.inaki.app.R
import dev.inaki.app.ui.common.color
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
    var avatarSheet by rememberSaveable { mutableStateOf(false) }
    var photoUnreadable by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val photo = withContext(Dispatchers.IO) { squareAvatarJpeg(context, uri) }
            photoUnreadable = photo == null
            if (photo != null) viewModel.setAvatarPhoto(photo)
        }
    }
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
            AvatarHeader(state, onChange = { avatarSheet = true })
            if (photoUnreadable) {
                Text(
                    stringResource(R.string.avatar_unreadable),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
            }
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
                TestButton(state, onClick = viewModel::check)
            }
            if (state.id != null) {
                OutlinedButton(
                    onClick = { askRemove = true },
                    enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text(stringResource(R.string.form_remove))
                }
            }
        }
    }

    if (avatarSheet) {
        AvatarSheet(
            state = state,
            onPickPhoto = {
                avatarSheet = false
                pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onRemovePhoto = { avatarSheet = false; photoUnreadable = false; viewModel.removeAvatarPhoto() },
            onColor = { color -> viewModel.setAvatarColor(color) },
            onDismiss = { avatarSheet = false },
        )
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

/** The server's avatar like a profile card: tap it to change the photo or color. */
@Composable
private fun AvatarHeader(state: ServerFormState, onChange: () -> Unit) {
    val description = stringResource(R.string.avatar_change)
    Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // Not clipped as a whole: the pencil sits on the corner, outside the circle. One node for TalkBack.
        Box(Modifier.clearAndSetSemantics { contentDescription = description; role = Role.Button; onClick(description) { onChange(); true } }) {
            ServerAvatarImage(
                state.id.orEmpty(), state.alias, state.avatarColor, state.avatarPhoto, 88.dp,
                Modifier.clip(CircleShape).clickable(onClick = onChange),
            )
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape)
                    .clickable(onClick = onChange),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(16.dp))
            }
        }
        if (state.alias.isNotBlank()) {
            Text(
                state.alias,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        if (state.url.isNotBlank()) {
            Text(
                state.url + state.port.takeIf { it.isNotBlank() }?.let { ":$it" }.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Photo from the gallery, or a color for the initial while there is no photo. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AvatarSheet(
    state: ServerFormState,
    onPickPhoto: () -> Unit,
    onRemovePhoto: () -> Unit,
    onColor: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.avatar_pick_photo)) },
                leadingContent = { Icon(Icons.Default.AccountCircle, contentDescription = null) },
                modifier = Modifier.clickable(onClick = onPickPhoto),
            )
            if (state.avatarPhoto != null) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.avatar_remove_photo), color = MaterialTheme.colorScheme.error) },
                    leadingContent = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                    modifier = Modifier.clickable(onClick = onRemovePhoto),
                )
            } else {
                Text(
                    stringResource(R.string.avatar_color),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                val current = state.avatarColor ?: defaultAvatarColor(state.id.orEmpty())
                FlowRow(
                    Modifier.padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AvatarPalette.forEachIndexed { i, (container, _) ->
                        val chosen = i == current
                        val label = stringResource(R.string.avatar_color_n, i + 1)
                        Box(
                            Modifier
                                .size(40.dp)
                                .border(if (chosen) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                .padding(if (chosen) 5.dp else 0.dp)
                                .background(container, CircleShape)
                                .clip(CircleShape)
                                .clickable(role = Role.RadioButton) { onColor(i) }
                                .semantics { contentDescription = label; selected = chosen },
                        )
                    }
                }
            }
        }
    }
}

/** "Test connection", with the result of the last test inside the button itself. */
@Composable
private fun TestButton(state: ServerFormState, onClick: () -> Unit) {
    val status = state.status
    val tone = status.tone()
    val testLabel = stringResource(R.string.form_test)
    val statusLabel = status?.let { stringResource(it.label()) }
    val testing = stringResource(R.string.form_testing)
    val description = when {
        state.checking -> testing
        statusLabel != null -> "$testLabel, $statusLabel"
        else -> testLabel
    }
    OutlinedButton(
        onClick = onClick,
        enabled = !state.busy,
        modifier = Modifier.fillMaxWidth().clearAndSetSemantics {
            contentDescription = description
            role = Role.Button
        },
        border = if (status != null && !state.checking) BorderStroke(1.dp, tone.color()) else ButtonDefaults.outlinedButtonBorder(!state.busy),
    ) {
        when {
            state.checking -> {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(testing, modifier = Modifier.padding(start = 8.dp))
            }
            else -> {
                Text(testLabel)
                if (statusLabel != null) {
                    Box(Modifier.padding(start = 10.dp, end = 6.dp).size(8.dp).background(tone.color(), CircleShape))
                    Text(statusLabel, color = tone.color())
                }
            }
        }
    }
}
