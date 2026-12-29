package dev.inaki.app.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.inaki.app.R
import dev.inaki.app.data.audio.DEFAULT_SIDE_PLAYER_HEIGHT
import dev.inaki.app.playback.AudioPlayback
import dev.inaki.app.playback.AudioPlayer
import dev.inaki.app.playback.AudioProgress
import dev.inaki.app.playback.SKIP_MS
import dev.inaki.app.playback.TrackInfo
import dev.inaki.app.ui.chat.PauseIcon
import dev.inaki.app.ui.chat.formatDuration
import dev.inaki.app.ui.theme.InakiTheme
import kotlin.math.roundToInt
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
    /** Moves the track by that many milliseconds, inside its bounds. */
    val onSkip: (Long) -> Unit,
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
    /** Where the side tab sits, from 0 (top) to 1 (bottom); null while it is not read yet, and the tab waits. */
    sideHeight: Float?,
    /** The person dragged the side tab to another height. */
    onSideHeight: (Float) -> Unit,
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
        onSkip = { by ->
            player.progress()?.let {
                player.seekTo((it.positionMs + by).coerceIn(0, it.durationMs ?: Long.MAX_VALUE))
            }
        },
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
            if (sideTab == true && sideHeight != null) {
                InakiTheme(ephemeral) { SideTab(mini, unfolded, onUnfold = { unfolded = it }, sideHeight, onSideHeight) }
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
            SkipButton(forward = false, mini.onSkip, Modifier.size(40.dp, 44.dp))
            ToggleButton(shown.playing, mini.onToggle, Modifier.size(40.dp, 44.dp))
            SkipButton(forward = true, mini.onSkip, Modifier.size(40.dp, 44.dp))
            TrackName(info, onClick = { mini.onOpen(info) }, Modifier.weight(1f))
            Position(progress)
            StopButton(mini.onStop, Modifier.size(48.dp, 44.dp))
        }
    }
}

/**
 * The button on the right edge, with the progress around it. A tap pauses or resumes and unfolds
 * the track's name and the stop button to its left for a moment; the button itself never moves.
 * Held, the button grows, glows and follows the finger up or down, and stays at the height it is left at.
 */
