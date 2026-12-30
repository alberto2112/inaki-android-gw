package dev.inaki.app.ui.chat

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.core.content.ContextCompat
import dev.inaki.app.R
import dev.inaki.app.data.voice.NoteRecorder
import dev.inaki.app.data.voice.VoiceRecorder
import dev.inaki.core.api.Upload
import kotlinx.coroutines.delay
import kotlin.math.sqrt

private fun glyph(name: String, path: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(path), fill = SolidColor(Color.Black))
        .build()

/** Material's "mic" glyph (Apache 2.0); the icon set the app ships does not include it. */
internal val MicIcon: ImageVector by lazy {
    glyph(
        "Mic",
        "M12,14c1.66,0 2.99,-1.34 2.99,-3L15,5c0,-1.66 -1.34,-3 -3,-3S9,3.34 9,5v6c0,1.66 1.34,3 3,3z" +
            "M17.3,11c0,3 -2.54,5.1 -5.3,5.1S6.7,14 6.7,11L5,11c0,3.41 2.72,6.23 6,6.72L11,21h2v-3.28" +
            "c3.28,-0.48 6,-3.3 6,-6.72h-1.7z",
    )
}

/** Material's "lock_open" glyph (Apache 2.0). */
private val LockOpenIcon: ImageVector by lazy {
    glyph(
        "LockOpen",
        "M12,17c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2zM18,8h-1V6c0,-2.76 -2.24,-5 -5,-5S7,3.24 7,6h1.9" +
            "c0,-1.71 1.39,-3.1 3.1,-3.1 1.71,0 3.1,1.39 3.1,3.1v2H6c-1.1,0 -2,0.9 -2,2v10c0,1.1 0.9,2 2,2h12" +
            "c1.1,0 2,-0.9 2,-2V10c0,-1.1 -0.9,-2 -2,-2zM18,20H6V10h12v10z",
    )
}

/** How far the finger slides toward the start of the line to throw the note away. */
private val DiscardSlide = 100.dp

/** How far the finger slides up to lock the recording, so it goes on without the finger. */
private val LockSlide = 80.dp

/** How many level readings the locked recording keeps for its waveform. */
private const val MAX_LEVELS = 64

internal enum class VoiceMode { IDLE, HOLDING, LOCKED, PAUSED }

/**
 * One voice note being made in the composer. Holding the mic records; letting go sends.
 * Sliding toward the start of the line by [DiscardSlide] throws it away, sliding up by
 * [LockSlide] locks it: it goes on hands-free until Send sends it or the bin throws it away,
 * and the mic's place pauses and resumes it.
 */
@Stable
internal class VoiceNote(private val recorder: NoteRecorder) {
    var mode by mutableStateOf(VoiceMode.IDLE)
        private set

    /** How far the finger went toward the start of the line and up, in px, the weaker one damped. */
    var slide by mutableFloatStateOf(0f)
        private set
    var lift by mutableFloatStateOf(0f)
        private set

    /** 0 to 1: how close the finger is to locking and to throwing the note away. */
    var lockProgress by mutableFloatStateOf(0f)
        private set
    var discardProgress by mutableFloatStateOf(0f)
        private set

    var elapsed by mutableLongStateOf(0L)
        private set
    val levels = mutableStateListOf<Float>()

    val active: Boolean get() = mode != VoiceMode.IDLE
    val locked: Boolean get() = mode == VoiceMode.LOCKED || mode == VoiceMode.PAUSED

    fun begin(lockedAtOnce: Boolean): Boolean {
        if (!recorder.start()) return false
        levels.clear()
        elapsed = 0
        settle()
        mode = if (lockedAtOnce) VoiceMode.LOCKED else VoiceMode.HOLDING
        return true
    }

    fun dragTo(back: Float, up: Float, discardPx: Float, lockPx: Float) {
        if (back > up) {
            slide = back
            lift = up * DAMPING
        } else {
            slide = back * DAMPING
            lift = up
        }
        discardProgress = (back / discardPx).coerceIn(0f, 1f)
        lockProgress = (up / lockPx).coerceIn(0f, 1f)
    }

    fun lock() {
        settle()
        mode = VoiceMode.LOCKED
    }

    fun togglePause() {
        when (mode) {
            VoiceMode.LOCKED -> {
                recorder.pause()
                mode = VoiceMode.PAUSED
            }
            VoiceMode.PAUSED -> {
                recorder.resume()
                mode = VoiceMode.LOCKED
            }
            else -> Unit
        }
    }

    fun discard() {
        recorder.cancel()
        reset()
    }

    /** The note, or null when it was too short to be one. */
    fun finish(): Upload? {
        val note = recorder.stop()
        reset()
        return note
    }

    fun tick() {
        elapsed = recorder.recordedMillis()
        if (mode == VoiceMode.PAUSED) return
        levels.add(recorder.level())
        if (levels.size > MAX_LEVELS) levels.removeAt(0)
    }

