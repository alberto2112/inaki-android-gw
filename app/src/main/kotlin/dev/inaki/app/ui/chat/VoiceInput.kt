package dev.inaki.app.ui.chat

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.inaki.app.R
import dev.inaki.app.data.voice.NoteRecorder
import dev.inaki.app.data.voice.VoiceRecorder
import dev.inaki.core.api.Upload

/** Material's "mic" glyph (Apache 2.0); the icon set the app ships does not include it. */
internal val MicIcon: ImageVector by lazy {
    ImageVector.Builder("Mic", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            addPathNodes(
                "M12,14c1.66,0 2.99,-1.34 2.99,-3L15,5c0,-1.66 -1.34,-3 -3,-3S9,3.34 9,5v6c0,1.66 1.34,3 3,3z" +
                    "M17.3,11c0,3 -2.54,5.1 -5.3,5.1S6.7,14 6.7,11L5,11c0,3.41 2.72,6.23 6,6.72L11,21h2v-3.28" +
                    "c3.28,-0.48 6,-3.3 6,-6.72h-1.7z",
            ),
            fill = SolidColor(Color.Black),
        )
        .build()
}

/** How far the finger slides toward the start of the line to throw the note away. */
private val DiscardSlide = 100.dp

/**
 * Hold to record a voice note, release to send it (RF-I2, like Telegram). Sliding toward the
 * start of the line by [DiscardSlide] throws the note away at once; drifting anywhere else while
 * holding keeps it. The first press asks for the microphone; a press too short to be a note says
 * how it works instead of sending.
 */
@Composable
internal fun VoiceButton(
    onVoice: (Upload) -> Unit,
    onRecording: (Boolean) -> Unit,
    recorder: NoteRecorder? = null,
) {
    val context = LocalContext.current
    val recorder = recorder ?: remember { VoiceRecorder(context.applicationContext) }
    DisposableEffect(recorder) { onDispose { recorder.cancel() } }
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val micNeeded = stringResource(R.string.chat_mic_needed)
    val holdHint = stringResource(R.string.chat_record)
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        if (!ok) Toast.makeText(context, micNeeded, Toast.LENGTH_SHORT).show()
    }
    val send by rememberUpdatedState(onVoice)
    val recordingChanged by rememberUpdatedState(onRecording)
    var recording by remember { mutableStateOf(false) }
    val towardStart = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 1f else -1f

    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(if (recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            .semantics {
                contentDescription = holdHint
                role = Role.Button
            }
            .pointerInput(granted, towardStart) {
                val discardPx = DiscardSlide.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (!granted) {
                        ask.launch(Manifest.permission.RECORD_AUDIO)
                        return@awaitEachGesture
                    }
                    if (!recorder.start()) return@awaitEachGesture
                    recording = true
                    recordingChanged(true)
                    var keep = false
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                keep = true
                                break
                            }
                            if ((change.position.x - down.position.x) * towardStart >= discardPx) break
                        }
                    } finally {
                        recording = false
                        recordingChanged(false)
                        if (!keep) recorder.cancel()
                    }
                    if (!keep) return@awaitEachGesture
                    val note = recorder.stop()
                    if (note == null) Toast.makeText(context, holdHint, Toast.LENGTH_SHORT).show() else send(note)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            MicIcon,
            contentDescription = null,
            tint = if (recording) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary,
        )
    }
}
