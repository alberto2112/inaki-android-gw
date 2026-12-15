package dev.inaki.app.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.inaki.app.R
import dev.inaki.app.data.lock.LockSettings
import dev.inaki.app.data.view.ListStyle
import dev.inaki.app.data.media.MediaCacheLimit
import dev.inaki.app.ui.common.DismissibleSnackbarHost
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

/** The media cache as Settings shows it (agent file delivery S5). */
data class StorageSettings(
    val limit: MediaCacheLimit,
    /** Bytes the cache takes now. */
    val usageBytes: Long,
    val onLimit: (MediaCacheLimit) -> Unit,
    /** Deletes the cached media that is not in use. */
    val onClear: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    lock: LockControl,
    onBack: () -> Unit,
    onOpenDeviceTools: (() -> Unit)? = null,
    /** "Servers in tabs" (server-tabs S1); no row when null. */
    serversInTabs: Boolean? = null,
    onServersInTabs: (Boolean) -> Unit = {},
    /** "Show the last message" in the sessions list (chat-list-cards S7); no row when null. */
    lastMessagePreview: Boolean? = null,
    onLastMessagePreview: (Boolean) -> Unit = {},
    /** The look of the chat list (list-styles); no thumbnails when null. */
    listStyle: ListStyle? = null,
    onListStyle: (ListStyle) -> Unit = {},
    /** App language (tag, null = system); no row when [onLanguage] is null. */
    language: String? = null,
    onLanguage: ((String?) -> Unit)? = null,
    /** The media cache's limit, usage and "Clear cache"; no section when null. */
    storage: StorageSettings? = null,
) {
    var pickingLanguage by remember { mutableStateOf(false) }
    var pickingLimit by remember { mutableStateOf(false) }
    var confirmingClear by remember { mutableStateOf(false) }
    val context = LocalContext.current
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
                            RadioRow(name, selected = language == tag, onSelect = {
                                pickingLanguage = false
                                if (tag != language) onLanguage(tag)
                            })
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { pickingLanguage = false }) { Text(stringResource(R.string.cancel)) }
                },
            )
        }
        if (pickingLimit && storage != null) {
            AlertDialog(
                onDismissRequest = { pickingLimit = false },
                title = { Text(stringResource(R.string.settings_cache_limit)) },
                text = {
                    Column {
                        MediaCacheLimit.entries.forEach { choice ->
                            RadioRow(stringResource(choice.label()), selected = storage.limit == choice, onSelect = {
                                pickingLimit = false
                                if (choice != storage.limit) storage.onLimit(choice)
                            })
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { pickingLimit = false }) { Text(stringResource(R.string.cancel)) }
                },
            )
        }
        if (confirmingClear && storage != null) {
            AlertDialog(
                onDismissRequest = { confirmingClear = false },
                title = { Text(stringResource(R.string.settings_cache_clear_title)) },
                text = { Text(stringResource(R.string.settings_cache_clear_message)) },
                confirmButton = {
                    TextButton(onClick = { confirmingClear = false; storage.onClear() }) {
                        Text(stringResource(R.string.settings_cache_clear_confirm))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmingClear = false }) { Text(stringResource(R.string.cancel)) }
                },
            )
        }
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            // Everything that changes how the chat list looks, together (list-styles).
            if (listStyle != null || serversInTabs != null || lastMessagePreview != null) {
                SectionTitle(R.string.settings_chat_list)
            }
            if (listStyle != null) {
                ListStylePicker(
                    selected = listStyle,
                    avatars = serversInTabs != true,
                    lastMessage = lastMessagePreview == true,
                    onSelect = onListStyle,
                )
            }
            if (serversInTabs != null) {
                SettingRow(
                    title = stringResource(R.string.settings_servers_tabs),
                    detail = stringResource(R.string.settings_servers_tabs_detail),
                    modifier = Modifier.toggleable(serversInTabs, role = Role.Switch, onValueChange = onServersInTabs),
                ) { Switch(checked = serversInTabs, onCheckedChange = null) }
            }
            if (lastMessagePreview != null) {
                SettingRow(
                    title = stringResource(R.string.settings_last_message),
                    detail = stringResource(R.string.settings_last_message_detail),
                    modifier = Modifier.toggleable(lastMessagePreview, role = Role.Switch, onValueChange = onLastMessagePreview),
                ) { Switch(checked = lastMessagePreview, onCheckedChange = null) }
            }
            if (storage != null) {
                SectionTitle(R.string.settings_storage)
                SettingRow(
                    title = stringResource(R.string.settings_cache_limit),
                    detail = stringResource(storage.limit.label()),
                    modifier = Modifier.clickable { pickingLimit = true },
                )
                SettingRow(
                    title = stringResource(R.string.settings_cache_clear),
                    detail = stringResource(
                        R.string.settings_cache_in_use,
                        Formatter.formatShortFileSize(context, storage.usageBytes),
                    ),
                    modifier = Modifier.clickable { confirmingClear = true },
                )
            }
            if (onLanguage != null) {
                SettingRow(
                    title = stringResource(R.string.settings_language),
                    detail = AppLanguage.CHOICES.firstOrNull { it.first == language }?.second
                        ?: stringResource(R.string.settings_language_system),
                    modifier = Modifier.clickable { pickingLanguage = true },
                )
            }
            if (onOpenDeviceTools != null) {
                SettingRow(
                    title = stringResource(R.string.settings_device_tools),
                    detail = stringResource(R.string.settings_device_tools_detail),
                    modifier = Modifier.clickable(onClick = onOpenDeviceTools),
                )
            }
            SettingRow(
                title = stringResource(R.string.settings_lock),
                detail = stringResource(R.string.settings_lock_detail),
                modifier = Modifier.toggleable(settings.enabled, role = Role.Switch) { on ->
                    if (on) lock.enable(onNoDeviceLock) else lock.disable()
                },
            ) { Switch(checked = settings.enabled, onCheckedChange = null) }
            // The timeouts unfold under the switch that brings them, as the search panel does.
            AnimatedVisibility(visible = settings.enabled, enter = expandVertically(), exit = shrinkVertically()) {
                Column {
                    Text(
                        stringResource(R.string.settings_lock_after),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                    )
                    LockSettings.TIMEOUT_CHOICES.forEach { minutes ->
                        RadioRow(
                            label = stringResource(R.string.settings_lock_minutes, minutes),
                            selected = settings.timeoutMinutes == minutes,
                            onSelect = { lock.setTimeout(minutes) },
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun MediaCacheLimit.label(): Int = when (this) {
    MediaCacheLimit.GB2 -> R.string.settings_cache_2gb
    MediaCacheLimit.GB5 -> R.string.settings_cache_5gb
    MediaCacheLimit.GB10 -> R.string.settings_cache_10gb
    MediaCacheLimit.UNLIMITED -> R.string.settings_cache_unlimited
}

/** A group of settings: its name in the accent color. */
@Composable
private fun SectionTitle(text: Int) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

/** One setting: its name, what it does or its current value, and an optional control at the end. */
@Composable
private fun SettingRow(
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing?.invoke()
    }
}

/** A choice among several, the whole row tappable and at least a touch target tall. */
@Composable
private fun RadioRow(label: String, selected: Boolean, onSelect: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected, role = Role.RadioButton, onClick = onSelect)
            .then(modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 16.dp))
    }
}
