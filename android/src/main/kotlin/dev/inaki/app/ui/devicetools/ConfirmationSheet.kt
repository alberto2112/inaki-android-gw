package dev.inaki.app.ui.devicetools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.inaki.app.R
import dev.inaki.app.devicetools.PendingConfirmation
import dev.inaki.app.devicetools.ConfirmationBroker
import dev.inaki.app.devicetools.ScreenshotService
import kotlinx.coroutines.flow.StateFlow
import dev.inaki.app.devicetools.allowRes
import dev.inaki.app.devicetools.detailRes
import dev.inaki.app.devicetools.listenDuration
import dev.inaki.app.devicetools.notOnAPhone
import dev.inaki.app.devicetools.who
import dev.inaki.app.devicetools.titleRes
import dev.inaki.core.devicetools.CaptureConfirmationRequest
import dev.inaki.core.devicetools.CommandConfirmationRequest
import dev.inaki.core.devicetools.ListenSmsConfirmationRequest
import dev.inaki.core.devicetools.ScreenConfirmationRequest
import dev.inaki.core.devicetools.SmsConfirmationRequest
import dev.inaki.core.devicetools.Confirmation

/** Asks about the oldest pending confirmation while the app is on screen (S9); the notification asks otherwise. */
@Composable
fun ConfirmationHost(broker: ConfirmationBroker, capturing: StateFlow<Boolean> = ScreenshotService.capturing) {
    val busy by capturing.collectAsStateWithLifecycle()
    if (busy) return
    val pending by broker.pending.collectAsStateWithLifecycle()
    pending.firstOrNull()?.let { item ->
        ConfirmationSheet(
            item,
            onAllow = { broker.answer(item.id, Confirmation.APPROVED) },
            onReject = { broker.answer(item.id, Confirmation.REJECTED) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmationSheet(item: PendingConfirmation, onAllow: () -> Unit, onReject: () -> Unit) {
    // Dismissing without choosing is a rejection.
    // Whole from the start: at half height a long request leaves the buttons under the edge of the screen.
    ModalBottomSheet(onDismissRequest = onReject, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        // What is asked scrolls when it does not fit; the buttons stay below it.
        Column(
            Modifier
                .weight(1f, fill = false)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(item.request.titleRes), style = MaterialTheme.typography.titleLarge)
            // Which agent asks (per-agent-device-tools S14), next to who asked it.
            item.request.agent?.let {
                Text(stringResource(R.string.device_tools_asking_agent, it.name), style = MaterialTheme.typography.titleSmall)
            }
            item.request.requestedBy?.let {
                Text(
                    stringResource(R.string.device_tools_requested_by, it.name),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            when (val request = item.request) {
                is SmsConfirmationRequest -> {
                    Section(stringResource(R.string.sms_confirm_to), request.recipients)
                    if (request.refused.isNotEmpty()) {
                        Section(stringResource(R.string.sms_confirm_refused), request.refused)
                    }
                    Section(stringResource(R.string.sms_confirm_message), listOf(request.text))
                }
                is ListenSmsConfirmationRequest -> {
                    Section(stringResource(R.string.sms_listen_confirm_from), listOf(request.who))
                    Section(stringResource(R.string.sms_listen_confirm_for), listOf(LocalResources.current.listenDuration(request.hours)))
                    Section(stringResource(R.string.sms_listen_confirm_purpose), listOf(request.purpose))
                }
                is CaptureConfirmationRequest -> Text(stringResource(request.detailRes), style = MaterialTheme.typography.bodyLarge)
                is CommandConfirmationRequest, is ScreenConfirmationRequest -> notOnAPhone()
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(onClick = onReject, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.sms_confirm_reject)) }
            Button(onClick = onAllow, modifier = Modifier.weight(1f)) { Text(stringResource(item.request.allowRes)) }
        }
    }
}

@Composable
private fun Section(label: String, lines: List<String>) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        lines.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
    }
}