@Composable
private fun SideTab(
    mini: MiniPlayer,
    unfolded: Boolean,
    onUnfold: (Boolean) -> Unit,
    savedHeight: Float,
    onHeight: (Float) -> Unit,
) {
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

    // Kept here too, so the tab does not jump back while the new height is being stored.
    var height by remember(savedHeight) { mutableFloatStateOf(savedHeight) }
    /** The top the finger asks for while the tab is held, before any limit; null when it is not held. */
    var asked by remember { mutableStateOf<Float?>(null) }
    val lifted by animateFloatAsState(if (asked != null) 1f else 0f, label = "side tab lift")
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val bars = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val keyboard = WindowInsets.ime
    BoxWithConstraints(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        contentAlignment = Alignment.TopEnd,
    ) {
        // The only way the tab gets a place: whatever is stored or dragged, it ends within these limits.
        val limits = with(density) {
            val margin = SideTabMargin.toPx()
            val size = SideTabSize.toPx()
            SideTabLimits(
                min = bars.getTop(this) + margin,
                max = constraints.maxHeight - bars.getBottom(this) - margin - size,
                keyboardMax = {
                    val covered = keyboard.getBottom(this)
                    if (covered > 0) constraints.maxHeight - covered - ComposerRoom.toPx() - size else Float.POSITIVE_INFINITY
                },
            )
        }
        val currentLimits by rememberUpdatedState(limits)
        fun place(to: Float) {
            height = to.coerceIn(0f, 1f)
            onHeight(height)
        }
        val panel = (maxWidth - 72.dp).coerceAtMost(360.dp)
        AnimatedVisibility(
            visible = present,
            modifier = Modifier.offset { IntOffset(0, limits.top(height, asked).roundToInt()) },
            enter = slideInHorizontally { it } + fadeIn(),
            exit = slideOutHorizontally { it } + fadeOut(),
        ) {
            val info = shown?.info ?: return@AnimatedVisibility
            val progress = positionOf(mini, shown)
            val colors = MaterialTheme.colorScheme
            val glow = colors.primary
            val up = stringResource(R.string.mini_player_move_up)
            val down = stringResource(R.string.mini_player_move_down)
            /** Where the tab was when it was lifted: left there, nothing changed. */
            var origin by remember { mutableFloatStateOf(0f) }
            Surface(
                modifier = Modifier
                    .drawBehind {
                        if (lifted == 0f) return@drawBehind
                        // The aura of a held tab, around its button.
                        val center = Offset(size.width - SideTabSize.toPx() / 2, size.height / 2)
                        val radius = SideTabSize.toPx() * (0.6f + 0.6f * lifted)
                        val aura = Brush.radialGradient(
                            0.45f to glow.copy(alpha = 0.45f * lifted), 1f to glow.copy(alpha = 0f), center = center, radius = radius,
                        )
                        drawCircle(aura, radius, center)
                    }
                    .graphicsLayer {
                        val scale = 1f + HELD_GROWTH * lifted
                        scaleX = scale
                        scaleY = scale
                        transformOrigin = TransformOrigin(1f, 0.5f)
                    },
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
                            SkipButton(forward = false, { mini.onSkip(it); taps++ }, Modifier.size(40.dp, 48.dp))
                            SkipButton(forward = true, { mini.onSkip(it); taps++ }, Modifier.size(40.dp, 48.dp))
                        }
                    }
                    ToggleButton(
                        playing = shown.playing,
                        onClick = {
                            mini.onToggle()
                            taps++
                            onUnfold(true)
                        },
                        modifier = Modifier
                            .semantics {
                                customActions = listOf(
                                    CustomAccessibilityAction(up) { place(height - MOVE_STEP); true },
                                    CustomAccessibilityAction(down) { place(height + MOVE_STEP); true },
                                )
                            }
                            .holdToMove(
                                onLift = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onUnfold(false)
                                    origin = currentLimits.top(height, null)
                                    asked = origin
                                },
                                // The finger is measured inside the grown button, where distances look shorter.
                                onMove = { by -> asked = asked?.plus(by * (1f + HELD_GROWTH * lifted)) },
                                onDrop = { kept ->
                                    val to = asked
                                    asked = null
                                    if (kept && to != null && to != origin) place(currentLimits.heightAt(to))
                                },
                            )
                            .size(SideTabSize)
                            .drawBehind {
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

private val SideTabSize = 52.dp

/** Kept from the edges of the screen, so the tab is whole on it also while it is held and grows. */
private val SideTabMargin = 8.dp

/** Left over the keyboard for a chat's message field and its send button. */
private val ComposerRoom = 80.dp

/** How much a held tab grows, and one move of a screen reader. */
private const val HELD_GROWTH = 0.18f
private const val MOVE_STEP = 0.1f

/** The tops the side tab may have, in pixels. [keyboardMax] is read when it is placed: it follows the keyboard. */
private class SideTabLimits(val min: Float, val max: Float, val keyboardMax: () -> Float) {
    fun top(height: Float, asked: Float?): Float = sideTabTop(asked?.let(::heightAt) ?: height, min, max, keyboardMax())

    /** The height, from 0 to 1, of a tab whose top is at [top]. */
    fun heightAt(top: Float): Float = if (max <= min) 0f else ((top - min) / (max - min)).coerceIn(0f, 1f)
}

/**
 * The top of a side tab at [height] (0 to 1) of the way from [min] to [max], above the keyboard when
 * it is open. Always between [min] and [max], whatever comes: a tab off the screen could not be brought back.
 */
internal fun sideTabTop(height: Float, min: Float, max: Float, keyboardMax: Float): Float {
    val safe = if (height.isNaN()) DEFAULT_SIDE_PLAYER_HEIGHT else height.coerceIn(0f, 1f)
    val bottom = max.coerceAtLeast(min)
    return (min + safe * (bottom - min)).coerceAtMost(keyboardMax).coerceIn(min, bottom)
}

/**
 * Held for a moment, the element follows the finger up and down until it is let go. Once held, no
 * touch reaches what is inside: letting go is not a tap. [onDrop] gets false when the touch was taken away.
 */
@Composable
private fun Modifier.holdToMove(onLift: () -> Unit, onMove: (Float) -> Unit, onDrop: (kept: Boolean) -> Unit): Modifier {
    // The gesture outlives many compositions, and must not act on the height of an old one.
    val lift by rememberUpdatedState(onLift)
    val move by rememberUpdatedState(onMove)
    val drop by rememberUpdatedState(onDrop)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            var kept = false
            lift()
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val finger = event.changes.firstOrNull { it.id == down.id } ?: break
                    val moved = finger.positionChangeIgnoreConsumed().y
                    // Taken from another window: what follows is not the person's.
                    val taken = finger.isConsumed
                    event.changes.forEach { it.consume() }
                    if (taken) break
                    if (moved != 0f) move(moved)
                    if (!finger.pressed) {
                        kept = true
                        break
                    }
                }
            } finally {
                drop(kept)
            }
        }
    }
}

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
private fun SkipButton(forward: Boolean, onSkip: (Long) -> Unit, modifier: Modifier) {
    val by = if (forward) SKIP_MS else -SKIP_MS
    Box(modifier.clip(CircleShape).clickable(role = Role.Button) { onSkip(by) }, contentAlignment = Alignment.Center) {
        Icon(
            if (forward) Forward5Icon else Back5Icon,
            contentDescription = stringResource(if (forward) R.string.chat_media_forward else R.string.chat_media_back),
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}

/** A turning arrow around a 5: the core icon set has neither. */
private val Back5Icon: ImageVector by lazy {
    skipIcon("Back5", "M12,5V1L7,6l5,5V7c3.31,0 6,2.69 6,6s-2.69,6 -6,6s-6,-2.69 -6,-6H4c0,4.42 3.58,8 8,8s8,-3.58 8,-8s-3.58,-8 -8,-8z")
}

private val Forward5Icon: ImageVector by lazy {
    skipIcon("Forward5", "M12,5V1l5,5l-5,5V7c-3.31,0 -6,2.69 -6,6s2.69,6 6,6s6,-2.69 6,-6h2c0,4.42 -3.58,8 -8,8s-8,-3.58 -8,-8s3.58,-8 8,-8z")
}

private fun skipIcon(name: String, arrow: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(arrow), fill = SolidColor(Color.Black))
        .addPath(addPathNodes("M10,10h4v1.2h-2.7v1.2H14v4h-4v-1.2h2.7v-1.6H10z"), fill = SolidColor(Color.Black))
        .build()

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
