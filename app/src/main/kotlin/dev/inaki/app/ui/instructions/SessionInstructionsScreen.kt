package dev.inaki.app.ui.instructions

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.inaki.app.R
import dev.inaki.app.ui.player.MiniPlayerStrip
import dev.inaki.app.ui.chat.MarkdownText
import dev.inaki.app.ui.common.DismissibleSnackbarHost
import dev.inaki.core.servers.SessionDirectory

/**
 * A session's own instructions in a full-screen Markdown editor: the raw text in a monospaced
 * font, or a preview of how it reads. Back asks before dropping unsaved changes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionInstructionsScreen(
    viewModel: SessionInstructionsViewModel,
    /** The session's title, shown under the screen's own. */
    sessionTitle: String,
    onLeave: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    BackHandler(onBack = viewModel::back)
    LaunchedEffect(state.leave) {
        if (state.leave) onLeave()
    }
    val noticeText = state.notice?.let { noticeMessage(it) }
    LaunchedEffect(state.notice) {
        if (noticeText != null) {
            snackbar.showSnackbar(noticeText)
            viewModel.noticeShown()
        }
    }

    Scaffold(
        topBar = { Column {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = viewModel::back) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                title = {
                    Column {
                        Text(
                            stringResource(R.string.instructions_title),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            sessionTitle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    if (state.saving) {
                        CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                    } else if (state.saved != null) {
                        TextButton(onClick = viewModel::save, enabled = state.canSave) {
                            Text(stringResource(R.string.rename_save))
                        }
                    }
                },
            )
            MiniPlayerStrip()
        } },
        snackbarHost = { DismissibleSnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().imePadding()) {
            when {
                state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                state.loadFailed -> LoadFailed(viewModel::retry)
                else -> {
                    PrimaryTabRow(selectedTabIndex = state.mode.ordinal) {
                        Tab(
                            selected = state.mode == InstructionsMode.EDIT,
                            onClick = { viewModel.setMode(InstructionsMode.EDIT) },
                            text = { Text(stringResource(R.string.instructions_edit)) },
                        )
                        Tab(
                            selected = state.mode == InstructionsMode.PREVIEW,
                            onClick = { viewModel.setMode(InstructionsMode.PREVIEW) },
                            text = { Text(stringResource(R.string.instructions_preview)) },
                        )
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when (state.mode) {
                            InstructionsMode.EDIT -> Editor(state.draft, viewModel::setDraft, enabled = !state.saving)
                            InstructionsMode.PREVIEW -> Preview(state.draft)
                        }
                    }
                    HorizontalDivider()
                    Footer(state.draft.length, pending = state.saved?.pending == true)
                }
            }
        }
    }

    if (state.confirmDiscard) {
        AlertDialog(
            onDismissRequest = viewModel::keepEditing,
            title = { Text(stringResource(R.string.instructions_discard_title)) },
            text = { Text(stringResource(R.string.instructions_discard_body)) },
            confirmButton = {
                TextButton(onClick = viewModel::discard) { Text(stringResource(R.string.instructions_discard)) }
            },
            dismissButton = {
                TextButton(onClick = viewModel::keepEditing) { Text(stringResource(R.string.instructions_keep_editing)) }
            },
        )
    }
}

/** The raw Markdown, monospaced, filling the screen like a text editor; it scrolls itself. */
@Composable
private fun Editor(draft: String, onDraft: (String) -> Unit, enabled: Boolean) {
    val style = MaterialTheme.typography.bodyMedium.copy(
        fontFamily = FontFamily.Monospace,
        color = MaterialTheme.colorScheme.onSurface,
    )
    BasicTextField(
        value = draft,
        onValueChange = onDraft,
        enabled = enabled,
        textStyle = style,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = Modifier.fillMaxSize().padding(16.dp),
        decorationBox = { field ->
            Box(Modifier.fillMaxSize()) {
                if (draft.isEmpty()) {
                    Text(
                        stringResource(R.string.instructions_placeholder),
                        style = style.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
                    )
                }
                field()
            }
        },
    )
}

/** How the instructions read, rendered like an agent's answer in the chat. */
@Composable
private fun Preview(draft: String) {
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        if (draft.isBlank()) {
            Text(
                stringResource(R.string.instructions_preview_empty),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            MarkdownText(draft)
        }
    }
}

@Composable
private fun Footer(length: Int, pending: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(if (pending) R.string.instructions_pending else R.string.instructions_hint),
            style = MaterialTheme.typography.bodySmall,
            color = if (pending) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            stringResource(R.string.instructions_count, length, SessionDirectory.MAX_INSTRUCTIONS),
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LoadFailed(onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.chat_instructions_load_failed),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onRetry) { Text(stringResource(R.string.instructions_retry)) }
    }
}

@Composable
private fun noticeMessage(notice: InstructionsNotice): String = when (notice) {
    InstructionsNotice.SAVED -> stringResource(R.string.instructions_saved)
    InstructionsNotice.QUEUED -> stringResource(R.string.chat_instructions_queued)
    InstructionsNotice.SAVE_FAILED -> stringResource(R.string.chat_instructions_save_failed)
}
