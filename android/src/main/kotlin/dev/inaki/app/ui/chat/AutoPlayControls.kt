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
import android.os.Build
import dev.inaki.app.R
import dev.inaki.app.playback.AutoPlayStore
import dev.inaki.app.playback.listeningMinutesLeft
import dev.inaki.app.playback.untilNextListeningMinute
import dev.inaki.app.ui.settings.DeviceToolPermissions
import dev.inaki.app.ui.settings.DeviceToolSwitch
import dev.inaki.app.ui.settings.PermissionState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the chat shows of its auto-play (audio-autoplay S1, S2, S5). */
data class AutoPlayState(
    val on: Boolean = false,
    /** Whole minutes left in the listening window; 0 once it ran out (S2). */
    val minutesLeft: Int = 0,
    /** The offer to turn background mode on is shown (S5). */
    val offering: Boolean = false,
    /** The permissions the screen asks now for background mode, one system request; null when none. */
    val asking: List<String>? = null,
    /** Background location was refused: location works only while the app is open. */
    val locationNote: Boolean = false,
)

/**
 * One chat's auto-play switch (S1). Turned on while background mode is off, it first offers that
 * mode (S5): without it no reply is heard with the screen locked. Background mode is turned on as
 * the Settings switch does it: its permissions asked first, and it stays off without notifications.
 */
class AutoPlayViewModel(
    private val serverId: String,
    private val sessionId: String,
    private val store: AutoPlayStore,
    /** Background mode ("Funcionar en segundo plano") and whether any agent uses location. */
    settings: Flow<PermissionState>,
    /** Turns "Funcionar en segundo plano" on. */
    private val enableBackground: suspend () -> Unit,
    private val permissions: DeviceToolPermissions = DeviceToolPermissions(Build.VERSION.SDK_INT),
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val mutable = MutableStateFlow(AutoPlayState())
    val state: StateFlow<AutoPlayState> = mutable.asStateFlow()

    private val settings = settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The permission requests of "Activar" still to ask, and what the earlier ones granted. */
    private var rounds: List<List<String>> = emptyList()
    private var granted: Set<String> = emptySet()

    init {
        // The strip counts the window down by minutes, also while the chat is open (S2, S3).
        viewModelScope.launch {
            store.opened(serverId, sessionId).collectLatest { opened ->
                if (opened == null) return@collectLatest mutable.update { it.copy(on = false, minutesLeft = 0) }
                while (true) {
                    mutable.update { it.copy(on = true, minutesLeft = listeningMinutesLeft(opened, clock())) }
                    delay(untilNextListeningMinute(opened, clock()) ?: break)
                }
            }
        }
    }

    /** The person sent a message in this chat (text, voice or shared files): the window opens again (S3). */
    fun messageSent() {
        viewModelScope.launch { store.reopen(serverId, sessionId, at = clock()) }
    }

    /** The menu's switch. */
    fun toggle() {
        if (state.value.on) return turnOff()
        viewModelScope.launch {
            if (current().background) turnOn() else mutable.update { it.copy(offering = true) }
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

    /**
     * The offer's "Activar": the permissions background mode needs are asked first, as in Settings
     * (the screen asks each [AutoPlayState.asking] and answers with [permissionsAnswered]).
     */
    fun playInBackground() {
        mutable.update { it.copy(offering = false) }
        viewModelScope.launch {
            rounds = permissions.plan(DeviceToolSwitch.BACKGROUND, current())
            granted = emptySet()
            nextRound()
        }
    }

    /** The permission request shown last was answered; [result] holds what was granted. */
    fun permissionsAnswered(result: Set<String>) {
        granted = granted + result
        rounds = rounds.drop(1)
        viewModelScope.launch { nextRound() }
    }

    fun dismissLocationNote() = mutable.update { it.copy(locationNote = false) }

    /**
     * Asks the next request; with none left, background mode goes on as the Settings switch decides
     * (not without notifications) and auto-play goes on anyway: at worst it plays with the app open.
     */
    private suspend fun nextRound() {
        val round = rounds.firstOrNull()
        mutable.update { it.copy(asking = round) }
        if (round != null) return
        val outcome = permissions.outcome(DeviceToolSwitch.BACKGROUND, current(), granted)
        if (outcome.enable) enableBackground()
        mutable.update { it.copy(locationNote = outcome.locationNote) }
        turnOn()
    }

    private suspend fun current(): PermissionState = settings.first { it != null }!!

    /** The offer dismissed: nothing changes. */
    fun dismissOffer() = mutable.update { it.copy(offering = false) }

    /** Turning it on opens the window (S3). */
    private suspend fun turnOn() = store.turnOn(serverId, sessionId, at = clock())
}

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
