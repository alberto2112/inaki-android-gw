package dev.inaki.app.ui.servers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.inaki.app.R
import dev.inaki.app.ui.chat.icon
import dev.inaki.app.ui.chat.system
import dev.inaki.app.ui.player.MiniPlayerStrip
import dev.inaki.core.api.UserDevice

/** The person's devices on [server], to remove the ones they no longer use (remove-devices S1, S2). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesScreen(state: OwnDevicesState, server: String, onBack: () -> Unit, onRetry: () -> Unit, onRemove: (UserDevice) -> Unit) {
    var asked by remember { mutableStateOf<UserDevice?>(null) }
    Scaffold(
        topBar = { Column {
            TopAppBar(
                title = { Text(stringResource(R.string.devices_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
            MiniPlayerStrip()
        } },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.loadFailed -> item {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(stringResource(R.string.devices_load_failed), color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = onRetry) { Text(stringResource(R.string.chat_retry)) }
                    }
                }
                state.devices == null -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            }
            state.notRemoved?.let { device ->
                item {
                    Text(
                        stringResource(R.string.devices_not_removed, device.name),
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            items(state.devices.orEmpty(), key = { it.id }) { device ->
                DeviceRow(device, removing = device.id in state.removing, onRemove = { asked = device })
            }
        }
    }
    asked?.let { device ->
        AlertDialog(
            onDismissRequest = { asked = null },
            title = { Text(stringResource(R.string.devices_remove_title, device.name)) },
            text = { Text(stringResource(R.string.devices_remove_body, server)) },
            confirmButton = {
                TextButton(onClick = { asked = null; onRemove(device) }) {
                    Text(stringResource(R.string.form_remove_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { asked = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun DeviceRow(device: UserDevice, removing: Boolean, onRemove: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Icon(device.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.weight(1f)) {
        Text(device.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            if (device.current) stringResource(R.string.chat_devices_this_phone) else device.detail(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (!device.current) {
        IconButton(onClick = onRemove, enabled = !removing) {
            Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.devices_remove, device.name))
        }
    }
}

/** Its system, when it said it, and whether it is connected or when it was last used. */
@Composable
private fun UserDevice.detail(): String {
    val now = if (connected) stringResource(R.string.devices_connected) else when (val use = lastUse()) {
        LastUse.Never -> stringResource(R.string.devices_never_used)
        LastUse.Today -> stringResource(R.string.devices_used_today)
        LastUse.Yesterday -> stringResource(R.string.devices_used_yesterday)
        is LastUse.On -> stringResource(R.string.devices_used_on, use.date)
    }
    return system?.let { "$it, $now" } ?: now.replaceFirstChar(Char::uppercase)
}
