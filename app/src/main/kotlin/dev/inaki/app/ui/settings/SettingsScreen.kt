package dev.inaki.app.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.inaki.app.R
import dev.inaki.app.data.lock.LockSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** What Ajustes changes; the activity asks the person to authenticate before turning the lock on. */
interface LockControl {
    val settings: Flow<LockSettings>

    /** Turns the lock on once the person authenticates; [onNoDeviceLock] when the device has no screen lock. */
    fun enable(onNoDeviceLock: () -> Unit)

    fun disable()

    fun setTimeout(minutes: Int)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(lock: LockControl, onBack: () -> Unit) {
    val settings by lock.settings.collectAsStateWithLifecycle(LockSettings())
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val noDeviceLock = stringResource(R.string.settings_lock_unavailable)
    val onNoDeviceLock: () -> Unit = { scope.launch { snackbar.showSnackbar(noDeviceLock) } }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .toggleable(settings.enabled, role = Role.Switch) { on ->
                        if (on) lock.enable(onNoDeviceLock) else lock.disable()
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.settings_lock), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.settings_lock_detail),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = settings.enabled, onCheckedChange = null)
            }
            if (settings.enabled) {
                Text(
                    stringResource(R.string.settings_lock_after),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                )
                LockSettings.TIMEOUT_CHOICES.forEach { minutes ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(settings.timeoutMinutes == minutes, role = Role.RadioButton) {
                                lock.setTimeout(minutes)
                            }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = settings.timeoutMinutes == minutes, onClick = null)
                        Text(
                            stringResource(R.string.settings_lock_minutes, minutes),
                            modifier = Modifier.padding(start = 16.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Covers the app until the person unlocks it (S13). BACK leaves the app instead. */
@Composable
fun LockScreen(locked: Boolean, onUnlock: () -> Unit, onLeave: () -> Unit) {
    // Asked as soon as it locks: the button is for a prompt the person dismissed.
    LaunchedEffect(locked) { if (locked) onUnlock() }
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
