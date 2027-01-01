package dev.inaki.desktop.servers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.chat.system
import dev.inaki.app.ui.servers.LastUse
import dev.inaki.app.ui.servers.OwnDevicesState
import dev.inaki.app.ui.servers.lastUse
import dev.inaki.core.api.UserDevice
import dev.inaki.desktop.ActionButton
import dev.inaki.desktop.Page
import dev.inaki.desktop.Question
import dev.inaki.desktop.chat.DeleteIcon
import dev.inaki.desktop.chat.icon
import dev.inaki.desktop.mac.onMac
import dev.inaki.desktop.resources.*
import org.jetbrains.compose.resources.stringResource

/** The person's devices on [server], to remove the ones they no longer use (remove-devices S1, S2). */
@Composable
internal fun OwnDevices(state: OwnDevicesState, server: String, onBack: () -> Unit, onRetry: () -> Unit, onRemove: (UserDevice) -> Unit) {
    var asked by remember { mutableStateOf<UserDevice?>(null) }
    Page(stringResource(Res.string.devices_title_on, server), subtitle = null, onBack) {
        when {
            state.loadFailed -> {
                Text(stringResource(Res.string.devices_load_failed), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = onRetry) { Text(stringResource(Res.string.chat_retry)) }
            }
            state.devices == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        state.notRemoved?.let { Text(stringResource(Res.string.devices_not_removed, it.name), color = MaterialTheme.colorScheme.error) }
        state.devices.orEmpty().forEach { device ->
            key(device.id) { DeviceRow(device, removing = device.id in state.removing, onRemove = { asked = device }) }
        }
    }
    asked?.let { device ->
        Question(
            onDismissRequest = { asked = null },
            title = { Text(stringResource(Res.string.devices_remove_title, device.name)) },
            text = { Text(stringResource(Res.string.devices_remove_body, server)) },
            confirmButton = {
                TextButton(onClick = { asked = null; onRemove(device) }) {
                    Text(stringResource(Res.string.form_remove_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { asked = null }) { Text(stringResource(Res.string.cancel)) } },
        )
    }
}

@Composable
private fun DeviceRow(device: UserDevice, removing: Boolean, onRemove: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Icon(device.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.weight(1f)) {
        Text(device.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            if (device.current) stringResource(if (onMac) Res.string.chat_devices_this_mac else Res.string.chat_devices_this_computer) else device.detail(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (!device.current) ActionButton(DeleteIcon, stringResource(Res.string.devices_remove, device.name), enabled = !removing, onClick = onRemove)
}

/** Its system, when it said it, and whether it is connected or when it was last used. */
@Composable
private fun UserDevice.detail(): String {
    val now = if (connected) stringResource(Res.string.devices_connected) else when (val use = lastUse()) {
        LastUse.Never -> stringResource(Res.string.devices_never_used)
        LastUse.Today -> stringResource(Res.string.devices_used_today)
        LastUse.Yesterday -> stringResource(Res.string.devices_used_yesterday)
        is LastUse.On -> stringResource(Res.string.devices_used_on, use.date)
    }
    return system?.let { "$it, $now" } ?: now.replaceFirstChar(Char::uppercase)
}
