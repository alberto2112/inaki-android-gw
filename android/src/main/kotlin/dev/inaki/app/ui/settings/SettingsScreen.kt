package dev.inaki.app.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.inaki.app.R
import dev.inaki.app.ui.player.MiniPlayerStrip
import dev.inaki.app.data.device.DeviceName
import dev.inaki.app.data.lock.LockSettings
import dev.inaki.app.data.view.FolderStyle
import dev.inaki.app.data.view.ListStyle
import dev.inaki.app.data.view.SessionGrouping
import dev.inaki.app.data.media.MediaCacheLimit
import dev.inaki.app.notifications.NotificationSound
import dev.inaki.app.notifications.soundLabel
import dev.inaki.app.ui.common.DismissibleSnackbarHost
import dev.inaki.app.ui.notifications.rememberSoundPicker
import dev.inaki.app.ui.sessions.NameDialog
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
     * Asks the device lock and turns "Share with operators" on for agent [key] once it passes
     * (operator-sharing S3, per-agent-device-tools S2); [onNoDeviceLock] when the device has no
     * screen lock to ask.
     */
    fun confirmSharing(key: dev.inaki.core.devicetools.AgentKey, onNoDeviceLock: () -> Unit) = onNoDeviceLock()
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

/** How this device is called on the servers (client-declared-tools S12). */
data class DeviceNameSetting(
    val name: String,
    /** Its name when it is given none. */
    val own: String,
    /** A blank one gives it back its own. */
    val onName: (String) -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    lock: LockControl,
    onBack: () -> Unit,
    onOpenDeviceTools: (() -> Unit)? = null,
    /** How the sessions list groups its sessions; no row when null. */
    grouping: SessionGrouping? = null,
    onGrouping: (SessionGrouping) -> Unit = {},
    /** "Show the last message" in the sessions list (chat-list-cards S7); no row when null. */
    lastMessagePreview: Boolean? = null,
    onLastMessagePreview: (Boolean) -> Unit = {},
    /** The look of the chat list (list-styles); no thumbnails when null. */
    listStyle: ListStyle? = null,
    onListStyle: (ListStyle) -> Unit = {},
    /** The look of the chat list's folders (session-folders S7); no thumbnails when null. */
    folderStyle: FolderStyle? = null,
    onFolderStyle: (FolderStyle) -> Unit = {},
    /** App language (tag, null = system); no row when [onLanguage] is null. */
    language: String? = null,
    onLanguage: ((String?) -> Unit)? = null,
    /** The media cache's limit, usage and "Clear cache"; no section when null. */
    storage: StorageSettings? = null,
    /** "Play in cascade" (audio-cascade S1); no Audio category when null. */
    audioCascade: Boolean? = null,
    onAudioCascade: (Boolean) -> Unit = {},
    /** Discreet auto-play (audio-autoplay S6); no row without it. */
    discreetAutoPlay: Boolean? = null,
    onDiscreetAutoPlay: (Boolean) -> Unit = {},
    /** The mini player as a side tab instead of a strip; no row without it. */
    sidePlayer: Boolean? = null,
    onSidePlayer: (Boolean) -> Unit = {},
    /** The sound of message notifications, unless an agent has its own; no Notifications category when null. */
    notificationSound: NotificationSound? = null,
    onNotificationSound: (NotificationSound) -> Unit = {},
    /** No row when null. */
    deviceName: DeviceNameSetting? = null,
) {
    val pickSound = rememberSoundPicker(onNotificationSound)
    var pickingLanguage by remember { mutableStateOf(false) }
    var naming by rememberSaveable { mutableStateOf(false) }
    var confirmingClear by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val settings by lock.settings.collectAsStateWithLifecycle(LockSettings())
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val noDeviceLock = stringResource(R.string.settings_lock_unavailable)
    val onNoDeviceLock: () -> Unit = { scope.launch { snackbar.showSnackbar(noDeviceLock) } }
    Scaffold(
        snackbarHost = { DismissibleSnackbarHost(snackbar) },
        topBar = { Column {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
            MiniPlayerStrip()
        } },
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
        if (naming && deviceName != null) {
            val detail = stringResource(R.string.settings_device_name_detail)
            val own = stringResource(R.string.settings_device_name_own, deviceName.own)
            NameDialog(
                title = stringResource(R.string.settings_device_name),
                label = stringResource(R.string.settings_device_name_label),
                confirm = stringResource(R.string.rename_save),
                current = deviceName.name,
                onConfirm = {
                    naming = false
                    deviceName.onName(it)
                },
                onDismiss = { naming = false },
                hint = { if (it.isEmpty()) own else detail },
                max = DeviceName.MAX,
                usable = { it.trim() != deviceName.name },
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
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        ) {
            // A category's rows are tiles of one block; a category with no rows is not shown (S1, S2).
            Category(
                R.string.settings_general,
                listOfNotNull(
                    onLanguage?.let { _ ->
                        tile {
                            SettingRow(
                                title = stringResource(R.string.settings_language),
                                detail = AppLanguage.CHOICES.firstOrNull { it.first == language }?.second
                                    ?: stringResource(R.string.settings_language_system),
                                modifier = Modifier.clickable { pickingLanguage = true },
                            )
                        }
                    },
                    deviceName?.let { device ->
                        tile {
                            SettingRow(
                                title = stringResource(R.string.settings_device_name),
                                detail = device.name,
                                modifier = Modifier.clickable { naming = true },
                            )
                        }
                    },
                ),
            )
            // Everything that changes how the chat list looks, together (list-styles).
            Category(
                R.string.settings_chat_list,
                listOfNotNull(
                    listStyle?.let { style ->
                        tile {
                            ListStylePicker(
                                selected = style,
                                avatars = grouping != SessionGrouping.AGENT,
                                lastMessage = lastMessagePreview == true,
                                onSelect = onListStyle,
                            )
                        }
                    },
                    folderStyle?.let { style -> tile { FolderStylePicker(style, onFolderStyle) } },
                    grouping?.let { current ->
                        tile {
                            GroupingPicker(current, onGrouping)
                        }
                    },
                    lastMessagePreview?.let { on ->
                        tile {
                            SettingRow(
                                title = stringResource(R.string.settings_last_message),
                                detail = stringResource(R.string.settings_last_message_detail),
                                modifier = Modifier.toggleable(on, role = Role.Switch, onValueChange = onLastMessagePreview),
                            ) { Switch(checked = on, onCheckedChange = null) }
                        }
                    },
                ),
            )
            Category(
                R.string.settings_notifications,
                listOfNotNull(
                    notificationSound?.let { sound ->
                        tile {
                            val label = remember(sound) { soundLabel(context, sound) }
                            SettingRow(
                                title = stringResource(R.string.settings_notification_sound),
                                detail = label,
                                modifier = Modifier.clickable { pickSound(sound) },
                            )
                        }
                    },
                ),
            )
            Category(
                R.string.settings_audio,
                listOfNotNull(
                    audioCascade?.let { on ->
                        tile {
                            SettingRow(
                                title = stringResource(R.string.settings_audio_cascade),
                                detail = stringResource(R.string.settings_audio_cascade_detail),
                                modifier = Modifier.toggleable(on, role = Role.Switch, onValueChange = onAudioCascade),
                            ) { Switch(checked = on, onCheckedChange = null) }
                        }
                    },
                    discreetAutoPlay?.let { on ->
                        tile {
                            SettingRow(
                                title = stringResource(R.string.settings_discreet_auto_play),
                                detail = stringResource(R.string.settings_discreet_auto_play_detail),
                                modifier = Modifier.toggleable(on, role = Role.Switch, onValueChange = onDiscreetAutoPlay),
                            ) { Switch(checked = on, onCheckedChange = null) }
                        }
                    },
                    sidePlayer?.let { on ->
                        tile {
                            SettingRow(
                                title = stringResource(R.string.settings_side_player),
                                detail = stringResource(R.string.settings_side_player_detail),
                                modifier = Modifier.toggleable(on, role = Role.Switch, onValueChange = onSidePlayer),
                            ) { Switch(checked = on, onCheckedChange = null) }
                        }
                    },
                ),
            )
            Category(
                R.string.settings_privacy,
                listOfNotNull(
                    tile {
                        Column {
                            SettingRow(
                                title = stringResource(R.string.settings_lock),
                                detail = stringResource(R.string.settings_lock_detail),
                                modifier = Modifier.toggleable(settings.enabled, role = Role.Switch) { on ->
                                    if (on) lock.enable(onNoDeviceLock) else lock.disable()
                                },
                            ) { Switch(checked = settings.enabled, onCheckedChange = null) }
                            // The timeouts unfold under the switch that brings them, inside its tile.
                            AnimatedVisibility(visible = settings.enabled, enter = expandVertically(), exit = shrinkVertically()) {
                                Column(Modifier.padding(bottom = 8.dp)) {
                                    Text(
                                        stringResource(R.string.settings_lock_after),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp),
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
                    },
                    onOpenDeviceTools?.let { open ->
                        tile {
                            SettingRow(
                                title = stringResource(R.string.settings_device_tools),
                                detail = stringResource(R.string.settings_device_tools_detail),
                                modifier = Modifier.clickable(onClick = open),
                            )
                        }
                    },
                ),
            )
            Category(
                R.string.settings_storage,
                listOfNotNull(storage?.let { cache -> tile { CacheLimitSlider(cache, onClear = { confirmingClear = true }) } }),
            )
            AppVersion()
        }
    }
}

/** The installed app's version, discreet at the end of the page. */
@Composable
private fun AppVersion() {
    val context = LocalContext.current
    val version = remember(context) {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    }
    Text(
        stringResource(R.string.settings_version, version),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
    )
}

/** One row of a category's block. */
private typealias Tile = @Composable () -> Unit

/** Types a row's content as composable where it is built inside a `let`. */
private fun tile(content: Tile): Tile = content

/**
 * A category (S2, variant C): its name in the accent color above a block whose rows are separate
 * tiles 2 dp apart, rounded wide on the block's outer corners and narrow between tiles.
 * Nothing at all when it has no rows.
 */
@Composable
private fun Category(title: Int, tiles: List<Tile>) {
    if (tiles.isEmpty()) return
    SectionTitle(title)
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(TileGap)) {
        tiles.forEachIndexed { i, tile ->
            Box(Modifier.fillMaxWidth().clip(tileShape(i, tiles.size)).background(TileFill)) { tile() }
        }
    }
}

private fun tileShape(index: Int, count: Int): RoundedCornerShape {
    val top = if (index == 0) OuterCorner else InnerCorner
    val bottom = if (index == count - 1) OuterCorner else InnerCorner
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

/** The tiles' fill: a constant of this screen, not a theme color, so other screens keep theirs (S2). */
private val TileFill = Color(0xFFEEECF4)
private val TileGap = 2.dp
private val OuterCorner = 22.dp
private val InnerCorner = 6.dp

/** A group of settings: its name in the accent color. */
@Composable
private fun SectionTitle(text: Int) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 24.dp, bottom = 8.dp),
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

/** How the sessions list groups its sessions: one segmented row, and what the choice does under it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupingPicker(current: SessionGrouping, onGrouping: (SessionGrouping) -> Unit) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.settings_grouping), style = MaterialTheme.typography.bodyLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SessionGrouping.entries.forEachIndexed { i, option ->
                SegmentedButton(
                    selected = current == option,
                    onClick = { onGrouping(option) },
                    shape = SegmentedButtonDefaults.itemShape(i, SessionGrouping.entries.size),
                ) { Text(stringResource(option.label()), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        Text(
            stringResource(current.detail()),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun SessionGrouping.detail(): Int = when (this) {
    SessionGrouping.NONE -> R.string.settings_grouping_none_detail
    SessionGrouping.SERVER -> R.string.settings_grouping_server_detail
    SessionGrouping.AGENT -> R.string.settings_grouping_agent_detail
}

private fun SessionGrouping.label(): Int = when (this) {
    SessionGrouping.NONE -> R.string.settings_grouping_none
    SessionGrouping.SERVER -> R.string.settings_grouping_server
    SessionGrouping.AGENT -> R.string.settings_grouping_agent
}