    private fun settle() {
        slide = 0f
        lift = 0f
        lockProgress = 0f
        discardProgress = 0f
    }

    private fun reset() {
        settle()
        mode = VoiceMode.IDLE
    }

    private companion object {
        /** The axis the finger is not following moves only this much, so the gesture reads as one way. */
        const val DAMPING = 0.25f
    }
}

/** The composer's voice note, made with [recorder] (the device's microphone unless a test gives one). */
@Composable
internal fun rememberVoiceNote(recorder: NoteRecorder? = null): VoiceNote {
    val context = LocalContext.current
    val used = recorder ?: remember { VoiceRecorder(context.applicationContext) }
    val note = remember(used) { VoiceNote(used) }
    DisposableEffect(used) { onDispose { used.cancel() } }
    LaunchedEffect(note, note.active) {
        while (note.active) {
            note.tick()
            delay(TICK_MILLIS)
        }
    }
    return note
}

private const val TICK_MILLIS = 100L

/** "0:07": how long the note is. */
internal fun noteTime(millis: Long): String {
    val seconds = millis / 1000
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

/**
 * The mic inside the composer's field (RF-I2). Holding it records, as [VoiceNote] describes;
 * while a locked note records it pauses and resumes it. The first press asks for the microphone;
 * a press too short to be a note says how it works instead of sending. Without a gesture
 * (TalkBack, a keyboard) activating it starts a locked note.
 */
@Composable
internal fun VoiceMic(note: VoiceNote, onVoice: (Upload) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val micNeeded = stringResource(R.string.chat_mic_needed)
    val tapHint = stringResource(R.string.chat_record_hint)
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        if (!ok) Toast.makeText(context, micNeeded, Toast.LENGTH_SHORT).show()
    }
    val send by rememberUpdatedState(onVoice)
    val towardStart = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 1f else -1f
    val label = stringResource(
        when (note.mode) {
            VoiceMode.LOCKED -> R.string.chat_record_pause
            VoiceMode.PAUSED -> R.string.chat_record_resume
            else -> R.string.chat_record
        },
    )
    val colors = MaterialTheme.colorScheme

    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .semantics {
                contentDescription = label
                role = Role.Button
                onClick(label) {
                    when (note.mode) {
                        VoiceMode.IDLE -> if (granted) note.begin(lockedAtOnce = true) else ask.launch(Manifest.permission.RECORD_AUDIO)
                        VoiceMode.LOCKED, VoiceMode.PAUSED -> note.togglePause()
                        VoiceMode.HOLDING -> Unit
                    }
                    true
                }
            }
            .pointerInput(note, granted, towardStart) {
                val discardPx = DiscardSlide.toPx()
                val lockPx = LockSlide.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (note.locked) {
                        waitForUpOrCancellation()?.let {
                            it.consume()
                            note.togglePause()
                        }
                        return@awaitEachGesture
                    }
                    if (note.active) return@awaitEachGesture
                    if (!granted) {
                        ask.launch(Manifest.permission.RECORD_AUDIO)
                        return@awaitEachGesture
                    }
                    if (!note.begin(lockedAtOnce = false)) return@awaitEachGesture
                    down.consume()
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                        // Gone, or lifted by the system cancelling the press (Compose hands that over
                        // already consumed; a real lift is not): the note is not the person's to send.
                        if (change == null || (!change.pressed && change.isConsumed)) {
                            note.discard()
                            break
                        }
                        if (!change.pressed) {
                            val made = note.finish()
                            if (made == null) Toast.makeText(context, tapHint, Toast.LENGTH_SHORT).show() else send(made)
                            break
                        }
                        change.consume()
                        val back = (change.position.x - down.position.x) * towardStart
                        val up = down.position.y - change.position.y
                        if (up >= lockPx) {
                            note.lock()
                            break
                        }
                        if (back >= discardPx) {
                            note.discard()
                            break
                        }
                        note.dragTo(back.coerceAtLeast(0f), up.coerceAtLeast(0f), discardPx, lockPx)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (note.mode == VoiceMode.LOCKED) PauseIcon else MicIcon,
            contentDescription = null,
            tint = if (note.locked) colors.error else colors.onSurfaceVariant,
            modifier = Modifier.alpha(if (note.mode == VoiceMode.HOLDING) 0f else 1f),
        )
        if (note.mode == VoiceMode.HOLDING) HoldOverlay(note, towardStart)
    }
}

/**
 * While the mic is held: the mic grown into a red disc that follows the finger, and above it the
 * lock, with arrows rising toward it, saying a slide up keeps the recording going.
 */
