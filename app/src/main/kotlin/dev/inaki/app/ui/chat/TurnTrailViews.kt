package dev.inaki.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import dev.inaki.app.R
import kotlinx.coroutines.delay

/**
 * The live turn in a reversed list: the "working" line below, then what the agent said and
 * called on the way, newest first, with the messages the person sent meanwhile where they
 * came ([user] draws them). Only the group being filled right now is open.
 */
internal fun LazyListScope.turnTrail(turn: TurnActivity, user: @Composable (ChatBubble) -> Unit = {}) {
    item(key = "turn") { TurnStatus(turn) }
    val open = turn.items.lastOrNull { it.role != ChatRole.USER }?.takeIf { it.role == ChatRole.TOOLS }?.key
    items(turn.items.asReversed(), key = { it.key }) { bubble ->
        when (bubble.role) {
            ChatRole.TOOLS -> ToolGroup(bubble, running = bubble.key == open)
            ChatRole.USER -> user(bubble)
            ChatRole.AGENT -> AgentMessage(bubble)
        }
    }
}

/** "Inaki is working": the clock since the turn began. */
@Composable
internal fun TurnStatus(turn: TurnActivity) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(turn.startedAt) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val seconds = ((now - turn.startedAt) / 1_000).coerceAtLeast(0)
    val elapsed = "%d:%02d".format(seconds / 60, seconds % 60)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
        Text(
            stringResource(if (turn.thinking) R.string.chat_thinking else R.string.chat_working, elapsed),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/**
 * A group of tool calls. Open while the agent is still calling ([running]); once done it folds
 * into an underlined summary that shows or hides the list.
 */
@Composable
internal fun ToolGroup(group: ChatBubble, running: Boolean) {
    // null: follow [running]; set once the person opens or closes it.
    var chosen by rememberSaveable(group.key) { mutableStateOf<Boolean?>(null) }
    val open = chosen ?: running
    // Neutral greys from the text colour: no tint of the theme, readable on light and dark.
    val summaryColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!running) {
            Row(
                Modifier.clickable { chosen = !open }.testTag("tool-summary"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    pluralStringResource(R.plurals.chat_tool_calls, group.tools.size, group.tools.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = summaryColor,
                    textDecoration = TextDecoration.Underline,
                )
                Icon(
                    if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = summaryColor,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        if (open) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f).compositeOver(MaterialTheme.colorScheme.surface),
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    group.tools.forEach { ToolLine(it) }
                }
            }
        }
    }
}

@Composable
private fun ToolLine(tool: ToolRun) {
    val state = when (tool.ok) {
        null -> stringResource(R.string.chat_tool_running)
        true -> stringResource(R.string.chat_tool_done)
        false -> stringResource(R.string.chat_tool_failed)
    }
    val dot = when (tool.ok) {
        null -> MaterialTheme.colorScheme.primary
        true -> Color(0xFF34A853)
        false -> MaterialTheme.colorScheme.error
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(8.dp).background(dot, CircleShape))
        Text("${tool.name} · $state", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
    }
}
