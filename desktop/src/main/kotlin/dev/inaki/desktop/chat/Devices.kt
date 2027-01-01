package dev.inaki.desktop.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.chat.ChatDevices
import dev.inaki.app.ui.chat.system
import dev.inaki.core.api.UserDevice
import dev.inaki.core.devicetools.DeviceTool
import dev.inaki.desktop.mac.onMac
import dev.inaki.desktop.resources.*
import org.jetbrains.compose.resources.stringResource

/** Chooses which other devices, of the person or shared with them, the [agent] uses in this chat. Nothing to choose, no button. */
@Composable
internal fun DevicesButton(devices: ChatDevices, agent: String, onOpen: () -> Unit, onChoose: (id: String, use: Boolean) -> Unit) {
    if (devices.others.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = {
            onOpen()
            open = true
        }) {
            Icon(
                DevicesIcon,
                contentDescription = stringResource(Res.string.chat_devices),
                tint = if (devices.using.isEmpty()) LocalContentColor.current else MaterialTheme.colorScheme.primary,
            )
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            Column(Modifier.widthIn(min = 320.dp, max = 440.dp)) {
                devices.all.filter { it.current }.forEach { ThisDevice(it) }
                @Composable
                fun Rows(some: List<UserDevice>) = some.forEach { device ->
                    DeviceRow(device, agent, chosen = device.id in devices.chosen, enabled = devices.canChange(device)) { onChoose(device.id, it) }
                }
                Rows(devices.own)
                if (devices.shared.isNotEmpty()) {
                    Text(
                        stringResource(Res.string.chat_devices_shared),
                        Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Rows(devices.shared)
                }
            }
        }
    }
}

/** What the chat uses besides this computer, always in sight while there is something. */
@Composable
internal fun DevicesInUse(devices: ChatDevices, modifier: Modifier = Modifier) {
    if (devices.using.isEmpty()) return
    Row(
        modifier.background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(DevicesIcon, contentDescription = null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
        Text(
            stringResource(Res.string.chat_devices_in_use, devices.using.joinToString { it.label }),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ThisDevice(device: UserDevice) = Line(
    device,
    stringResource(if (onMac) Res.string.chat_devices_this_mac else Res.string.chat_devices_this_computer),
    stringResource(Res.string.chat_devices_always),
    Modifier,
) { Icon(CheckIcon, contentDescription = null, Modifier.padding(horizontal = 12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }

@Composable
private fun DeviceRow(device: UserDevice, agent: String, chosen: Boolean, enabled: Boolean, onChoose: (Boolean) -> Unit) {
    val detail = if (device.tools.isEmpty()) {
        stringResource(Res.string.chat_devices_no_tools, agent)
    } else {
        stringResource(
            if (device.connected) Res.string.chat_devices_connected else Res.string.chat_devices_not_connected,
            device.system ?: device.name,
            toolNames(device.tools),
        )
    }
    Line(device, device.label, detail, Modifier.toggleable(chosen, enabled = enabled, role = Role.Checkbox, onValueChange = onChoose)) {
        Checkbox(chosen, onCheckedChange = null, Modifier.padding(12.dp), enabled = enabled)
    }
}

@Composable
private fun Line(device: UserDevice, name: String, detail: String, modifier: Modifier, mark: @Composable () -> Unit) = Row(
    modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Icon(device.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.weight(1f)) {
        Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    mark()
}

/** What the tools are for, in a few words. One this app does not know goes by its own name. */
@Composable
private fun toolNames(tools: List<String>): String = tools.map { tool ->
    when (DeviceTool.fromWire(tool)) {
        DeviceTool.NOTIFY -> stringResource(Res.string.chat_devices_notices)
        DeviceTool.GET_LOCATION -> stringResource(Res.string.chat_devices_location)
        DeviceTool.SEND_SMS, DeviceTool.LISTEN_SMS -> stringResource(Res.string.chat_devices_sms)
        DeviceTool.FIND_CONTACT -> stringResource(Res.string.chat_devices_contacts)
        DeviceTool.TAKE_PHOTO -> stringResource(Res.string.chat_devices_camera)
        DeviceTool.TAKE_SCREENSHOT -> stringResource(Res.string.chat_devices_screenshots)
        DeviceTool.RUN_ON_USER_COMPUTER -> stringResource(Res.string.chat_devices_commands)
        null -> tool.replace('_', ' ')
    }
}.distinct().joinToString().replaceFirstChar(Char::uppercase)

internal val UserDevice.icon
    get() = when (platform) {
        "android", "ios" -> PhoneIcon
        "macos", "linux", "windows" -> ComputerIcon
        else -> DevicesIcon
    }

// Material glyphs (Apache 2.0).
private val DevicesIcon by lazy {
    glyph(
        "Devices",
        "M4,6h18V4H4C2.9,4 2,4.9 2,6v11H0v3h14v-3H4V6z" +
            "M23,8h-6c-0.55,0 -1,0.45 -1,1v10c0,0.55 0.45,1 1,1h6c0.55,0 1,-0.45 1,-1V9C24,8.45 23.55,8 23,8zM22,17h-4v-7h4V17z",
        PathFillType.EvenOdd,
    )
}
private val PhoneIcon by lazy {
    glyph("Phone", "M17,1H7C5.9,1 5,1.9 5,3v18c0,1.1 0.9,2 2,2h10c1.1,0 2,-0.9 2,-2V3C19,1.9 18.1,1 17,1zM17,19H7V5h10V19z", PathFillType.EvenOdd)
}
private val ComputerIcon by lazy {
    glyph("Computer", "M20,18c1.1,0 2,-0.9 2,-2V6c0,-1.1 -0.9,-2 -2,-2H4C2.9,4 2,4.9 2,6v10c0,1.1 0.9,2 2,2H0v2h24v-2H20zM4,6h16v10H4V6z", PathFillType.EvenOdd)
}
