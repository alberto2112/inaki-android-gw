package dev.inaki.desktop.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.chat.ChatState
import dev.inaki.app.ui.chat.SlashCommand
import dev.inaki.app.ui.chat.SlashCommands
import dev.inaki.desktop.isCommandPressed
import dev.inaki.desktop.resources.*
import dev.inaki.desktop.voice.MicIcon
import dev.inaki.desktop.voice.VoiceBar
import dev.inaki.desktop.voice.VoiceNote
import dev.inaki.desktop.voice.VoicePhase
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Where the message is written, with the files of [picking]: Enter sends it, Shift+Enter starts
 * another line. A [voice] note takes its place while it is recorded. [onPaste] says whether what was copied are files, which it takes.
 * A message already sent can be written again in it: only its text, until it is sent or left with Escape.
 */
@Composable
internal fun Composer(
    state: ChatState,
    chat: Talk,
    agent: String,
    picking: Picking,
    voice: VoiceNote,
    onSent: () -> Unit,
    onAttach: () -> Unit,
    onPaste: () -> Boolean,
    modifier: Modifier = Modifier,
    hint: StringResource = Res.string.chat_message_hint,
) {
    var typed by remember { mutableStateOf(state.draft.atEnd()) }
    val focus = remember { FocusRequester() }
    fun type(value: TextFieldValue) {
        chat.setDraft(value.text)
        typed = value
    }
    // The draft also changes on its own: the saved one is read, or a message the server refused comes back.
    fun follow() {
        val draft = chat.draft
        if (draft != typed.text) typed = draft.atEnd()
    }
    val rewind = state.rewind
    // Taken out of the queue; before that, the box still has what was being written.
    val edit = state.edit?.takeIf { it.open }
    val correcting = rewind != null || edit != null
    val saving = rewind?.sending == true || edit?.saving == true
    fun leave() = if (rewind != null) chat.cancelRewind() else chat.cancelEdit()
    fun send() {
        if (correcting) {
            if (saving || typed.text.isBlank()) return
            onSent()
            return chat.send()
        }
        if (typed.text.isBlank() && picking.files.isEmpty()) return
        if (!picking.fit()) return
        onSent()
        if (picking.files.isEmpty()) {
            chat.send()
        } else {
            chat.sendShared(typed.text, picking.take())
            chat.setDraft("")
        }
        follow()
    }
    // With any change, not only of the draft: a message refused before this is drawn again leaves the
    // draft as it was seen last, with the box already empty.
    LaunchedEffect(state) { follow() }
    fun sendVoice() {
        val note = voice.take() ?: return
        onSent()
        chat.sendVoice(note)
    }
    val recording = voice.phase != VoicePhase.IDLE
    val something = typed.text.isNotBlank() || (picking.files.isNotEmpty() && !correcting)
    // Not over what is being written: the Enter of a message would send it.
    LaunchedEffect(voice.returned.size, recording, something, correcting) { if (!recording && !something && !correcting) voice.restore() }
    // Also once a file is added: what is left is to write about it, or to send it.
    LaunchedEffect(picking.files.size, recording, correcting) { if (!recording) focus.requestFocus() }

    // The text whose commands were closed with Escape.
    var closed by remember { mutableStateOf<String?>(null) }
    val commands = if (recording || typed.text == closed) emptyList() else SlashCommands.suggestions(typed.text, state.commands)
    var marked by remember(commands) { mutableIntStateOf(0) }
    fun choose(command: SlashCommand) {
        type("${command.name} ".atEnd())
        focus.requestFocus()
    }
    /** What a key does with the list of commands open, or while a message is written again. */
    fun handled(event: KeyEvent): Boolean {
        val listed = commands.isNotEmpty() && !event.isShiftPressed
        val act: () -> Unit = when {
            // An accent or a word still being composed has the keys.
            typed.composition != null -> return false
            listed && event.key == Key.DirectionDown -> ({ marked = (marked + 1) % commands.size })
            listed && event.key == Key.DirectionUp -> ({ marked = (marked + commands.size - 1) % commands.size })
            listed && (event.key == Key.Enter || event.key == Key.NumPadEnter || event.key == Key.Tab) -> ({ choose(commands[marked]) })
            event.key != Key.Escape -> return false
            commands.isNotEmpty() -> ({ closed = typed.text })
            correcting -> ::leave
            else -> return false
        }
        if (event.type == KeyEventType.KeyDown) act()
        return true
    }

    Column(
        modifier.widthIn(max = 808.dp).fillMaxWidth().padding(start = 12.dp, end = 24.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (commands.isNotEmpty()) CommandList(commands, marked, onChoose = ::choose, Modifier.padding(start = 12.dp))
        if (correcting) {
            // Away from Send: a hurried click must not mix them up.
            Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = ::leave, enabled = !saving) { Text(stringResource(Res.string.cancel)) }
                val erased = state.rewindCount()
                Text(
                    if (rewind != null) pluralStringResource(Res.plurals.chat_rewind_erases, erased, erased) else stringResource(Res.string.chat_editing_queued),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            PickedRow(picking, Modifier.padding(start = 12.dp))
        }
        DevicesInUse(state.devices, Modifier.padding(start = 12.dp))
        if (recording) VoiceBar(voice, onSend = ::sendVoice) else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!correcting) Row {
                IconButton(onClick = onAttach) { Icon(AttachIcon, contentDescription = stringResource(Res.string.chat_attach)) }
                DevicesButton(state.devices, agent, onOpen = chat::refreshDevices, onChoose = chat::chooseDevice)
            }
            OutlinedTextField(
                value = typed,
                onValueChange = ::type,
                modifier = Modifier.weight(1f).focusRequester(focus).onPreviewKeyEvent { event ->
                    when {
                        handled(event) -> true
                        event.pastes -> event.type == KeyEventType.KeyDown && !correcting && onPaste()
                        event.key != Key.Enter && event.key != Key.NumPadEnter -> false
                        // An accent or a word still being composed: Enter accepts it.
                        typed.composition != null -> false
                        event.type != KeyEventType.KeyDown -> true
                        else -> {
                            if (event.isShiftPressed) type(typed.withNewLine()) else send()
                            true
                        }
                    }
                },
                readOnly = saving,
                placeholder = { Text(stringResource(hint)) },
                maxLines = 10,
            )
            val turn = state.turn
            // One that is being taken out of the queue will need the box.
            if (!something && !correcting && state.edit == null) {
                IconButton(onClick = voice::record) { Icon(MicIcon, contentDescription = stringResource(Res.string.voice_record)) }
            }
            if (turn != null && !something && !correcting) {
                Button(onClick = chat::stop, enabled = !turn.stopping) { Text(stringResource(Res.string.chat_stop)) }
            } else {
                Button(onClick = ::send, enabled = something && !saving) { Text(stringResource(Res.string.chat_send)) }
            }
        }
    }
}

/** Cmd+V on the Mac, Ctrl+V on the rest. */
private val KeyEvent.pastes get() = key == Key.V && !isShiftPressed && !isAltPressed && isCommandPressed

private fun String.atEnd() = TextFieldValue(this, TextRange(length))

/** A line break where the cursor is, in place of what was selected. */
private fun TextFieldValue.withNewLine() =
    TextFieldValue(text.replaceRange(selection.min, selection.max, "\n"), TextRange(selection.min + 1))
