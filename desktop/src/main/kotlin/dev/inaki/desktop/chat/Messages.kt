package dev.inaki.desktop.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuDataProvider
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.chat.ChatBubble
import dev.inaki.app.ui.chat.MessageTick
import dev.inaki.app.ui.chat.TimeMark
import dev.inaki.app.ui.chat.TurnActivity
import dev.inaki.app.ui.chat.markdownToPlain
import dev.inaki.app.ui.chat.tick
import dev.inaki.core.outbox.QueuedMessage
import dev.inaki.desktop.resources.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.stringResource

/** Writing a message of the person again: what it is called, and how it starts. */
internal class Correction(val label: StringResource, val start: () -> Unit)

/** [edited] while it is the one being written again in the box. */
@Composable
internal fun UserMessage(bubble: ChatBubble, tellsRead: Boolean, files: FileActions, correction: Correction? = null, edited: Boolean = false) = Sent(correction, edited) {
    if (bubble.voice) VoiceNote(bubble, files)
    Attachments(bubble.attachments.filterNot { bubble.voice && it.mime.startsWith("audio/") }, files)
    if (bubble.text.isNotBlank()) Selectable(bubble.text) { Text(bubble.text) }
    bubble.tick(tellsRead)?.let { Tick(it, Modifier.align(Alignment.End)) }
}

@Composable
internal fun AgentMessage(bubble: ChatBubble, files: FileActions) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Attachments(bubble.attachments, files)
        bubble.caption?.let { Selectable(it) { MarkdownText(it) } }
        if (bubble.text.isNotBlank()) Selectable(markdownToPlain(bubble.text)) { MarkdownText(bubble.text) }
    }
}

/** A message still on this computer: waiting to be sent, or refused by the server. */
@Composable
internal fun WaitingMessage(
    message: QueuedMessage,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    correction: Correction? = null,
    edited: Boolean = false,
    /** It waits for the edit of one before it. */
    paused: Boolean = false,
) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Sent(correction, edited) {
            message.files.forEach { FileName(it.name) }
            if (message.text.isNotBlank()) Selectable(message.text) { Text(message.text) }
            if (message.failure == null && !edited) Tick(MessageTick.WAITING, Modifier.align(Alignment.End))
        }
        // The box says it, and has its Cancel.
        if (edited) return@Column
        Row(verticalAlignment = Alignment.CenterVertically) {
            val failure = message.failure
            Note(
                when {
                    failure != null -> stringResource(Res.string.chat_queued_failed, failure)
                    paused -> stringResource(Res.string.chat_paused)
                    message.sending -> stringResource(Res.string.chat_sending)
                    else -> stringResource(Res.string.chat_queued)
                },
            )
            if (failure != null) TextButton(onClick = onRetry) { Text(stringResource(Res.string.chat_retry)) }
            // On its way it is too late to take it back. While another is edited it would seem to leave the edit.
            if (!message.sending && !paused) TextButton(onClick = onCancel) { Text(stringResource(Res.string.cancel)) }
        }
    }
}

/** The bubble of what the person says, at the right. Its [correction] is in the right-click menu, and beside it under the pointer. */
@Composable
private fun Sent(correction: Correction?, edited: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val pointer = remember { MutableInteractionSource() }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Row(Modifier.hoverable(pointer), verticalAlignment = Alignment.CenterVertically) {
            correction?.let { CorrectButton(it, pointer) }
            Correctable(correction) {
                Surface(
                    Modifier.widthIn(max = 560.dp),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    border = if (edited) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                ) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
                }
            }
        }
    }
}

/** Always there for the keyboard and for who listens to the screen; seen only under the pointer or with the focus. */
@Composable
private fun CorrectButton(correction: Correction, pointer: InteractionSource) {
    val own = remember { MutableInteractionSource() }
    val near by pointer.collectIsHoveredAsState()
    val focused by own.collectIsFocusedAsState()
    IconButton(correction.start, Modifier.padding(end = 4.dp).size(32.dp).alpha(if (near || focused) 1f else 0f), interactionSource = own) {
        Icon(EditIcon, contentDescription = stringResource(correction.label), Modifier.size(18.dp))
    }
}