@Composable
private fun HoldOverlay(note: VoiceNote, towardStart: Float) {
    val density = LocalDensity.current
    val colors = MaterialTheme.colorScheme
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(280)) }
    val arrows = rememberInfiniteTransition(label = "lock arrows")
    val rise by arrows.animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart), label = "rise")
    // The disc's center sits on the mic's: it is DiscSize tall and the mic 48 dp.
    val below = with(density) { ((DiscSize - 48.dp) / 2).roundToPx() }

    Popup(
        alignment = Alignment.BottomCenter,
        offset = IntOffset(0, below),
        properties = PopupProperties(focusable = false, clippingEnabled = false),
    ) {
        Box(Modifier.width(OverlayWidth).height(DiscSize + LockGap + PillHeight + 8.dp)) {
            Surface(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 8.dp)
                    .graphicsLayer {
                        alpha = shown.value
                        translationY = (1f - shown.value) * 18.dp.toPx()
                    },
                shape = RoundedCornerShape(22.dp),
                color = colors.surfaceContainerLowest,
                contentColor = colors.onSurfaceVariant,
                shadowElevation = 6.dp,
            ) {
                Column(
                    Modifier.width(44.dp).height(PillHeight).padding(top = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val grow = 1f + note.lockProgress * 0.18f
                    Icon(LockOpenIcon, null, Modifier.size(22.dp).graphicsLayer { scaleX = grow; scaleY = grow })
                    Spacer(Modifier.height(4.dp))
                    listOf(0f, 0.35f).forEach { lag ->
                        val phase = (rise + lag) % 1f
                        Icon(
                            Icons.Filled.KeyboardArrowUp,
                            null,
                            Modifier.size(22.dp).graphicsLayer {
                                translationY = (0.5f - phase) * 12.dp.toPx()
                                alpha = (1f - note.lockProgress) * (if (phase < 0.4f) phase / 0.4f else (1f - phase) / 0.6f)
                            },
                        )
                    }
                }
            }
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .graphicsLayer {
                        translationX = note.slide * towardStart
                        translationY = -note.lift
                    }
                    .size(DiscSize)
                    .background(colors.error, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(MicIcon, null, Modifier.size(30.dp), tint = colors.onError)
            }
        }
    }
}

private val DiscSize = 76.dp
private val PillHeight = 116.dp
private val LockGap = 16.dp

/** Wide enough for the disc to follow the finger the whole way to discarding. */
private val OverlayWidth = DiscSize + DiscardSlide * 2 + 40.dp

/** A dot that blinks while sound is taken, grey and still while paused. */
@Composable
private fun RecordingDot(paused: Boolean) {
    val colors = MaterialTheme.colorScheme
    val blink = rememberInfiniteTransition(label = "dot")
    val fade by blink.animateFloat(1f, 0.25f, infiniteRepeatable(tween(550), RepeatMode.Reverse), label = "fade")
    Box(
        Modifier
            .size(10.dp)
            .graphicsLayer { alpha = if (paused) 1f else fade }
            .background(if (paused) colors.onSurfaceVariant else colors.error, CircleShape),
    )
}

/** What the field shows while a note records, in place of the text: the time and how to go on. */
@Composable
internal fun RecordingBar(note: VoiceNote, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val towardStart = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 1f else -1f
    val paused = note.mode == VoiceMode.PAUSED
    Row(modifier.height(56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (note.locked) {
            IconButton(onClick = note::discard) {
                Icon(Icons.Filled.Delete, stringResource(R.string.chat_record_discard), tint = colors.onSurfaceVariant)
            }
        } else {
            Spacer(Modifier.width(8.dp))
        }
        RecordingDot(paused)
        Text(
            noteTime(note.elapsed),
            style = MaterialTheme.typography.bodyLarge,
            color = if (paused) colors.onSurfaceVariant else colors.onSurface,
        )
        if (note.locked) {
            Waveform(note.levels, if (paused) colors.onSurfaceVariant else colors.error, Modifier.weight(1f).height(32.dp))
        } else {
            val nudge = rememberInfiniteTransition(label = "nudge")
            val shift by nudge.animateFloat(0f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "shift")
            Row(
                Modifier
                    .weight(1f)
                    .graphicsLayer {
                        translationX = (note.slide * 0.7f + shift * 6.dp.toPx()) * towardStart
                        alpha = 1f - note.discardProgress * 0.85f
                    },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, null, tint = colors.onSurfaceVariant)
                Text(
                    stringResource(R.string.chat_slide_cancel),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The microphone's level over the last moments, newest at the end of the line. */
@Composable
private fun Waveform(levels: List<Float>, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val bar = 3.dp.toPx()
        val step = bar + 2.dp.toPx()
        val fits = (size.width / step).toInt()
        val shown = levels.takeLast(fits)
        val minimum = 4.dp.toPx()
        val rtl = layoutDirection == LayoutDirection.Rtl
        shown.forEachIndexed { i, level ->
            val h = (sqrt(level) * size.height).coerceIn(minimum, size.height)
            val fromEnd = (shown.size - 1 - i) * step
            val x = if (rtl) fromEnd else size.width - bar - fromEnd
            drawRoundRect(color, Offset(x, (size.height - h) / 2), Size(bar, h), CornerRadius(bar / 2))
        }
    }
}
