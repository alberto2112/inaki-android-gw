package dev.inaki.desktop.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.chat.ChatBubble
import dev.inaki.app.ui.chat.ToolRun
import dev.inaki.app.ui.chat.callLine
import dev.inaki.app.ui.chat.truncatedTo
import dev.inaki.desktop.resources.*
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import java.text.NumberFormat

/**
 * What the person opened or folded among the tool calls. Kept for the whole conversation: when the
 * turn ends its groups move from the live part to the messages, and nothing may close then.
 *
 * [onLook] is told when something is opened, and [onDone] when it is closed.
 */
@Stable
internal class OpenTools(private val onLook: () -> Unit, private val onDone: () -> Unit) {
    private val groups = mutableStateMapOf<String, Boolean>()
    private val calls = mutableStateMapOf<Pair<String, Int>, Boolean>()

    /** What was chosen for the group; null while nothing was. */
    fun group(key: String): Boolean? = groups[key]

    fun setGroup(key: String, open: Boolean) {
        groups[key] = open
        if (open) onLook() else onDone()
    }

    fun call(group: String, position: Int): Boolean = calls[group to position] == true

    fun toggleCall(group: String, position: Int) {
        calls[group to position] = !call(group, position)
        // Looked at: it does not fold by itself any more.
        groups[group] = true
        if (call(group, position)) onLook() else onDone()
    }
}

/** Calls made in a row: open while the agent is making them ([filling]), then folded into how many they were. */
@Composable
internal fun ToolGroup(group: ChatBubble, filling: Boolean, tools: OpenTools) {
    val open = tools.group(group.key) ?: filling
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!filling) {
            Row(Modifier.clickable { tools.setGroup(group.key, !open) }, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    pluralStringResource(Res.plurals.chat_tool_calls, group.tools.size, group.tools.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                    textDecoration = TextDecoration.Underline,
                )
                Icon(if (open) UpIcon else DownIcon, contentDescription = null, Modifier.size(16.dp), tint = muted)
            }
        }
        if (open) {
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.padding(6.dp)) {
                    group.tools.forEachIndexed { position, tool ->
                        ToolCall(tool, open = tools.call(group.key, position), onToggle = { tools.toggleCall(group.key, position) })
                    }
                }
            }
        }
    }
}

/** One call: its name and how it went; [open], what it was asked and what it answered. */
@Composable
private fun ToolCall(tool: ToolRun, open: Boolean, onToggle: () -> Unit) {
    Column {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(8.dp).background(tool.color(), CircleShape))
            Text("${tool.name} · ${tool.state()}", Modifier.weight(1f), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            Icon(if (open) UpIcon else DownIcon, contentDescription = null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (open) ToolDetail(tool)
    }
}

@Composable
private fun ToolDetail(tool: ToolRun) {
    val clipboard = LocalClipboardManager.current
    Column(Modifier.padding(start = 22.dp, end = 6.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!tool.hasDetail) {
            Note(stringResource(Res.string.chat_tool_detail_pending))
            return@Column
        }
        Note(stringResource(Res.string.chat_tool_params))
        val args = tool.args.orEmpty()
        if (args.isEmpty()) Note(stringResource(Res.string.chat_tool_no_params))
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                args.forEach { arg ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (arg.key.isNotEmpty()) Mono(arg.key, Modifier.width(130.dp), MaterialTheme.colorScheme.primary)
                        Mono(arg.value, Modifier.weight(1f))
                    }
                }
            }
        }
        Note(stringResource(Res.string.chat_tool_result))
        val output = tool.output
        if (output == null) {
            Note(stringResource(if (tool.ok == null) Res.string.chat_tool_running_result else Res.string.chat_tool_no_result))
        } else {
            val cut = output.truncatedTo(OUTPUT_LIMIT)
            SelectionContainer { Mono(cut.text) }
            if (cut.omitted > 0) Note(stringResource(Res.string.chat_tool_more_chars, NumberFormat.getIntegerInstance().format(cut.omitted)))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { clipboard.setText(AnnotatedString(tool.callLine())) }) { Text(stringResource(Res.string.chat_tool_copy_call)) }
            if (output != null) {
                TextButton(onClick = { clipboard.setText(AnnotatedString(output)) }) { Text(stringResource(Res.string.chat_tool_copy_result)) }
            }
        }
    }
}

/** How much of what a tool answered is shown; the rest is only counted, and can be copied. */
private const val OUTPUT_LIMIT = 4_000

@Composable
private fun Mono(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified) =
    Text(text, modifier, color = color, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)

@Composable
internal fun Note(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)

@Composable
private fun ToolRun.state(): String = stringResource(
    when (ok) {
        null -> Res.string.chat_tool_running
        true -> Res.string.chat_tool_done
        false -> Res.string.chat_tool_failed
    },
)

@Composable
private fun ToolRun.color(): Color = when (ok) {
    null -> MaterialTheme.colorScheme.primary
    true -> Color(0xFF34A853)
    false -> MaterialTheme.colorScheme.error
}