/** The whole bubble offers its [correction] with a right click, over its text and its files too. */
@Composable
private fun Correctable(correction: Correction?, content: @Composable () -> Unit) {
    if (correction == null) return content()
    val label = stringResource(correction.label)
    val item = ContextMenuItem(label, correction.start)
    ContextMenuDataProvider(items = { listOf(item) }) { ContextMenuArea(items = { emptyList() }, content = content) }
}

/** What can be selected with the mouse, with [whole] one right click away. */
@Composable
private fun Selectable(whole: String, content: @Composable () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val copy = stringResource(Res.string.chat_copy_message)
    ContextMenuDataProvider(items = { listOf(ContextMenuItem(copy) { clipboard.setText(AnnotatedString(whole)) }) }) {
        SelectionContainer { content() }
    }
}

/** A file of a message that cannot be fetched from here: only its name. */
@Composable
internal fun FileName(name: String) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Text(
            name,
            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun VoiceNote(bubble: ChatBubble, files: FileActions) {
    val file = bubble.attachments.firstOrNull { it.isAudio }
    val transcription = bubble.transcription
    if (file != null) VoiceCard(bubble.key, file, files) else FileName(stringResource(Res.string.chat_voice_note))
    if (transcription != null) Selectable(transcription) { Text(transcription, fontStyle = FontStyle.Italic) }
}

@Composable
private fun Tick(tick: MessageTick, modifier: Modifier) {
    val (icon, text) = when (tick) {
        MessageTick.WAITING -> ClockIcon to Res.string.chat_tick_waiting
        MessageTick.RECEIVED -> CheckIcon to Res.string.chat_tick_received
        MessageTick.READ -> DoubleCheckIcon to Res.string.chat_tick_read
    }
    val color = if (tick == MessageTick.READ) MaterialTheme.colorScheme.primary else LocalContentColor.current.copy(alpha = 0.6f)
    Icon(icon, contentDescription = stringResource(text), modifier.size(16.dp), tint = color)
}

/** The agent is working: for how long, and a word that changes now and then. */
@Composable
internal fun WorkingLine(turn: TurnActivity) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val words = stringArrayResource(Res.array.chat_working_words)
    var word by remember(turn.startedAt) { mutableIntStateOf(0) }
    LaunchedEffect(turn.startedAt) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    LaunchedEffect(turn.startedAt, words.size) {
        while (words.size > 1) {
            delay(WORD_MS)
            word = (word + (1 until words.size).random()) % words.size
        }
    }
    val seconds = ((now - turn.startedAt) / 1_000).coerceAtLeast(0)
    val doing = if (turn.stopping) stringResource(Res.string.chat_stopping) else words.getOrNull(word)?.let { "$it…" }.orEmpty()
    Text(
        "%d:%02d · %s".format(seconds / 60, seconds % 60, doing),
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.labelLarge,
    )
}

private const val WORD_MS = 5_000L

@Composable
internal fun NewMessagesLine(count: Int) {
    val color = MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        HorizontalDivider(Modifier.weight(1f), color = color)
        Text(pluralStringResource(Res.plurals.chat_new_messages, count, count), color = color, style = MaterialTheme.typography.labelMedium)
        HorizontalDivider(Modifier.weight(1f), color = color)
    }
}

/** The date over the first message of a day; only the time after a long silence. */
@Composable
internal fun TimeLine(mark: TimeMark) {
    val pattern = if (mark is TimeMark.Day) stringResource(Res.string.chat_day_mark) else "HH:mm"
    val text = remember(mark, pattern) {
        // Until its texts are loaded there is no pattern.
        if (pattern.isEmpty()) "" else DateTimeFormatter.ofPattern(pattern, Locale.getDefault()).format(Instant.ofEpochMilli(mark.at).atZone(ZoneId.systemDefault()))
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (mark is TimeMark.Day) HorizontalDivider(Modifier.weight(1f))
        Note(text, Modifier.padding(horizontal = 10.dp))
        if (mark is TimeMark.Day) HorizontalDivider(Modifier.weight(1f))
    }
}
