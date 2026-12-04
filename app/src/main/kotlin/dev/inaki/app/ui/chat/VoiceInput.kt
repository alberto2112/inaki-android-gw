package dev.inaki.app.ui.chat

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.inaki.app.R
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

/**
 * Hold to record a voice note, release to send it (RF-I2, like Telegram). The first press asks
 * for the microphone; a press too short to be a note says how it works instead of sending.
 */
@Composable
internal fun VoiceButton(onVoice: (Upload) -> Unit, onRecording: (Boolean) -> Unit) {
    val context = LocalContext.current
    val recorder = remember { VoiceRecorder(context.applicationContext) }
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

    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(if (recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            .semantics {
                contentDescription = holdHint
                role = Role.Button
            }
            .pointerInput(granted) {
                detectTapGestures(onPress = {
                    if (!granted) {
                        ask.launch(Manifest.permission.RECORD_AUDIO)
                        return@detectTapGestures
                    }
                    if (!recorder.start()) return@detectTapGestures
                    recording = true
                    recordingChanged(true)
                    val released = tryAwaitRelease()
                    recording = false
                    recordingChanged(false)
                    if (!released) {
                        recorder.cancel()
                        return@detectTapGestures
                    }
                    val note = recorder.stop()
                    if (note == null) Toast.makeText(context, holdHint, Toast.LENGTH_SHORT).show() else send(note)
                })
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
