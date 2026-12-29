package dev.inaki.app.ui.lock

import android.app.Activity
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.biometric.BiometricManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import dev.inaki.app.R

/**
 * The app under its lock (S13). The app stays composed, so where the person was survives a lock.
 */
@Composable
fun LockGate(
    locked: Boolean,
    onUnlock: () -> Unit,
    onLeave: () -> Unit,
    /** The lock screen is shown: it may ask by itself (see [AutoPrompt]). */
    onShown: () -> Unit = onUnlock,
    /** Whether there is anything to ask yet: until the settings are known the app is only covered. */
    askable: Boolean = true,
    content: @Composable () -> Unit,
) {
    val focus = LocalFocusManager.current
    // A field focused when it locked would still take a hardware keyboard's keys.
    LaunchedEffect(locked) { if (locked) focus.clearFocus(force = true) }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .then(
                    if (locked) {
                        // Hidden from accessibility services, and no focus can enter it.
                        Modifier
                            .clearAndSetSemantics {}
                            .focusProperties { onEnter = { cancelFocusChange() } }
                            .focusGroup()
                    } else {
                        Modifier
                    },
                ),
        ) { content() }
        if (locked) LockScreen(askable = askable, onUnlock = onUnlock, onShown = onShown, onLeave = onLeave)
    }
}

/** Covers the app until the person unlocks it (S13). BACK leaves the app instead. */
@Composable
private fun LockScreen(askable: Boolean, onUnlock: () -> Unit, onShown: () -> Unit, onLeave: () -> Unit) {
    // Asked as soon as it locks: the button is for a prompt the person dismissed.
    LaunchedEffect(askable) { if (askable) onShown() }
    BackHandler(onBack = onLeave)
    Surface(
        Modifier
            .fillMaxSize()
            // Nothing under it can be touched.
            .clickable(remember { MutableInteractionSource() }, indication = null) {},
    ) {
        // Until the settings are known it only covers: the lock may well be off.
        if (askable) Box(contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.lock_title), style = MaterialTheme.typography.titleLarge)
                Button(onClick = onUnlock) { Text(stringResource(R.string.lock_unlock)) }
            }
        }
    }
}

/**
 * Whether the lock screen asks to unlock by itself: once per lock, also across a recreation (a
 * rotation would otherwise stack a second prompt; see [LockPromptModel]). The Desbloquear button
 * always asks.
 */
class AutoPrompt {
    private var asked = false

    fun shouldAsk(): Boolean {
        if (asked) return false
        asked = true
        return true
    }

    fun unlocked() {
        asked = false
    }
}

/**
 * With the lock on, the recent apps list shows no snapshot of what was on screen (S13). Android
 * 10–12 can only do that by securing the window, which blocks screenshots too.
 */
fun Activity.hideFromRecents(hide: Boolean) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        setRecentsScreenshotEnabled(!hide)
    } else if (hide) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    } else {
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}

enum class PromptOutcome { UNLOCK, ENABLE, SHARE, NONE }

/**
 * What a successful prompt does. Turning the lock on needs Ajustes to have asked for it: a prompt
 * left over from the lock screen must never turn it on by itself.
 */
fun promptSucceeded(locked: Boolean, enableRequested: Boolean, shareRequested: Boolean = false): PromptOutcome = when {
    locked -> PromptOutcome.UNLOCK
    enableRequested -> PromptOutcome.ENABLE
    shareRequested -> PromptOutcome.SHARE
    else -> PromptOutcome.NONE
}

/** Keeps [AutoPrompt] across a recreation (a rotation) but not after the process is gone. */
class LockPromptModel : ViewModel() {
    val autoPrompt = AutoPrompt()
}

/**
 * What the prompt's result does. [enableRequested] is set only by Ajustes and cleared by any result,
 * so a later prompt never turns the lock on by itself.
 */
class PromptRequests(
    enableRequested: Boolean = false,
    private val isLocked: () -> Boolean,
    private val unlock: () -> Unit,
    private val enable: () -> Unit,
    shareRequested: Boolean = false,
    private val share: () -> Unit = {},
) {
    var enableRequested = enableRequested
        private set

    /** Device tools asked to turn "Share with operators" on (operator-sharing S3). Same rules as [enableRequested]. */
    var shareRequested = shareRequested
        private set

    fun requestEnable() {
        enableRequested = true
    }

    fun requestShare() {
        shareRequested = true
    }

    fun succeeded() {
        val outcome = promptSucceeded(isLocked(), enableRequested, shareRequested)
        enableRequested = false
        shareRequested = false
        when (outcome) {
            PromptOutcome.UNLOCK -> unlock()
            PromptOutcome.ENABLE -> enable()
            PromptOutcome.SHARE -> share()
            PromptOutcome.NONE -> Unit
        }
    }

    fun failed() {
        enableRequested = false
        shareRequested = false
    }
}

/**
 * How the lock is opened (or turned on): asking with these authenticators, or [LetIn] when the
 * device has no screen lock. For turning it on, [LetIn] means it cannot be turned on.
 */
sealed interface UnlockRoute {
    data class Ask(val authenticators: Int) : UnlockRoute
    data object LetIn : UnlockRoute
}

/**
 * [status] is `BiometricManager.canAuthenticate` for [authenticators]. A screen lock always opens
 * the app: a biometric that is missing, broken or needs an update never locks the person out.
 */
fun unlockRoute(status: Int, deviceSecure: Boolean, sdk: Int, authenticators: Int): UnlockRoute = when {
    !deviceSecure -> UnlockRoute.LetIn
    status == BiometricManager.BIOMETRIC_SUCCESS -> UnlockRoute.Ask(authenticators)
    // The screen lock alone can be asked for from Android 11 on.
    sdk >= Build.VERSION_CODES.R -> UnlockRoute.Ask(BiometricManager.Authenticators.DEVICE_CREDENTIAL)
    else -> UnlockRoute.Ask(authenticators)
}
