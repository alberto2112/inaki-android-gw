package dev.inaki.desktop.audio

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.inaki.app.playback.AudioProgress
import dev.inaki.desktop.resources.*
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import java.util.Locale

/** Where the audio [track] is, to see it and to move it. The length is [known] before the player tells it. */
@Composable
internal fun ProgressLine(track: String, read: () -> AudioProgress?, onSeek: (Long) -> Unit, modifier: Modifier = Modifier, known: Long? = null) {
    val now by rememberUpdatedState(read)
    var progress by remember(track) { mutableStateOf(read()) }
    // While it is held it follows the hand, not the player.
    var held by remember(track) { mutableStateOf<Float?>(null) }
    LaunchedEffect(track) {
        while (true) {
            now()?.let { progress = it }
            delay(TICK_MS)
        }
    }
    val length = progress?.durationMs ?: known?.takeIf { it > 0 }
    val position = held?.toLong() ?: progress?.positionMs ?: 0
    val label = stringResource(Res.string.audio_position)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Slider(
            value = position.toFloat().coerceAtMost(length?.toFloat() ?: 0f),
            onValueChange = { held = it },
            modifier = Modifier.weight(1f).height(32.dp).semantics { contentDescription = label },
            enabled = length != null,
            onValueChangeFinished = {
                held?.toLong()?.let {
                    onSeek(it)
                    // Shown at once: the player takes a moment to say it.
                    progress = AudioProgress(it, length)
                }
                held = null
            },
            valueRange = 0f..(length?.toFloat() ?: 1f),
        )
        Text(
            listOfNotNull(position, length).joinToString(" / ", transform = ::clock),
            Modifier.padding(start = 10.dp),
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

private const val TICK_MS = 200L

/** `m:ss`, or `h:mm:ss` from an hour on. */
internal fun clock(ms: Long): String {
    val seconds = ms / 1_000
    val (h, m, s) = Triple(seconds / 3_600, seconds % 3_600 / 60, seconds % 60)
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(Locale.ROOT, "%d:%02d", m, s)
}
