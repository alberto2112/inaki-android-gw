package dev.inaki.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import dev.inaki.app.ui.common.DismissibleSnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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

    /**
     * Asks the device lock and turns "Share with operators" on once it passes (operator-sharing S3);
     * [onNoDeviceLock] when the device has no screen lock to ask.
     */
    fun confirmSharing(onNoDeviceLock: () -> Unit) = onNoDeviceLock()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    lock: LockControl,
    onBack: () -> Unit,
    onOpenDeviceTools: (() -> Unit)? = null,
    /** "Servers in tabs" (server-tabs S1); no row when null. */
    serversInTabs: Boolean? = null,
    onServersInTabs: (Boolean) -> Unit = {},
    /** App language (tag, null = system); no row when [onLanguage] is null. */
    language: String? = null,
    onLanguage: ((String?) -> Unit)? = null,
) {
    var pickingLanguage by remember { mutableStateOf(false) }
    val settings by lock.settings.collectAsStateWithLifecycle(LockSettings())
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val noDeviceLock = stringResource(R.string.settings_lock_unavailable)
    val onNoDeviceLock: () -> Unit = { scope.launch { snackbar.showSnackbar(noDeviceLock) } }
    Scaffold(
        snackbarHost = { DismissibleSnackbarHost(snackbar) },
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
        if (pickingLanguage && onLanguage != null) {
            AlertDialog(
                onDismissRequest = { pickingLanguage = false },
                title = { Text(stringResource(R.string.settings_language)) },
                text = {
                    Column {
                        val options = listOf<Pair<String?, String>>(null to stringResource(R.string.settings_language_system)) +
                            AppLanguage.CHOICES
                        options.forEach { (tag, name) ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .selectable(language == tag, role = Role.RadioButton) {
                                        pickingLanguage = false
                                        if (tag != language) onLanguage(tag)
                                    }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = language == tag, onClick = null)
                                Text(name, modifier = Modifier.padding(start = 16.dp))
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { pickingLanguage = false }) { Text(stringResource(R.string.cancel)) }
                },
            )
        }
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (onLanguage != null) {
                Column(
                    Modifier.fillMaxWidth().clickable { pickingLanguage = true }.padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text(stringResource(R.string.settings_language), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        AppLanguage.CHOICES.firstOrNull { it.first == language }?.second
                            ?: stringResource(R.string.settings_language_system),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (onOpenDeviceTools != null) {
                Column(
                    Modifier.fillMaxWidth().clickable(onClick = onOpenDeviceTools).padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text(stringResource(R.string.settings_device_tools), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.settings_device_tools_detail),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (serversInTabs != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .toggleable(serversInTabs, role = Role.Switch, onValueChange = onServersInTabs)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.settings_servers_tabs), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.settings_servers_tabs_detail),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = serversInTabs, onCheckedChange = null)
                }
            }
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
