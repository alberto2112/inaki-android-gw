package dev.inaki.desktop.audio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.inaki.app.playback.AudioPlayer
import dev.inaki.app.playback.TrackInfo
import dev.inaki.desktop.chat.CloseIcon
import dev.inaki.desktop.resources.*
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What sounds, over every screen, to pause it, move it or stop it. [onOpen] goes to its message. */
@Composable
internal fun MiniPlayer(audio: Audio, onOpen: (TrackInfo) -> Unit) {
    val player = audio.player
    val playback by player.current.collectAsState()
    val neighbours by audio.queue.neighbours.collectAsState()
    // Drawn while it leaves the screen.
    var last by remember { mutableStateOf(playback) }
    playback?.let { last = it }
    val broken by audio.queue.broken.collectAsState()
    if (broken) {
        // In its place, wherever the person is: nothing else says why it went quiet.
        LaunchedEffect(Unit) {
            delay(BROKEN_MS)
            audio.queue.brokenShown()
        }
        Text(
            stringResource(Res.string.audio_failed),
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 22.dp, vertical = 12.dp),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    AnimatedVisibility(playback != null) {
        val shown = last ?: return@AnimatedVisibility
        val info = shown.info ?: return@AnimatedVisibility
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (neighbours.previous) Control(PreviousTrackIcon, Res.string.audio_previous, onClick = audio.queue::previous)
                Control(Back5Icon, Res.string.audio_back) { player.skip(-SKIP_MS) }
                if (shown.playing) Control(PauseIcon, Res.string.audio_pause, onClick = player::pause) else Control(PlayIcon, Res.string.audio_play, onClick = player::resume)
                Control(Forward5Icon, Res.string.audio_forward) { player.skip(SKIP_MS) }
                if (neighbours.previous) Control(NextTrackIcon, Res.string.audio_next, enabled = neighbours.next, onClick = audio.queue::next)
                TrackName(info, onClick = { onOpen(info) }, Modifier.weight(1f))
                ProgressLine(shown.trackId, player::progress, player::seekTo, Modifier.weight(1f))
                Control(CloseIcon, Res.string.audio_stop, onClick = player::stop)
            }
            HorizontalDivider()
        }
    }
}

/** Moves what sounds [by] that much, without leaving it. */
internal fun AudioPlayer.skip(by: Long) {
    progress()?.let { seekTo((it.positionMs + by).coerceIn(0, it.durationMs ?: Long.MAX_VALUE)) }
}

internal const val SKIP_MS = 5_000L
private const val BROKEN_MS = 6_000L

@Composable
private fun Control(icon: ImageVector, text: StringResource, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick, enabled = enabled) { Icon(icon, contentDescription = stringResource(text), Modifier.size(22.dp)) }
}

/** Its file, or that it is a voice note, and the conversation it is from. */
@Composable
private fun TrackName(info: TrackInfo, onClick: () -> Unit, modifier: Modifier) {
    val name = if (info.voice) stringResource(Res.string.chat_voice_note) else info.title
    val faint = MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Medium)) { append(name) }
            (info.chat.title ?: info.subtitle)?.let { withStyle(SpanStyle(color = faint)) { append("  $it") } }
        },
        modifier.clip(RoundedCornerShape(8.dp))
            .clickable(onClickLabel = stringResource(Res.string.audio_go_to_message), role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
