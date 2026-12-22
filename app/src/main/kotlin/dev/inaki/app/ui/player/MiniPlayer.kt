package dev.inaki.app.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.inaki.app.R
import dev.inaki.app.playback.AudioPlayback
import dev.inaki.app.playback.AudioPlayer
import dev.inaki.app.playback.AudioProgress
import dev.inaki.app.playback.TrackInfo
import dev.inaki.app.ui.chat.PauseIcon
import dev.inaki.app.ui.chat.formatDuration
import dev.inaki.app.ui.theme.InakiTheme
import kotlinx.coroutines.delay

/** What the mini player of any screen shows and does: set once by [MiniPlayerHost]. */
private class MiniPlayer(
    /** What is loaded now; null when nothing is. */
    val playback: AudioPlayback?,
    /** The strip was chosen, not the side tab. */
    val strip: Boolean,
    val progress: () -> AudioProgress?,
    val onToggle: () -> Unit,
    val onStop: () -> Unit,
    val onOpen: (TrackInfo) -> Unit,
)

private val LocalMiniPlayer = compositionLocalOf<MiniPlayer?> { null }

/** How often the position is read while a track is loaded. */
private const val TICK_MS = 200L

/** How long the side tab stays unfolded after its button is tapped. */
private const val UNFOLDED_MS = 4_000L

/**
 * Shows what plays over every screen of [content], always at the same place, to pause it or stop
 * it from anywhere. In one of two looks: a strip, which each screen places under its top bar with
 * [MiniPlayerStrip], or with [sideTab] a button on the right edge, drawn here over the content.
 * Neither while [sideTab] is null: the choice is not read yet.
 */
@Composable
fun MiniPlayerHost(
    player: AudioPlayer,
    sideTab: Boolean?,
    /** The screen on top is an ephemeral session: the side tab wears its dark colors. */
    ephemeral: Boolean = false,
    /** The person tapped the track's name: show its message. */
    onOpen: (TrackInfo) -> Unit,
    content: @Composable () -> Unit,
) {
    val playback by player.current.collectAsStateWithLifecycle()
    val mini = MiniPlayer(
        playback = playback?.takeIf { it.info != null },
        strip = sideTab == false,
        progress = player::progress,
        onToggle = { if (player.current.value?.playing == true) player.pause() else player.resume() },
        onStop = player::stop,
        onOpen = onOpen,
    )
    var unfolded by remember { mutableStateOf(false) }
    CompositionLocalProvider(LocalMiniPlayer provides mini) {
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier.fillMaxSize().pointerInput(unfolded) {
                    // A touch elsewhere folds the tab, and still does what it was meant for.
                    if (unfolded) awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        unfolded = false
                    }
                },
            ) { content() }
            if (sideTab == true) {
                InakiTheme(ephemeral) { SideTab(mini, unfolded, onUnfold = { unfolded = it }) }
            }
        }
    }
}

/**
 * The strip under a screen's top bar: pause, what plays and stop, with the progress along its lower
 * edge. Nothing without a track, or when the side tab was chosen.
 */
@Composable
fun MiniPlayerStrip() {
    val mini = LocalMiniPlayer.current?.takeIf { it.strip } ?: return
    val shown = lastShown(mini.playback)
    AnimatedVisibility(
        visible = mini.playback != null,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
        val info = shown?.info ?: return@AnimatedVisibility
        val progress = positionOf(mini, shown)
        val colors = MaterialTheme.colorScheme
        val track = colors.primary.copy(alpha = 0.22f)
        Row(
            Modifier
                .fillMaxWidth()
                .drawBehind {
                    drawRect(colors.primaryContainer.copy(alpha = 0.45f).compositeOver(colors.surface))
                    val line = 2.dp.toPx()
                    val top = Offset(0f, size.height - line)
                    drawRect(track, top, Size(size.width, line))
                    drawRect(colors.primary, top, Size(size.width * fractionOf(progress), line))
                }
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToggleButton(shown.playing, mini.onToggle, Modifier.size(48.dp, 44.dp))
            TrackName(info, onClick = { mini.onOpen(info) }, Modifier.weight(1f))
            Position(progress)
            StopButton(mini.onStop, Modifier.size(48.dp, 44.dp))
        }
    }
}

/**
 * The button on the right edge, with the progress around it. A tap pauses or resumes and unfolds
 * the track's name and the stop button to its left for a moment; the button itself never moves.
 */
