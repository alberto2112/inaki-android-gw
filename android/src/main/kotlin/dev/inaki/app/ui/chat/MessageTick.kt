package dev.inaki.app.ui.chat

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import dev.inaki.app.R
import kotlin.math.ceil

/** How far one of the person's messages got (message-queue S2). */
internal enum class MessageTick {
    /** Still on this device. */
    WAITING,

    /** The server has it. */
    RECEIVED,

    /** The agent has it. */
    READ,
}

/** The tick of a message; null for what the agent says. A server that never says when one is read ([tellsRead]) only has it. */
internal fun ChatBubble.tick(tellsRead: Boolean = true): MessageTick? = when {
    role != ChatRole.USER -> null
    delivery != null -> MessageTick.RECEIVED
    pending -> if (sent) MessageTick.RECEIVED else MessageTick.WAITING
    tellsRead -> MessageTick.READ
    else -> MessageTick.RECEIVED
}

@Composable
internal fun TickMark(tick: MessageTick) = when (tick) {
    MessageTick.WAITING -> BubbleMark(ClockIcon, stringResource(R.string.chat_tick_waiting))
    MessageTick.RECEIVED -> BubbleMark(CheckIcon, stringResource(R.string.chat_tick_received))
    MessageTick.READ -> BubbleMark(DoubleCheckIcon, stringResource(R.string.chat_tick_read), MaterialTheme.colorScheme.primary)
}

/** A small icon in the corner of a bubble. */
@Composable
internal fun BubbleMark(icon: ImageVector, description: String?, tint: Color = LocalContentColor.current.copy(alpha = 0.6f)) =
    Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(16.dp))

/** A message's [text] with its [mark] at the bottom right: beside the last line if it fits there, else under it. */
@Composable
internal fun MarkedText(text: String, mark: @Composable () -> Unit) {
    val lines = remember { LastLine() }
    Layout(
        content = {
            Text(text, style = MaterialTheme.typography.bodyLarge, onTextLayout = { lines.of = it })
            mark()
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val words = measurables[0].measure(loose)
        val corner = measurables.getOrNull(1)?.measure(loose)
            ?: return@Layout layout(words.width, words.height) { words.place(0, 0) }
        val beside = ceil(lines.of?.let { it.getLineRight(it.lineCount - 1) } ?: words.width.toFloat()).toInt() + 8.dp.roundToPx() + corner.width
        val fits = beside <= constraints.maxWidth
        val width = maxOf(words.width, if (fits) beside else corner.width)
        val height = if (fits) maxOf(words.height, corner.height) else words.height + corner.height
        layout(width, height) {
            words.place(0, 0)
            corner.place(width - corner.width, height - corner.height)
        }
    }
}

/** What the text's measure says of its lines, read in the same pass. */
private class LastLine {
    var of: TextLayoutResult? = null
}

private fun glyph(name: String, path: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(addPathNodes(path), fill = SolidColor(Color.Black)).build()

// Material glyphs (Apache 2.0) that material-icons-core does not have, or has under a heavier outline.
internal val CheckIcon: ImageVector by lazy { glyph("Check", "M9,16.17L4.83,12l-1.42,1.41L9,19 21,7l-1.41,-1.41L9,16.17z") }
internal val DoubleCheckIcon: ImageVector by lazy {
    glyph(
        "DoubleCheck",
        "M18,7l-1.41,-1.41 -6.34,6.34 1.41,1.41L18,7zM22.24,5.59L11.66,16.17 7.48,12l-1.41,1.41L11.66,19l12,-12 -1.42,-1.41z" +
            "M0.41,13.41L6,19l1.41,-1.41L1.83,12 0.41,13.41z",
    )
}
internal val ClockIcon: ImageVector by lazy {
    glyph(
        "Clock",
        "M11.99,2C6.47,2 2,6.48 2,12s4.47,10 9.99,10C17.52,22 22,17.52 22,12S17.52,2 11.99,2z" +
            "M12,4c4.42,0 8,3.58 8,8s-3.58,8 -8,8 -8,-3.58 -8,-8 3.58,-8 8,-8zM12.5,7H11v6l5.25,3.15 0.75,-1.23 -4.5,-2.67z",
    )
}
