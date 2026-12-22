package dev.inaki.app.ui.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.inaki.app.R
import kotlinx.coroutines.delay
import kotlin.random.Random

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

/** Pause between two typed letters; each step adds up to 60 % at random, so it reads as typing. */
internal const val TYPE_STEP_MS = 55L

/** Pause between two erased letters. */
internal const val ERASE_STEP_MS = 25L

/** How long a word stays whole before the next one replaces it. */
internal const val WORD_HOLD_MS = 4_000L

/** A random index of a list of [size] words other than [previous], unless there is only one. */
internal fun nextWordIndex(size: Int, previous: Int, random: Random = Random): Int {
    if (size <= 1) return 0
    val pick = random.nextInt(size - 1)
    return if (pick >= previous) pick + 1 else pick
}

/**
 * "Inaki is working": the clock since the turn began, then a word typed letter by letter that
 * gives way, every few seconds, to another one picked at random. Once asked to stop, it says so instead.
 */
@Composable
internal fun TurnStatus(turn: TurnActivity) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(turn.startedAt) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    // A list, not the array: the resource call hands a new array on every recomposition, and as
    // a key it would restart the typing at each letter.
    val words = stringArrayResource(R.array.chat_working_words).toList()
    var shown by remember(turn.startedAt) { mutableStateOf("") }
    LaunchedEffect(turn.startedAt, words) {
        var index = 0
        while (true) {
            val word = words[index]
            for (length in 1..word.length) {
                delay(TYPE_STEP_MS + Random.nextLong(TYPE_STEP_MS * 6 / 10 + 1))
                shown = word.take(length)
            }
            delay(WORD_HOLD_MS)
            while (shown.isNotEmpty()) {
                delay(ERASE_STEP_MS)
                shown = shown.dropLast(1)
            }
            index = nextWordIndex(words.size, index)
        }
    }
    val seconds = ((now - turn.startedAt) / 1_000).coerceAtLeast(0)
    val color = MaterialTheme.colorScheme.primary
    val style = MaterialTheme.typography.labelLarge
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "%d:%02d".format(seconds / 60, seconds % 60),
            style = style.copy(fontFeatureSettings = "tnum"),
            color = color.copy(alpha = 0.7f),
        )
        Text("·", style = style, color = color.copy(alpha = 0.35f))
        // The ellipsis follows the letters while they are typed; nothing is shown between words.
        Text(
            when {
                turn.stopping -> stringResource(R.string.chat_stopping)
                shown.isEmpty() -> ""
                else -> "$shown…"
            },
            style = style,
            color = color,
            modifier = Modifier.testTag("turn-word"),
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
    var detail by remember(group.key) { mutableStateOf<ToolRun?>(null) }
    detail?.let { ToolCallSheet(it, onDismiss = { detail = null }) }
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
                    group.tools.forEachIndexed { index, tool ->
                        ToolLine(tool, expandKey = "${group.key}/$index", onDetail = { detail = tool })
                    }
                }
            }
        }
    }
}

/** How many lines of the call a tap shows under its line. */
internal const val CALL_PREVIEW_LINES = 3

/**
 * One call: a tap shows the call with its parameters under the line, cut to a few lines; a long
 * press asks for the full detail ([onDetail]).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ToolLine(tool: ToolRun, expandKey: String, onDetail: () -> Unit) {
    var expanded by rememberSaveable(expandKey) { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClickLabel = null,
                onLongClickLabel = stringResource(R.string.chat_tool_open_detail),
                onLongClick = onDetail,
                onClick = { expanded = !expanded },
            )
            .testTag("tool-line"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(8.dp).background(tool.dotColor(), CircleShape))
            Text(
                "${tool.name} · ${tool.stateLabel()}",
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            Icon(
                if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
                modifier = Modifier.size(14.dp),
            )
        }
        if (expanded) {
            val rule = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)
            Text(
                if (tool.hasDetail) tool.callLine() else stringResource(R.string.chat_tool_detail_pending),
                fontFamily = if (tool.hasDetail) FontFamily.Monospace else null,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                maxLines = CALL_PREVIEW_LINES,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(start = 3.dp)
                    .drawBehind { drawRect(rule, size = Size(2.dp.toPx(), size.height)) }
                    .padding(start = 13.dp)
                    .testTag("tool-call-line"),
            )
        }
    }
}

@Composable
internal fun ToolRun.stateLabel(): String = when (ok) {
    null -> stringResource(R.string.chat_tool_running)
    true -> stringResource(R.string.chat_tool_done)
    false -> stringResource(R.string.chat_tool_failed)
}

@Composable
internal fun ToolRun.dotColor(): Color = when (ok) {
    null -> MaterialTheme.colorScheme.primary
    true -> Color(0xFF34A853)
    false -> MaterialTheme.colorScheme.error
}