@Composable
private fun SideTab(mini: MiniPlayer, unfolded: Boolean, onUnfold: (Boolean) -> Unit) {
    val shown = lastShown(mini.playback)
    val present = mini.playback != null
    var taps by remember { mutableIntStateOf(0) }
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(unfolded, taps) {
        if (!unfolded) return@LaunchedEffect
        // Longer for whoever asked the system for more time to act.
        delay(accessibility?.calculateRecommendedTimeoutMillis(UNFOLDED_MS, containsControls = true) ?: UNFOLDED_MS)
        onUnfold(false)
    }
    // Folded again for the next track.
    LaunchedEffect(present) { if (!present) onUnfold(false) }

    // From the window's height, not the space left: the keyboard must not move it.
    val top = (LocalConfiguration.current.screenHeightDp * SIDE_TAB_HEIGHT).dp
    BoxWithConstraints(
        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).padding(top = top),
        contentAlignment = Alignment.TopEnd,
    ) {
        val panel = (maxWidth - 72.dp).coerceAtMost(360.dp)
        AnimatedVisibility(
            visible = present,
            enter = slideInHorizontally { it } + fadeIn(),
            exit = slideOutHorizontally { it } + fadeOut(),
        ) {
            val info = shown?.info ?: return@AnimatedVisibility
            val progress = positionOf(mini, shown)
            val colors = MaterialTheme.colorScheme
            Surface(
                shape = RoundedCornerShape(topStart = 26.dp, bottomStart = 26.dp),
                color = sideTabColor(colors),
                contentColor = colors.onSurface,
                shadowElevation = 3.dp,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AnimatedVisibility(
                        visible = unfolded,
                        enter = expandHorizontally(expandFrom = Alignment.End) + fadeIn(),
                        exit = shrinkHorizontally(shrinkTowards = Alignment.End) + fadeOut(),
                    ) {
                        Row(Modifier.width(panel), verticalAlignment = Alignment.CenterVertically) {
                            StopButton(mini.onStop, Modifier.size(48.dp))
                            TrackName(info, onClick = { onUnfold(false); mini.onOpen(info) }, Modifier.weight(1f))
                            Position(progress)
                        }
                    }
                    ToggleButton(
                        playing = shown.playing,
                        onClick = {
                            mini.onToggle()
                            taps++
                            onUnfold(true)
                        },
                        modifier = Modifier.size(52.dp).drawBehind {
                            val stroke = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round)
                            val side = 40.dp.toPx() - stroke.width
                            val corner = Offset((size.width - side) / 2, (size.height - side) / 2)
                            drawArc(colors.primary.copy(alpha = 0.22f), 0f, 360f, false, corner, Size(side, side), style = stroke)
                            val sweep = 360f * fractionOf(progress)
                            if (sweep > 0f) drawArc(colors.primary, -90f, sweep, false, corner, Size(side, side), style = stroke)
                        },
                    )
                }
            }
        }
    }
}

/** Where the side tab sits, as a part of the window's height: within the thumb's reach, above the keyboard. */
private const val SIDE_TAB_HEIGHT = 0.4f

/** White over the light screens; over the dark ones, a step lighter than they are. */
private fun sideTabColor(colors: ColorScheme): Color =
    if (colors.surface.luminance() < 0.5f) colors.primaryContainer.copy(alpha = 0.8f).compositeOver(colors.surface) else Color.White

/** The last track that was loaded: what is drawn while the player leaves the screen. */
@Composable
private fun lastShown(playback: AudioPlayback?): AudioPlayback? {
    var last by remember { mutableStateOf(playback) }
    if (playback != null && playback != last) last = playback
    return playback ?: last
}

/** The track's position, read again and again while it is on screen. */
@Composable
private fun positionOf(mini: MiniPlayer, playback: AudioPlayback): AudioProgress? {
    var progress by remember(playback.trackId) { mutableStateOf(mini.progress()) }
    // Paused too: its bubble can still move it.
    LaunchedEffect(playback.trackId) {
        while (true) {
            mini.progress()?.let { progress = it }
            delay(TICK_MS)
        }
    }
    return progress
}

private fun fractionOf(progress: AudioProgress?): Float {
    val length = progress?.durationMs?.takeIf { it > 0 } ?: return 0f
    return (progress.positionMs.toFloat() / length).coerceIn(0f, 1f)
}

/** The file's name, or "Voice note", then the chat it is from, on one line: the chat is cut first. */
@Composable
private fun TrackName(info: TrackInfo, onClick: () -> Unit, modifier: Modifier) {
    val title = if (info.voice) stringResource(R.string.chat_voice_note) else info.title
    val chat = info.chat.title ?: info.subtitle
    val faint = MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClickLabel = stringResource(R.string.library_go_to_message), role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.Medium)) { append(title) }
                if (chat != null) withStyle(SpanStyle(color = faint)) { append("  $chat") }
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Position(progress: AudioProgress?) {
    Text(
        formatDuration(progress?.positionMs ?: 0),
        Modifier.padding(start = 8.dp),
        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
    )
}

@Composable
private fun ToggleButton(playing: Boolean, onClick: () -> Unit, modifier: Modifier) {
    Box(modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(
            if (playing) PauseIcon else Icons.Default.PlayArrow,
            contentDescription = stringResource(if (playing) R.string.chat_media_pause else R.string.chat_media_play),
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun StopButton(onClick: () -> Unit, modifier: Modifier) {
    Box(modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(
            Icons.Default.Close,
            contentDescription = stringResource(R.string.chat_media_stop),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}
