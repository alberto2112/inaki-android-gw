package dev.inaki.desktop.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.inaki.app.data.device.DeviceName
import dev.inaki.app.data.media.MediaCacheLimit
import dev.inaki.app.data.view.SessionGrouping
import dev.inaki.app.ui.chat.readableSize
import dev.inaki.desktop.Check
import dev.inaki.desktop.Page
import dev.inaki.desktop.Pick
import dev.inaki.desktop.Question
import dev.inaki.desktop.Title
import dev.inaki.desktop.resources.*
import dev.inaki.desktop.sessions.NameDialog
import org.jetbrains.compose.resources.stringResource

/** What can be chosen of the app, and the way to what the agents did here, where they can. Nothing is marked until what was chosen before is read. */
@Composable
internal fun SettingsPage(settings: Settings, onJournal: (() -> Unit)?, onBack: () -> Unit) = Page(stringResource(Res.string.settings_title), subtitle = null, onBack) {
    val grouping by settings.grouping.collectAsState(null)
    val lastMessage by settings.lastMessage.collectAsState(false)
    val cascade by settings.cascade.collectAsState(false)

    ThisDevice(settings)
    Title(Res.string.settings_chat_list)
    Column(Modifier.selectableGroup()) {
        SessionGrouping.entries.forEach { one ->
            val (title, detail) = one.texts()
            Pick(stringResource(title), stringResource(detail), one == grouping) { settings.setGrouping(one) }
        }
    }
    Check(stringResource(Res.string.settings_last_message), stringResource(Res.string.settings_last_message_detail), lastMessage, onChange = settings::setLastMessage)
    Title(Res.string.settings_audio)
    Check(stringResource(Res.string.cascade), stringResource(Res.string.cascade_detail), cascade, onChange = settings::setCascade)
    Title(Res.string.settings_storage)
    Storage(settings)
    onJournal?.let {
        Title(Res.string.computer_tools)
        Text(stringResource(Res.string.settings_tools_detail), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = it) { Text(stringResource(Res.string.journal_open)) }
    }
    // Only an installed app has one.
    System.getProperty("jpackage.app-version")?.let {
        Text(stringResource(Res.string.settings_version, it), Modifier.padding(top = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** How this computer is called, for the person and for the agents. */
@Composable
private fun ThisDevice(settings: Settings) {
    val name by settings.deviceName.collectAsState(null)
    var naming by remember { mutableStateOf(false) }
    val detail = stringResource(Res.string.settings_device_name_detail)
    val own = stringResource(Res.string.settings_device_name_own, settings.ownName)
    Title(Res.string.settings_device_name)
    Text(name.orEmpty())
    Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedButton(onClick = { naming = true }, enabled = name != null) { Text(stringResource(Res.string.settings_device_name_change)) }
    if (naming) {
        NameDialog(
            title = stringResource(Res.string.settings_device_name),
            label = stringResource(Res.string.settings_device_name_label),
            confirm = stringResource(Res.string.form_save),
            current = name,
            onConfirm = {
                naming = false
                settings.setDeviceName(it)
            },
            onDismiss = { naming = false },
            hint = { if (it.isEmpty()) own else null },
            max = DeviceName.MAX,
            usable = { it.trim() != name },
        )
    }
}

/** How much the downloaded files may take, and the way to delete them. */
@Composable
private fun Storage(settings: Settings) {
    val limit by settings.cacheLimit.collectAsState(null)
    val usage by settings.cacheUsage.collectAsState()
    var clearing by remember { mutableStateOf(false) }
    val used = readableSize(usage)
    val most = limit?.takeIf { it.bytes != null }?.let { stringResource(it.text()) }
    Text(stringResource(Res.string.settings_cache_limit))
    Column(Modifier.selectableGroup()) {
        MediaCacheLimit.entries.forEach { one -> Pick(stringResource(one.text()), detail = null, one == limit) { settings.setCacheLimit(one) } }
    }
    Text(
        if (most == null) stringResource(Res.string.settings_cache_in_use, used) else stringResource(Res.string.settings_cache_in_use_of, used, most),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedButton(onClick = { clearing = true }, enabled = usage > 0) { Text(stringResource(Res.string.settings_cache_clear)) }
    if (clearing) {
        Question(
            onDismissRequest = { clearing = false },
            title = { Text(stringResource(Res.string.settings_cache_clear_title)) },
            text = { Text(stringResource(Res.string.settings_cache_clear_message)) },
            confirmButton = {
                TextButton(onClick = {
                    clearing = false
                    settings.clearCache()
                }) { Text(stringResource(Res.string.settings_cache_clear_confirm)) }
            },
            dismissButton = { TextButton(onClick = { clearing = false }) { Text(stringResource(Res.string.cancel)) } },
        )
    }
}

private fun SessionGrouping.texts() = when (this) {
    SessionGrouping.NONE -> Res.string.settings_grouping_none to Res.string.settings_grouping_none_detail
    SessionGrouping.SERVER -> Res.string.settings_grouping_server to Res.string.settings_grouping_server_detail
    SessionGrouping.AGENT -> Res.string.settings_grouping_agent to Res.string.settings_grouping_agent_detail
}

private fun MediaCacheLimit.text() = when (this) {
    MediaCacheLimit.GB2 -> Res.string.settings_cache_2gb
    MediaCacheLimit.GB5 -> Res.string.settings_cache_5gb
    MediaCacheLimit.GB10 -> Res.string.settings_cache_10gb
    MediaCacheLimit.UNLIMITED -> Res.string.settings_cache_unlimited
}
