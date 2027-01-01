package dev.inaki.app.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.inaki.app.R
import dev.inaki.core.api.UserDevice
import dev.inaki.core.devicetools.DeviceTool

/** Chooses which other devices the agent uses in this chat (client-declared-tools S5, share-devices S1). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DevicesSheet(devices: ChatDevices, agentName: String, onChoose: (id: String, use: Boolean) -> Unit, onDismiss: () -> Unit) =
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        DevicesList(devices, agentName, onChoose)
    }

@Composable
internal fun DevicesList(devices: ChatDevices, agentName: String, onChoose: (id: String, use: Boolean) -> Unit) =
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        Text(
            stringResource(R.string.chat_devices),
            Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
            style = MaterialTheme.typography.titleLarge,
        )
        devices.all.filter { it.current }.forEach { device ->
            Line(device, stringResource(R.string.chat_devices_this_phone), stringResource(R.string.chat_devices_always), Modifier) {
                Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        devices.own.forEach { DeviceRow(it, devices, agentName, onChoose) }
        if (devices.shared.isNotEmpty()) {
            Text(
                stringResource(R.string.chat_devices_shared),
                Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 4.dp),
                style = MaterialTheme.typography.titleSmall,
            )
            devices.shared.forEach { DeviceRow(it, devices, agentName, onChoose) }
        }
    }

@Composable
private fun DeviceRow(device: UserDevice, devices: ChatDevices, agentName: String, onChoose: (id: String, use: Boolean) -> Unit) {
    val chosen = device.id in devices.chosen
    val enabled = devices.canChange(device)
    val detail = when {
        device.tools.isEmpty() -> stringResource(R.string.chat_devices_no_tools, agentName)
        else -> stringResource(
            if (device.connected) R.string.chat_devices_connected else R.string.chat_devices_not_connected,
            device.system ?: device.name,
            toolNames(device.tools),
        )
    }
    Line(
        device, device.label, detail,
        Modifier.toggleable(chosen, enabled = enabled, role = Role.Checkbox) { onChoose(device.id, it) },
    ) { Checkbox(chosen, onCheckedChange = null, enabled = enabled) }
}

/** What the chat uses besides this phone, over the box while there is something. Tapping it opens the list. */
@Composable
internal fun DevicesInUse(devices: ChatDevices, onOpen: () -> Unit) {
    if (devices.using.isEmpty()) return
    Surface(
        Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            Modifier.clickable(onClickLabel = stringResource(R.string.chat_devices), onClick = onOpen).heightIn(min = 48.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(DevicesIcon, contentDescription = null, Modifier.size(18.dp))
            Text(
                stringResource(R.string.chat_devices_in_use, devices.using.joinToString { it.label }),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun Line(device: UserDevice, name: String, detail: String, modifier: Modifier, mark: @Composable () -> Unit) = Row(
    modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 24.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Icon(device.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.weight(1f)) {
        Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    mark()
}

/** What the tools are for, in a few words. One this app does not know goes by its own name. */
@Composable
private fun toolNames(tools: List<String>): String = tools.map { tool ->
    when (DeviceTool.fromWire(tool)) {
        DeviceTool.NOTIFY -> stringResource(R.string.chat_devices_notices)
        DeviceTool.GET_LOCATION -> stringResource(R.string.chat_devices_location)
        DeviceTool.SEND_SMS, DeviceTool.LISTEN_SMS -> stringResource(R.string.chat_devices_sms)
        DeviceTool.FIND_CONTACT -> stringResource(R.string.chat_devices_contacts)
        DeviceTool.TAKE_PHOTO -> stringResource(R.string.chat_devices_camera)
        DeviceTool.TAKE_SCREENSHOT -> stringResource(R.string.chat_devices_screenshots)
        DeviceTool.RUN_ON_USER_COMPUTER -> stringResource(R.string.chat_devices_commands)
        null -> tool.replace('_', ' ')
    }
}.distinct().joinToString().replaceFirstChar(Char::uppercase)

internal val UserDevice.icon
    get() = when (platform) {
        "android", "ios" -> PhoneIcon
        "macos", "linux", "windows" -> ComputerIcon
        else -> DevicesIcon
    }

private fun glyph(name: String, path: String): ImageVector = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
    .addPath(addPathNodes(path), pathFillType = PathFillType.EvenOdd, fill = SolidColor(Color.Black)).build()

// Material glyphs (Apache 2.0).
internal val DevicesIcon by lazy {
    glyph(
        "Devices",
        "M4,6h18V4H4C2.9,4 2,4.9 2,6v11H0v3h14v-3H4V6z" +
            "M23,8h-6c-0.55,0 -1,0.45 -1,1v10c0,0.55 0.45,1 1,1h6c0.55,0 1,-0.45 1,-1V9C24,8.45 23.55,8 23,8zM22,17h-4v-7h4V17z",
    )
}
private val PhoneIcon by lazy {
    glyph("Phone", "M17,1H7C5.9,1 5,1.9 5,3v18c0,1.1 0.9,2 2,2h10c1.1,0 2,-0.9 2,-2V3C19,1.9 18.1,1 17,1zM17,19H7V5h10V19z")
}
private val ComputerIcon by lazy {
    glyph("Computer", "M20,18c1.1,0 2,-0.9 2,-2V6c0,-1.1 -0.9,-2 -2,-2H4C2.9,4 2,4.9 2,6v10c0,1.1 0.9,2 2,2H0v2h24v-2H20zM4,6h16v10H4V6z")
}
