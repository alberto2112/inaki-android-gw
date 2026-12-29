package dev.inaki.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.inaki.app.R
import dev.inaki.app.playback.AudioProgress
import kotlinx.coroutines.delay

/** What a loaded track's bubble asks the app-wide player: where it is, to move it, and to stop it. */
class AudioControls(
    val progress: () -> AudioProgress?,
    val onSeek: (Long) -> Unit,
    val onStop: () -> Unit,
)

/** How often a bubble reads its track's position while it is loaded. */
private const val PROGRESS_TICK_MS = 200L

/** The player's width inside a person's bubble, where it has no surface of its own. */
private val BareWidth = 232.dp

/**
 * The player of one audio: an agent's file ([contained], a card like a video or a download) or a
 * person's voice note (drawn on its bubble). At rest it is a play button, [title] and the length.
 * While its track is loaded ([playback] set and fetched) the button pauses and resumes, and a
 * slider with the stop button at its end shows under it; stopped or ended, it is at rest again.
 */
@Composable
internal fun AudioBubble(
    title: String,
    durationMs: Long?,
    playback: VoicePlayback?,
    onToggle: () -> Unit,
    controls: AudioControls?,
    contained: Boolean,
    voice: Boolean = false,
    /** Shown at rest when the length is not known yet, so the card never stands on its name alone. */
    restMeta: String? = null,
    /** As wide as its container instead of the fixed width of the card or the bare player (the library's sheet). */
    fillWidth: Boolean = false,
) {
    val loading = playback?.loading == true
    val loaded = playback != null && !loading
    val current by rememberUpdatedState(controls)
    var progress by remember(loaded) { mutableStateOf(if (loaded) controls?.progress() else null) }
    // While the thumb is held it follows the finger, not the player.
    var drag by remember(loaded) { mutableStateOf<Float?>(null) }
    if (loaded && controls != null) {
        LaunchedEffect(Unit) {
            while (true) {
                current?.progress()?.let { progress = it }
                delay(PROGRESS_TICK_MS)
            }
        }
    }

    val total = progress?.durationMs ?: durationMs
    val position = drag?.toLong() ?: progress?.positionMs ?: 0L
    val meta = when {
        loaded && total != null -> "${formatDuration(position)} / ${formatDuration(total)}"
        loaded -> formatDuration(position)
        else -> durationMs?.let(::formatDuration) ?: restMeta
    }
    val content = LocalContentColor.current
    val body: @Composable () -> Unit = {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledIconButton(onClick = { if (!loading) onToggle() }, modifier = Modifier.size(40.dp)) {
                    when {
                        loading -> CircularProgressIndicator(Modifier.size(18.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
                        playback != null && !playback.paused ->
                            Icon(PauseIcon, stringResource(if (voice) R.string.chat_voice_pause else R.string.chat_media_pause))
                        else ->
                            Icon(Icons.Default.PlayArrow, stringResource(if (voice) R.string.chat_voice_play else R.string.chat_media_play))
                    }
                }
                Column(Modifier.weight(1f).padding(end = 4.dp)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (contained) MaterialTheme.colorScheme.onSurface else content,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                    )
                    if (meta != null) {
                        Text(
                            meta,
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            color = if (contained) MaterialTheme.colorScheme.onSurfaceVariant else content.copy(alpha = 0.75f),
                        )
                    }
                }
            }
            AnimatedVisibility(
                visible = loaded && controls != null,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    SeekSlider(
                        positionMs = position,
                        durationMs = total,
                        onDrag = { drag = it },
                        onRelease = {
                            drag?.toLong()?.let { target ->
                                current?.onSeek?.invoke(target)
                                // Shown at once: the player takes a moment to report the new position.
                                progress = AudioProgress(target, total)
                            }
                            drag = null
                        },
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { current?.onStop?.invoke() }, modifier = Modifier.size(40.dp)) {
                        Icon(
                            StopIcon,
                            stringResource(if (voice) R.string.chat_voice_stop else R.string.chat_media_stop),
                            tint = if (contained) MaterialTheme.colorScheme.onSurfaceVariant else content.copy(alpha = 0.75f),
                        )
                    }
                }
            }
        }
    }
    if (contained) {
        Surface(if (fillWidth) Modifier.fillMaxWidth() else Modifier.width(MediaWidth), shape = MediaShape, color = MaterialTheme.colorScheme.surfaceVariant) {
            Box(Modifier.padding(MediaCardPadding)) { body() }
        }
    } else {
        Box(if (fillWidth) Modifier.fillMaxWidth() else Modifier.width(BareWidth)) { body() }
    }
}

/**
 * A thin track with a round thumb, drawn here so it stays slim inside a bubble. A tap or a
 * horizontal drag moves it; a vertical drag is left to the list. Inert until the length is known.
 */
@Composable
private fun SeekSlider(
    positionMs: Long,
    durationMs: Long?,
    onDrag: (Float) -> Unit,
    onRelease: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val length = durationMs?.takeIf { it > 0 }?.toFloat()
    val fraction = if (length == null) 0f else (positionMs / length).coerceIn(0f, 1f)
    val active = MaterialTheme.colorScheme.primary
    val inactive = LocalContentColor.current.copy(alpha = 0.22f)
    val label = stringResource(R.string.chat_media_seek)
    val move by rememberUpdatedState(onDrag)
    val release by rememberUpdatedState(onRelease)
    Canvas(
        modifier
            .height(40.dp)
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(positionMs.toFloat(), 0f..(length ?: 0f))
                if (length != null) {
                    setProgress { target ->
                        move(target.coerceIn(0f, length))
                        release()
                        true
                    }
                }
            }
            .pointerInput(length) {
                if (length == null) return@pointerInput
                detectTapGestures { tap ->
                    move(positionAt(tap.x, size.width, SeekThumb.toPx(), length))
                    release()
                }
            }
            .pointerInput(length) {
                if (length == null) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { start -> move(positionAt(start.x, size.width, SeekThumb.toPx(), length)) },
                    onDragEnd = { release() },
                    onDragCancel = { release() },
                ) { change, _ ->
                    change.consume()
                    move(positionAt(change.position.x, size.width, SeekThumb.toPx(), length))
                }
            },
    ) {
        val inset = SeekThumb.toPx() / 2
        val y = center.y
        val x = inset + (size.width - 2 * inset) * fraction
        drawLine(inactive, Offset(inset, y), Offset(size.width - inset, y), SeekTrack.toPx(), StrokeCap.Round)
        if (fraction > 0f) drawLine(active, Offset(inset, y), Offset(x, y), SeekTrack.toPx(), StrokeCap.Round)
        drawCircle(active, inset, Offset(x, y))
    }
}

private val SeekThumb = 14.dp
private val SeekTrack = 4.dp

/** The track position under a touch at [x]: the thumb's centre travels between the two insets. */
internal fun positionAt(x: Float, width: Int, thumb: Float, length: Float): Float {
    val travel = width - thumb
    return if (travel <= 0f) 0f else ((x - thumb / 2) / travel).coerceIn(0f, 1f) * length
}

internal val PauseIcon: ImageVector by lazy {
    ImageVector.Builder("Pause", 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes("M6,19h4V5H6zM14,5v14h4V5z"), fill = SolidColor(Color.Black))
        .build()
}
