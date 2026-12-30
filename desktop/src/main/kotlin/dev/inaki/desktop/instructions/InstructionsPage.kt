package dev.inaki.desktop.instructions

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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.instructions.InstructionsMode
import dev.inaki.app.ui.instructions.InstructionsNotice
import dev.inaki.app.ui.instructions.SessionInstructionsViewModel
import dev.inaki.core.servers.SessionDirectory
import dev.inaki.desktop.agents.PageHeader
import dev.inaki.desktop.chat.MarkdownText
import dev.inaki.desktop.resources.*
import org.jetbrains.compose.resources.stringResource

/** The instructions of one session: their Markdown, or how it reads. [onChanged] tells whether something is not saved. */
@Composable
internal fun InstructionsPage(instructions: SessionInstructionsViewModel, session: String, onChanged: (Boolean) -> Unit, onLeave: () -> Unit) {
    val state by instructions.state.collectAsState()
    val notices = remember { SnackbarHostState() }
    LaunchedEffect(state.leave) { if (state.leave) onLeave() }
    DisposableEffect(state.dirty) {
        onChanged(state.dirty)
        onDispose { onChanged(false) }
    }
    val notice = state.notice
    val said = notice?.text().orEmpty()
    LaunchedEffect(notice, said) {
        if (notice == null || said.isEmpty()) return@LaunchedEffect
        notices.showSnackbar(said)
        instructions.noticeShown()
    }

    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent {
            val saves = it.key == Key.S && it.isMetaPressed && it.type == KeyEventType.KeyDown
            if (saves) instructions.save()
            saves
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            PageHeader(stringResource(Res.string.instructions_title), session, instructions::back) {
                if (state.saving) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Button(onClick = instructions::save, enabled = state.canSave) { Text(stringResource(Res.string.form_save)) }
            }
            when {
                state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                state.loadFailed -> Column(Modifier.fillMaxSize(), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                    Text(stringResource(Res.string.instructions_load_failed), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = instructions::retry) { Text(stringResource(Res.string.chat_retry)) }
                }
                else -> {
                    PrimaryTabRow(state.mode.ordinal) {
                        InstructionsMode.entries.forEach { mode ->
                            val name = if (mode == InstructionsMode.EDIT) Res.string.instructions_edit else Res.string.instructions_preview
                            Tab(state.mode == mode, onClick = { instructions.setMode(mode) }, text = { Text(stringResource(name)) })
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        if (state.mode == InstructionsMode.EDIT) Editor(state.draft, instructions::setDraft, enabled = !state.saving) else Preview(state.draft)
                    }
                    HorizontalDivider()
                    Footer(state.draft.length, waiting = state.saved?.pending == true)
                }
            }
        }
        SnackbarHost(notices, Modifier.align(Alignment.BottomCenter))
    }
    if (state.confirmDiscard) {
        AlertDialog(
            onDismissRequest = instructions::keepEditing,
            title = { Text(stringResource(Res.string.instructions_discard_title)) },
            text = { Text(stringResource(Res.string.instructions_discard_body)) },
            confirmButton = { TextButton(onClick = instructions::discard) { Text(stringResource(Res.string.instructions_discard), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = instructions::keepEditing) { Text(stringResource(Res.string.instructions_keep_editing)) } },
        )
    }
}

@Composable
private fun Editor(text: String, onText: (String) -> Unit, enabled: Boolean) {
    val style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface)
    BasicTextField(
        text,
        onText,
        Modifier.fillMaxSize().padding(24.dp),
        enabled = enabled,
        textStyle = style,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        decorationBox = { field ->
            Box(Modifier.fillMaxSize()) {
                if (text.isEmpty()) Text(stringResource(Res.string.instructions_placeholder), style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
                field()
            }
        },
    )
}

@Composable
private fun Preview(text: String) = Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)) {
    if (text.isBlank()) Text(stringResource(Res.string.instructions_preview_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
    else SelectionContainer { MarkdownText(text, Modifier.widthIn(max = 720.dp)) }
}

@Composable
private fun Footer(length: Int, waiting: Boolean) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Text(
        stringResource(if (waiting) Res.string.instructions_pending else Res.string.instructions_hint),
        Modifier.weight(1f),
        style = MaterialTheme.typography.bodySmall,
        color = if (waiting) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text("$length/${SessionDirectory.MAX_INSTRUCTIONS}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun InstructionsNotice.text() = stringResource(
    when (this) {
        InstructionsNotice.SAVED -> Res.string.instructions_saved
        InstructionsNotice.QUEUED -> Res.string.instructions_queued
        InstructionsNotice.SAVE_FAILED -> Res.string.instructions_save_failed
    },
)
