package dev.inaki.app.ui.lock

import androidx.activity.compose.BackHandler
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
import dev.inaki.app.R

/**
 * The app under its lock (S13). The app stays composed, so where the person was survives a lock.
 */
@Composable
fun LockGate(locked: Boolean, onUnlock: () -> Unit, onLeave: () -> Unit, content: @Composable () -> Unit) {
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
        if (locked) LockScreen(onUnlock = onUnlock, onLeave = onLeave)
    }
}

/** Covers the app until the person unlocks it (S13). BACK leaves the app instead. */
@Composable
private fun LockScreen(onUnlock: () -> Unit, onLeave: () -> Unit) {
    // Asked as soon as it locks: the button is for a prompt the person dismissed.
    LaunchedEffect(Unit) { onUnlock() }
    BackHandler(onBack = onLeave)
    Surface(
        Modifier
            .fillMaxSize()
            // Nothing under it can be touched.
            .clickable(remember { MutableInteractionSource() }, indication = null) {},
    ) {
        Box(contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.lock_title), style = MaterialTheme.typography.titleLarge)
                Button(onClick = onUnlock) { Text(stringResource(R.string.lock_unlock)) }
            }
        }
    }
}
