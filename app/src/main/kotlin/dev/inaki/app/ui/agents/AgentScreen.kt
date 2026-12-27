package dev.inaki.app.ui.agents

import kotlinx.coroutines.flow.StateFlow
import dev.inaki.app.devicetools.ScreenshotService
import android.provider.Settings
import android.os.Build
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.Row
import dev.inaki.app.R
import dev.inaki.app.ui.player.MiniPlayerStrip
import dev.inaki.app.notifications.NotificationSound
import dev.inaki.app.notifications.soundLabel
import dev.inaki.app.ui.notifications.rememberSoundPicker
import dev.inaki.app.ui.settings.DeviceToolSwitch
import dev.inaki.app.ui.settings.ToolCard
import dev.inaki.app.ui.settings.ToolRow
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.devicetools.DeviceTool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.inaki.core.devicetools.SmsSubscription
import dev.inaki.app.ui.common.moment
import android.text.format.DateUtils
import androidx.compose.ui.platform.LocalResources
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription

/** The message for a failed photo change. */
private fun avatarErrorText(error: AvatarError): Int = when (error) {
    AvatarError.NOT_OPERATOR -> R.string.avatar_error_not_operator
    AvatarError.INVALID_IMAGE -> R.string.avatar_error_invalid
    AvatarError.TOO_LARGE -> R.string.avatar_error_too_large
    AvatarError.UNREADABLE -> R.string.avatar_unreadable
    AvatarError.FAILED -> R.string.avatar_error_failed
}

/** The permission rounds of one switch still to ask, and what the earlier rounds granted. */
private class PendingRequest(val switch: DeviceToolSwitch, val steps: List<List<String>>, val granted: Set<String> = emptySet())

