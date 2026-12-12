package dev.inaki.app.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.inaki.app.R

/** The permission rounds of one switch still to ask, and what the earlier rounds granted. */
private class PendingRequest(val switch: DeviceToolSwitch, val steps: List<List<String>>, val granted: Set<String> = emptySet())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceToolsScreen(
    viewModel: DeviceToolsViewModel,
    onBack: () -> Unit,
    onOpenJournal: () -> Unit,
    // Asks the device lock and turns sharing on when it passes; [onNoDeviceLock] when there is none (S3).
    confirmSharing: (onNoDeviceLock: () -> Unit) -> Unit = { it() },
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val shareNotice by viewModel.shareNotice.collectAsStateWithLifecycle()

    if (shareNotice) {
        AlertDialog(
            onDismissRequest = viewModel::dismissShareNotice,
            title = { Text(stringResource(R.string.device_tools_share_notice_title)) },
            text = { Text(stringResource(R.string.device_tools_share_notice)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.acceptShareNotice()
                    confirmSharing(viewModel::shareConfirmed)
                }) { Text(stringResource(R.string.device_tools_share_accept)) }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissShareNotice) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    val locationNote by viewModel.locationNote.collectAsStateWithLifecycle()
    var pending by remember { mutableStateOf<PendingRequest?>(null) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val request = pending ?: return@rememberLauncherForActivityResult
        val granted = request.granted + result.filterValues { it }.keys
        val remaining = request.steps.drop(1)
        if (remaining.isEmpty()) {
            pending = null
            viewModel.resolved(request.switch, granted)
        } else {
            pending = PendingRequest(request.switch, remaining, granted)
        }
    }

    fun flip(switch: DeviceToolSwitch, on: Boolean) {
        val steps = viewModel.toggle(switch, on)
        if (steps.isEmpty()) return
        pending = PendingRequest(switch, steps)
    }

    // Each permission round launches when it becomes the pending one; the result moves to the next.
    LaunchedEffect(pending) { pending?.let { launcher.launch(it.steps.first().toTypedArray()) } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.device_tools_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = { TextButton(onClick = onOpenJournal) { Text(stringResource(R.string.device_tools_journal)) } },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.device_tools_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ToolCard {
                ToolRow("get_location", stringResource(R.string.device_tools_location_detail), settings.getLocation) {
                    flip(DeviceToolSwitch.GET_LOCATION, it)
                }
            }
            ToolCard {
                ToolRow("notify", stringResource(R.string.device_tools_notify_detail), settings.notify) {
                    flip(DeviceToolSwitch.NOTIFY, it)
                }
            }
            ToolCard {
                ToolRow("send_sms", stringResource(R.string.device_tools_sms_detail), settings.sendSms) {
                    flip(DeviceToolSwitch.SEND_SMS, it)
                }
                ToolRow(
                    stringResource(R.string.device_tools_sms_silent),
                    stringResource(R.string.device_tools_sms_silent_detail),
                    settings.smsSilent,
                    enabled = settings.sendSms,
                    indented = true,
                    onChange = viewModel::setSmsSilent,
                )
                ToolRow(
                    stringResource(R.string.device_tools_sms_contacts),
                    stringResource(R.string.device_tools_sms_contacts_detail),
                    settings.smsContactsOnly,
                    enabled = settings.sendSms,
                    indented = true,
                    onChange = viewModel::setSmsContactsOnly,
                )
            }
            ToolCard {
                ToolRow("find_contact", stringResource(R.string.device_tools_find_contact_detail), settings.findContact) {
                    flip(DeviceToolSwitch.FIND_CONTACT, it)
                }
            }
            ToolCard {
                ToolRow(
                    stringResource(R.string.device_tools_share),
                    stringResource(R.string.device_tools_share_detail),
                    settings.shareWithOperators,
                    onChange = viewModel::toggleSharing,
                )
            }
            ToolCard {
                ToolRow(
                    stringResource(R.string.device_tools_background),
                    stringResource(R.string.device_tools_background_detail),
                    settings.background,
                ) { flip(DeviceToolSwitch.BACKGROUND, it) }
                if (settings.background && settings.getLocation && locationNote) {
                    Text(
                        stringResource(R.string.device_tools_location_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolCard(content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) { Column { content() } }
}

@Composable
private fun ToolRow(
    title: String,
    detail: String,
    checked: Boolean,
    enabled: Boolean = true,
    indented: Boolean = false,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.38f)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(start = if (indented) 32.dp else 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}
