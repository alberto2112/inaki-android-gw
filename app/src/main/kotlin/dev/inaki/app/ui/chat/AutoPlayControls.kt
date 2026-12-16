package dev.inaki.app.ui.chat

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.inaki.app.R
import dev.inaki.app.playback.AutoPlayStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the chat shows of its auto-play (audio-autoplay S1, S2, S5). */
data class AutoPlayState(
    val on: Boolean = false,
    /** Whole minutes left in the listening window; 0 once it ran out (S2). */
    val minutesLeft: Int = 0,
    /** The offer to turn background mode on is shown (S5). */
    val offering: Boolean = false,
)

/**
 * One chat's auto-play switch (S1). Turned on while background mode is off, it first offers that
 * mode (S5): without it no reply is heard with the screen locked.
 */
class AutoPlayViewModel(
    private val serverId: String,
    private val sessionId: String,
    private val store: AutoPlayStore,
    /** Whether "Funcionar en segundo plano" is on. */
    private val background: Flow<Boolean>,
    /** Turns "Funcionar en segundo plano" on. */
    private val enableBackground: suspend () -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val mutable = MutableStateFlow(AutoPlayState())
    val state: StateFlow<AutoPlayState> = mutable.asStateFlow()

    init {
        viewModelScope.launch {
            store.opened(serverId, sessionId).collect { opened ->
                mutable.update { it.copy(on = opened != null, minutesLeft = opened?.let(::minutesLeft) ?: 0) }
            }
        }
    }

    /** The menu's switch. */
    fun toggle() {
        if (state.value.on) return turnOff()
        viewModelScope.launch {
            if (background.first()) turnOn() else mutable.update { it.copy(offering = true) }
        }
    }

    /** The strip's "Desactivar", or the switch going off. */
    fun turnOff() {
        viewModelScope.launch { store.turnOff(serverId, sessionId) }
    }

    /** The offer's "Solo con la app abierta": background mode stays as it is. */
    fun playOnlyInApp() {
        mutable.update { it.copy(offering = false) }
        viewModelScope.launch { turnOn() }
    }

    /** The offer's "Activar": background mode and auto-play on. */
    fun playInBackground() {
        mutable.update { it.copy(offering = false) }
        viewModelScope.launch {
            enableBackground()
            turnOn()
        }
    }

    /** The offer dismissed: nothing changes. */
    fun dismissOffer() = mutable.update { it.copy(offering = false) }

    private suspend fun turnOn() = store.turnOn(serverId, sessionId, at = clock())

    private fun minutesLeft(opened: Long): Int = listeningMinutesLeft(opened, clock())
}

/** Whole minutes left of a listening window opened at [opened], at [now]; 0 once it ran out (S3). */
internal fun listeningMinutesLeft(opened: Long, now: Long): Int {
    val left = opened + LISTENING_WINDOW_MS - now
    return if (left <= 0) 0 else ((left + MINUTE_MS - 1) / MINUTE_MS).toInt()
}

/** The listening window (S3): 7 minutes after the person's last message. */
internal const val LISTENING_WINDOW_MS = 7 * 60_000L
private const val MINUTE_MS = 60_000L

/** Under the top bar while auto-play is on (S2): how long the window has left, and a way to turn it off. */
@Composable
internal fun AutoPlayStrip(minutesLeft: Int, onTurnOff: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(HeadphonesIcon, contentDescription = null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Text(
                if (minutesLeft > 0) {
                    pluralStringResource(R.plurals.chat_auto_play_left, minutesLeft, minutesLeft)
                } else {
                    stringResource(R.string.chat_auto_play_paused)
                },
                Modifier.weight(1f).padding(horizontal = 10.dp),
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = onTurnOff) { Text(stringResource(R.string.chat_auto_play_off)) }
        }
    }
}

/** Offered when auto-play is turned on while background mode is off (S5). Dismissing it changes nothing. */
@Composable
internal fun BackgroundOfferDialog(onOnlyInApp: () -> Unit, onBackground: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(HeadphonesIcon, contentDescription = null) },
        title = { Text(stringResource(R.string.chat_auto_play_offer_title)) },
        text = { Text(stringResource(R.string.chat_auto_play_offer_text)) },
        dismissButton = { TextButton(onClick = onOnlyInApp) { Text(stringResource(R.string.chat_auto_play_offer_app_only)) } },
        confirmButton = { TextButton(onClick = onBackground) { Text(stringResource(R.string.chat_auto_play_offer_background)) } },
    )
}

/** Material's "headphones" glyph (Apache 2.0); the icon set the app ships does not include it. */
internal val HeadphonesIcon: ImageVector by lazy {
    ImageVector.Builder("Headphones", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            addPathNodes(
                "M12,1c-4.97,0 -9,4.03 -9,9v7c0,1.66 1.34,3 3,3h3v-8H5v-2c0,-3.87 3.13,-7 7,-7s7,3.13 7,7v2h-4v8h3" +
                    "c1.66,0 3,-1.34 3,-3v-7c0,-4.97 -4.03,-9 -9,-9z",
            ),
            fill = SolidColor(Color.Black),
        )
        .build()
}
