package dev.inaki.desktop.audio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import dev.inaki.app.playback.AutoPlayStore
import dev.inaki.app.playback.listeningMinutesLeft
import dev.inaki.app.playback.untilNextListeningMinute
import dev.inaki.desktop.artifacts.MenuOverPage
import dev.inaki.desktop.resources.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The minutes the audio replies of [session] go on playing by themselves without another message;
 * null while they do not play by themselves.
 */
@Composable
internal fun listeningMinutes(store: AutoPlayStore, session: Pair<String, String>): State<Int?> = produceState<Int?>(null, store, session) {
    store.opened(session.first, session.second).collectLatest { opened ->
        if (opened == null) {
            value = null
            return@collectLatest
        }
        while (true) {
            val now = System.currentTimeMillis()
            value = listeningMinutesLeft(opened, now)
            // Never a long wait: the clock of the waits stops while the computer sleeps.
            delay(minOf(untilNextListeningMinute(opened, now) ?: break, 10_000))
        }
    }
}

/** How the audios of the app play: by themselves in [session], and one after another in all of them. */
@Composable
internal fun AudioMenu(audio: Audio, session: Pair<String, String>, listening: Boolean) {
    val cascade by audio.settings.cascade.collectAsState(false)
    var open by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Box {
        IconButton(onClick = { open = true }) {
            Icon(
                HeadphonesIcon,
                contentDescription = stringResource(Res.string.audio_menu),
                tint = if (listening || cascade) MaterialTheme.colorScheme.primary else LocalContentColor.current,
            )
        }
        MenuOverPage {
            DropdownMenu(open, onDismissRequest = { open = false }) {
                Choice(Res.string.auto_play, Res.string.auto_play_detail, listening) {
                    scope.launch {
                        val (server, id) = session
                        if (listening) audio.listening.turnOff(server, id) else audio.listening.turnOn(server, id, at = System.currentTimeMillis())
                    }
                    open = false
                }
                Choice(Res.string.cascade, Res.string.cascade_detail, cascade) {
                    scope.launch { audio.settings.setCascade(!cascade) }
                    open = false
                }
            }
        }
    }
}

@Composable
private fun Choice(title: StringResource, detail: StringResource, on: Boolean, onClick: () -> Unit) = DropdownMenuItem(
    text = {
        Column(Modifier.widthIn(max = 320.dp).padding(vertical = 6.dp)) {
            Text(stringResource(title))
            Text(stringResource(detail), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    },
    onClick = onClick,
    modifier = Modifier.semantics {
        role = Role.Checkbox
        toggleableState = ToggleableState(on)
    },
    // It shows a state; the whole row is what is pressed.
    trailingIcon = { Checkbox(on, onCheckedChange = null) },
)

/** Over the conversation while its audio replies play by themselves: for how long, and the way to end it. */
@Composable
internal fun ListeningStrip(minutes: Int, onTurnOff: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(HeadphonesIcon, contentDescription = null, Modifier.size(18.dp))
            Text(
                if (minutes > 0) pluralStringResource(Res.plurals.auto_play_left, minutes, minutes) else stringResource(Res.string.auto_play_paused),
                Modifier.weight(1f).padding(horizontal = 10.dp),
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = onTurnOff) { Text(stringResource(Res.string.auto_play_off)) }
        }
    }
}