/**
 * One agent of one server (per-agent-device-tools S13, design L10): its avatar, what the server
 * says about it, and the phone tools it may use, each off until turned on here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentScreen(
    key: AgentKey,
    viewModel: AgentViewModel,
    onBack: () -> Unit,
    onOpenDeviceTools: () -> Unit,
    // Asks the device lock and turns sharing on when it passes; [onNoDeviceLock] when there is none (operator-sharing S3).
    confirmSharing: (onNoDeviceLock: () -> Unit) -> Unit = { it() },
    // Opens the export screen; null hides it: only operators export (backup-export-screen S5).
    onExport: (() -> Unit)? = null,
    // This agent's notification sound and the global one; no section when null.
    notificationSound: AgentNotificationSound? = null,
    // Null takes the agent back to the global sound.
    onNotificationSound: (NotificationSound?) -> Unit = {},
    // Whether the accessibility service that takes the screenshots is on (capture-tools S2).
    screenshotService: StateFlow<Boolean> = ScreenshotService.running,
) {
    val screenshotsReady by screenshotService.collectAsStateWithLifecycle()
    val pickSound = rememberSoundPicker(onNotificationSound)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val listening by viewModel.listening.collectAsStateWithLifecycle()
    val shareNotice by viewModel.shareNotice.collectAsStateWithLifecycle()
    val locationNote by viewModel.locationNote.collectAsStateWithLifecycle()
    val name = state.info?.name ?: key.agentId
    val grant = state.grant
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var avatarSheet by rememberSaveable { mutableStateOf(false) }
    val avatarError by viewModel.avatarError.collectAsStateWithLifecycle()
    val avatarBusy by viewModel.avatarBusy.collectAsStateWithLifecycle()
    var pending by remember { mutableStateOf<PendingRequest?>(null) }

    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            viewModel.setAvatarPhoto(withContext(Dispatchers.IO) { AvatarUpload.prepare(context, uri) })
        }
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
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
        if (steps.isNotEmpty()) pending = PendingRequest(switch, steps)
    }

    // Each permission round launches when it becomes the pending one; the result moves to the next.
    LaunchedEffect(pending) { pending?.let { permissions.launch(it.steps.first().toTypedArray()) } }

    if (shareNotice) {
        AlertDialog(
            onDismissRequest = viewModel::dismissShareNotice,
            title = { Text(stringResource(R.string.device_tools_share_notice_title)) },
            text = { Text(stringResource(R.string.agent_share_notice, name)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.acceptShareNotice()
                    confirmSharing(viewModel::shareConfirmed)
                }) { Text(stringResource(R.string.device_tools_share_accept)) }
            },
            dismissButton = { TextButton(onClick = viewModel::dismissShareNotice) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (avatarSheet) {
        AvatarSheet(
            seed = key.avatarSeed,
            color = state.avatar?.color,
            hasPhoto = state.photo != null,
            canEditPhoto = state.operator,
            onPickPhoto = {
                avatarSheet = false
                pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onRemovePhoto = { avatarSheet = false; viewModel.removeAvatarPhoto() },
            onColor = viewModel::setAvatarColor,
            onDismiss = { avatarSheet = false },
        )
    }

    Scaffold(
        topBar = { Column {
            TopAppBar(
                title = { Text(name) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
            MiniPlayerStrip()
        } },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                // Someone who can't change the photo still picks the color, but only while there is no photo.
                if (state.operator || state.photo == null) {
                    EditableAvatar(key.avatarSeed, name, state.avatar?.color, state.photo, 96.dp, onChange = { avatarSheet = true })
                } else {
                    AvatarImage(key.avatarSeed, name, state.avatar?.color, state.photo, 96.dp)
                }
                if (avatarBusy) LinearProgressIndicator(Modifier.padding(top = 8.dp).width(96.dp))
                avatarError?.let { error ->
                    Text(
                        stringResource(avatarErrorText(error)),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(name, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                state.info?.description?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                state.info?.let {
                    Text(
                        stringResource(R.string.agent_on_server, it.serverAlias),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            if (state.info == null) Note(stringResource(R.string.agent_not_listed))
            if (state.outdated) Note(stringResource(R.string.agent_server_outdated, state.info?.serverAlias ?: key.serverId))

            Text(stringResource(R.string.agent_phone_tools), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            Text(
                stringResource(R.string.agent_phone_tools_hint, name),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ToolCard {
                ToolRow("get_location", stringResource(R.string.device_tools_location_detail), grant.isEnabled(DeviceTool.GET_LOCATION)) {
                    flip(DeviceToolSwitch.GET_LOCATION, it)
                }
                if (locationNote && grant.isEnabled(DeviceTool.GET_LOCATION)) {
                    Text(
                        stringResource(R.string.device_tools_location_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                ToolRow("notify", stringResource(R.string.device_tools_notify_detail), grant.isEnabled(DeviceTool.NOTIFY)) {
                    flip(DeviceToolSwitch.NOTIFY, it)
                }
                ToolRow("find_contact", stringResource(R.string.device_tools_find_contact_detail), grant.isEnabled(DeviceTool.FIND_CONTACT)) {
                    flip(DeviceToolSwitch.FIND_CONTACT, it)
                }
                val sms = grant.isEnabled(DeviceTool.SEND_SMS)
                val listen = grant.isEnabled(DeviceTool.LISTEN_SMS)
                ToolRow("send_sms", stringResource(R.string.device_tools_sms_detail), sms) { flip(DeviceToolSwitch.SEND_SMS, it) }
                ToolRow(
                    stringResource(R.string.device_tools_sms_silent),
                    stringResource(R.string.device_tools_sms_silent_detail),
                    grant.smsSilent,
                    enabled = sms,
                    indented = true,
                    onChange = viewModel::setSmsSilent,
                )
                ToolRow(
                    stringResource(R.string.device_tools_sms_contacts),
                    stringResource(R.string.device_tools_sms_contacts_detail),
                    grant.smsContactsOnly,
                    enabled = sms || listen,
                    indented = true,
                    onChange = viewModel::setSmsContactsOnly,
                )
                ToolRow("listen_sms", stringResource(R.string.device_tools_listen_detail), listen) { flip(DeviceToolSwitch.LISTEN_SMS, it) }
                ToolRow(
                    stringResource(R.string.device_tools_sms_auto_reply),
                    stringResource(R.string.device_tools_sms_auto_reply_detail),
                    grant.smsAutoReply,
                    enabled = sms && listen,
                    indented = true,
                    onChange = viewModel::setSmsAutoReply,
                )
                listening.forEach { Subscription(it, onCancel = { viewModel.cancelListening(it) }) }
                val photo = grant.isEnabled(DeviceTool.TAKE_PHOTO)
                ToolRow("take_photo", stringResource(R.string.device_tools_photo_detail), photo) { flip(DeviceToolSwitch.TAKE_PHOTO, it) }
                ToolRow(
                    stringResource(R.string.device_tools_photo_silent),
                    stringResource(R.string.device_tools_capture_silent_detail),
                    grant.photoSilent,
                    enabled = photo,
                    indented = true,
                    onChange = viewModel::setPhotoSilent,
                )
                val supported = Build.VERSION.SDK_INT >= 30
                val screenshot = grant.isEnabled(DeviceTool.TAKE_SCREENSHOT)
                ToolRow(
                    "take_screenshot",
                    stringResource(if (supported) R.string.device_tools_screenshot_detail else R.string.device_tools_screenshot_unsupported),
                    screenshot,
                    enabled = supported,
                ) { flip(DeviceToolSwitch.TAKE_SCREENSHOT, it) }
                if (screenshot && !screenshotsReady) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(
                            stringResource(R.string.device_tools_screenshot_service_off),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
                            Text(stringResource(R.string.device_tools_screenshot_service_open))
                        }
                    }
                }
                ToolRow(
                    stringResource(R.string.device_tools_screenshot_silent),
                    stringResource(R.string.device_tools_capture_silent_detail),
                    grant.screenshotSilent,
                    enabled = screenshot,
                    indented = true,
                    onChange = viewModel::setScreenshotSilent,
                )
            }

            Text(stringResource(R.string.agent_operators), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            ToolCard {
                ToolRow(
                    stringResource(R.string.device_tools_share),
                    stringResource(R.string.agent_share_detail, name),
                    grant.sharedWithOperators,
                    onChange = viewModel::toggleSharing,
                )
            }

            notificationSound?.let { sound ->
                Text(stringResource(R.string.agent_notifications), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                ToolCard {
                    val own = remember(sound.own) { sound.own?.let { soundLabel(context, it) } }
                    val global = remember(sound.global) { soundLabel(context, sound.global) }
                    val label = own ?: stringResource(R.string.agent_notification_sound_global, global)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { pickSound(sound.own ?: sound.global) }
                            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.settings_notification_sound), style = MaterialTheme.typography.bodyLarge)
                            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (sound.own != null) {
                            TextButton(onClick = { onNotificationSound(null) }) {
                                Text(stringResource(R.string.agent_notification_sound_use_global))
                            }
                        }
                    }
                }
            }

            if (onExport != null) {
                ToolCard {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onExport)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Text(stringResource(R.string.agent_export), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.agent_export_detail),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Text(
                stringResource(R.string.agent_footer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            TextButton(onClick = onOpenDeviceTools, modifier = Modifier.padding(bottom = 16.dp)) {
                Text(stringResource(R.string.agent_open_device_tools))
            }
        }
    }
}

/** One number the agent listens to, until when, and the way to end it (listen-sms S7). */
@Composable
private fun Subscription(subscription: SmsSubscription, onCancel: () -> Unit) {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(60_000)
            value = System.currentTimeMillis()
        }
    }
    val left = DateUtils.getRelativeTimeSpanString(subscription.until.toEpochMilli(), now, DateUtils.MINUTE_IN_MILLIS)
        .toString().replaceFirstChar(Char::lowercase)
    Row(
        Modifier.fillMaxWidth().padding(start = 32.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(subscription.label, style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(R.string.sms_listen_until, LocalResources.current.moment(subscription.until)) + " · " + left,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val cancel = stringResource(R.string.sms_listen_cancel, subscription.label)
        TextButton(onClick = onCancel, modifier = Modifier.semantics { contentDescription = cancel }) {
            Text(stringResource(R.string.cancel))
        }
    }
}

/** An agent's own notification sound, null when it uses [global]. */
data class AgentNotificationSound(val own: NotificationSound?, val global: NotificationSound)

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
}
