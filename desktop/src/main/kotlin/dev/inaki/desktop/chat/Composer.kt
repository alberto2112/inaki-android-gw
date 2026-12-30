package dev.inaki.desktop.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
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
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.chat.ChatState
import dev.inaki.app.ui.chat.ChatViewModel
import dev.inaki.desktop.resources.*
import org.jetbrains.compose.resources.stringResource

/** Where the message is written: Enter sends it, Shift+Enter starts another line. */
@Composable
internal fun Composer(state: ChatState, chat: ChatViewModel, modifier: Modifier = Modifier) {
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
        chat.send()
        follow()
    }
    LaunchedEffect(state.draft) { follow() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    Row(
        modifier.widthIn(max = 808.dp).fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedTextField(
            value = typed,
            onValueChange = ::type,
            modifier = Modifier.weight(1f).focusRequester(focus).onPreviewKeyEvent { event ->
                when {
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
        if (turn != null && typed.text.isBlank()) {
            Button(onClick = chat::stop, enabled = !turn.stopping) { Text(stringResource(Res.string.chat_stop)) }
        } else {
            Button(onClick = ::send, enabled = typed.text.isNotBlank()) { Text(stringResource(Res.string.chat_send)) }
        }
    }
}

private fun String.atEnd() = TextFieldValue(this, TextRange(length))

/** A line break where the cursor is, in place of what was selected. */
private fun TextFieldValue.withNewLine() =
    TextFieldValue(text.replaceRange(selection.min, selection.max, "\n"), TextRange(selection.min + 1))
