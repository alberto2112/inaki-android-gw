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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.chat.ChatState
import dev.inaki.app.ui.chat.ChatViewModel
import dev.inaki.desktop.mac.onMac
import dev.inaki.desktop.resources.*
import dev.inaki.desktop.voice.MicIcon
import dev.inaki.desktop.voice.VoiceBar
import dev.inaki.desktop.voice.VoiceNote
import dev.inaki.desktop.voice.VoicePhase
import org.jetbrains.compose.resources.stringResource

/**
 * Where the message is written, with the files of [picking]: Enter sends it, Shift+Enter starts
 * another line. A [voice] note takes its place while it is recorded. [onPaste] says whether what was copied are files, which it takes.
 */
@Composable
internal fun Composer(state: ChatState, chat: ChatViewModel, picking: Picking, voice: VoiceNote, onSent: () -> Unit, onAttach: () -> Unit, onPaste: () -> Boolean, modifier: Modifier = Modifier) {
    var typed by remember { mutableStateOf(state.draft.atEnd()) }
    val focus = remember { FocusRequester() }
    fun type(value: TextFieldValue) {
        typed = value
        chat.setDraft(value.text)
    }
    // The draft also changes on its own: the saved one is read, or a message the server refused comes back.
    fun follow() {
        val draft = chat.state.value.draft
        if (draft != typed.text) typed = draft.atEnd()
    }
    fun send() {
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
    LaunchedEffect(state.draft) { follow() }
    fun sendVoice() {
        val note = voice.take() ?: return
        onSent()
        chat.sendVoice(note)
    }
    val recording = voice.phase != VoicePhase.IDLE
    val something = typed.text.isNotBlank() || picking.files.isNotEmpty()
    // Not over what is being written: the Enter of a message would send it.
    LaunchedEffect(voice.returned.size, recording, something) { if (!recording && !something) voice.restore() }
    // Also once a file is added: what is left is to write about it, or to send it.
    LaunchedEffect(picking.files.size, recording) { if (!recording) focus.requestFocus() }

    Column(
        modifier.widthIn(max = 808.dp).fillMaxWidth().padding(start = 12.dp, end = 24.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PickedRow(picking, Modifier.padding(start = 12.dp))
        if (recording) VoiceBar(voice, onSend = ::sendVoice) else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconButton(onClick = onAttach) { Icon(AttachIcon, contentDescription = stringResource(Res.string.chat_attach)) }
            OutlinedTextField(
                value = typed,
                onValueChange = ::type,
                modifier = Modifier.weight(1f).focusRequester(focus).onPreviewKeyEvent { event ->
                    when {
                        event.pastes -> event.type == KeyEventType.KeyDown && onPaste()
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
                placeholder = { Text(stringResource(Res.string.chat_message_hint)) },
                maxLines = 10,
            )
            val turn = state.turn
            if (!something) {
                IconButton(onClick = voice::record) { Icon(MicIcon, contentDescription = stringResource(Res.string.voice_record)) }
            }
            if (turn != null && !something) {
                Button(onClick = chat::stop, enabled = !turn.stopping) { Text(stringResource(Res.string.chat_stop)) }
            } else {
                Button(onClick = ::send, enabled = something) { Text(stringResource(Res.string.chat_send)) }
            }
        }
    }
}

/** Cmd+V on the Mac, Ctrl+V on the rest. */
private val KeyEvent.pastes get() = key == Key.V && !isShiftPressed && !isAltPressed && if (onMac) isMetaPressed else isCtrlPressed

private fun String.atEnd() = TextFieldValue(this, TextRange(length))

/** A line break where the cursor is, in place of what was selected. */
private fun TextFieldValue.withNewLine() =
    TextFieldValue(text.replaceRange(selection.min, selection.max, "\n"), TextRange(selection.min + 1))
