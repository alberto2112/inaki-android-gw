package dev.inaki.desktop.voice

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import dev.inaki.desktop.audio.PauseIcon
import dev.inaki.desktop.chat.glyph
import dev.inaki.desktop.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.math.sqrt

/** The note being recorded, in the place of what is written: Enter sends it, Escape throws it away. */
@Composable
internal fun VoiceBar(note: VoiceNote, onSend: () -> Unit, modifier: Modifier = Modifier) {
    val focus = remember { FocusRequester() }
    // Also after its buttons, which take it when clicked.
    LaunchedEffect(note.phase) { focus.requestFocus() }
    val colors = MaterialTheme.colorScheme
    val listening = note.phase == VoicePhase.RECORDING
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).focusRequester(focus).onKeyEvent { event ->
            when {
                event.type != KeyEventType.KeyDown -> false
                event.key == Key.Enter || event.key == Key.NumPadEnter -> true.also { onSend() }
                event.key == Key.Escape -> true.also { note.discard() }
                else -> false
            }
        }.focusable(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconButton(onClick = note::discard) { Icon(DiscardIcon, contentDescription = stringResource(Res.string.voice_discard)) }
        Box(Modifier.size(10.dp).clip(CircleShape).background(if (listening) colors.error else colors.outline))
        Text(voiceTime(note.millis), color = if (listening) colors.onSurface else colors.onSurfaceVariant)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            when {
                note.phase == VoicePhase.OPENING && note.millis == 0L -> Said(stringResource(Res.string.voice_opening))
                note.full -> Said(stringResource(Res.string.voice_full))
                else -> Waveform(note.levels.toList(), if (listening) colors.error else colors.outline, Modifier.fillMaxWidth())
            }
        }
        if (listening) {
            IconButton(onClick = note::pause) { Icon(PauseIcon, contentDescription = stringResource(Res.string.voice_pause)) }
        } else {
            IconButton(onClick = note::record, enabled = note.phase == VoicePhase.PAUSED && !note.full) {
                Icon(MicIcon, contentDescription = stringResource(Res.string.voice_resume))
            }
        }
        Button(onClick = onSend, enabled = note.ready) { Text(stringResource(Res.string.chat_send)) }
    }
}

@Composable
private fun Said(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** The last moments, newest at the end. */
@Composable
private fun Waveform(levels: List<Float>, color: Color, modifier: Modifier) {
    Canvas(modifier.height(32.dp)) {
        val bar = 3.dp.toPx()
        val step = bar + 2.dp.toPx()
        val shown = levels.takeLast((size.width / step).toInt())
        shown.forEachIndexed { i, level ->
            // Speech is quiet next to the loudest there can be: the root brings it up.
            val height = (sqrt(level) * size.height).coerceIn(bar, size.height)
            drawRoundRect(color, Offset(i * step, (size.height - height) / 2), Size(bar, height), CornerRadius(bar / 2))
        }
    }
}

/** "0:07". */
internal fun voiceTime(millis: Long): String = "%d:%02d".format(millis / 60_000, millis / 1000 % 60)

// Material glyphs (Apache 2.0).
internal val MicIcon by lazy {
    glyph(
        "Mic",
        "M12,14c1.66,0 2.99,-1.34 2.99,-3L15,5c0,-1.66 -1.34,-3 -3,-3S9,3.34 9,5v6c0,1.66 1.34,3 3,3z" +
            "M17.3,11c0,3 -2.54,5.1 -5.3,5.1S6.7,14 6.7,11L5,11c0,3.41 2.72,6.23 6,6.72L11,21h2v-3.28" +
            "c3.28,-0.48 6,-3.3 6,-6.72h-1.7z",
    )
}
private val DiscardIcon by lazy { glyph("Discard", "M6,19c0,1.1 0.9,2 2,2h8c1.1,0 2,-0.9 2,-2V7H6v12zM19,4h-3.5l-1,-1h-5l-1,1H5v2h14V4z") }
