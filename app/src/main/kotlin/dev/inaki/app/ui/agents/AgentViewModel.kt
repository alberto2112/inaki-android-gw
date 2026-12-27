package dev.inaki.app.ui.agents

import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.inaki.app.data.db.AgentAvatar
import dev.inaki.app.data.devicetools.AgentToolGrantStore
import dev.inaki.app.ui.settings.DeviceToolPermissions
import dev.inaki.app.ui.settings.DeviceToolSwitch
import dev.inaki.app.ui.settings.PermissionState
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.AvatarProblem
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.devicetools.AgentToolGrant
import dev.inaki.core.devicetools.DeviceTool
import dev.inaki.core.devicetools.DeviceToolSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import dev.inaki.core.servers.ServerError
import dev.inaki.core.servers.ServerResult
import kotlinx.coroutines.launch
import java.io.File
import dev.inaki.core.devicetools.ListenedSession
import dev.inaki.core.devicetools.SmsSubscription
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** What the server says about an agent, and where it lives. */
data class AgentInfo(val name: String, val description: String?, val serverAlias: String)

/** The agent screen (per-agent-device-tools S13). */
data class AgentScreenState(
    /** Null until loaded, or when the server no longer lists this agent. */
    val info: AgentInfo? = null,
    val grant: AgentToolGrant = AgentToolGrant(),
    /** The local color of the avatar; the photo is [photo]. */
    val avatar: AgentAvatar? = null,
    /** The server's photo of this agent, kept on the device; null when it has none. */
    val photo: File? = null,
    /** Only operators set or remove the photo (agent-avatar S10); the color is free for everyone. */
    val operator: Boolean = false,
    /** The server is too old for per-agent grants: nothing turned on here reaches it yet (S11). */
    val outdated: Boolean = false,
)

/** Why a photo change did not go through; the screen shows a message for each. */
enum class AvatarError {
    NOT_OPERATOR, INVALID_IMAGE, TOO_LARGE,

    /** The picked image could not be read or shrunk to fit on this device. */
    UNREADABLE,

    /** Any other failure: no network, a server error. */
    FAILED,
    ;

    companion object {
        /** The error [result] stands for, or null when it succeeded. */
        fun of(result: ServerResult<*>): AvatarError? = when (result) {
            is ServerResult.Ok -> null
            is ServerResult.Err -> {
                val cause = (result.error as? ServerError.Api)?.cause
                when (val problem = (cause as? ApiResult.HttpError)?.let(AvatarProblem::of)) {
                    AvatarProblem.NOT_OPERATOR -> NOT_OPERATOR
                    AvatarProblem.INVALID_IMAGE -> INVALID_IMAGE
                    AvatarProblem.TOO_LARGE -> TOO_LARGE
                    null -> FAILED
                }
            }
        }
    }
}

/**
 * One agent of one server: its avatar color on this phone, its photo (the server's, which only
 * operators change), and which phone tools it may use, and which phone tools it may use
 * (per-agent-device-tools S1, S2). Every change is stored at once; the runtime announces it.
 */
class AgentViewModel(
    private val key: AgentKey,
    info: Flow<AgentInfo?>,
    private val grants: AgentToolGrantStore,
    phone: Flow<DeviceToolSettings>,
    avatar: Flow<AgentAvatar?>,
    private val saveAvatar: suspend (AgentAvatar) -> Unit,
    outdated: Flow<Boolean>,
    photo: Flow<File?>,
    operator: Flow<Boolean>,
    /** Uploads the (already shrunk) JPEG, or removes the photo when null, and re-syncs; the error, or null. */
    private val changePhoto: suspend (ByteArray?) -> AvatarError?,
    private val permissions: DeviceToolPermissions = DeviceToolPermissions(Build.VERSION.SDK_INT),
    /** The SMS subscriptions of every agent (listen-sms S7). */
    subscriptions: Flow<List<ListenedSession>> = flowOf(emptyList()),
    private val stopListening: suspend (SmsSubscription) -> Unit = {},
) : ViewModel() {
    /** What this agent listens to now. */
    val listening: StateFlow<List<SmsSubscription>> = subscriptions
        .map { all -> all.filter { it.active && it.subscription.agent == key }.map { it.subscription } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val state: StateFlow<AgentScreenState> =
        combine(
            combine(info, grants.grants, avatar, outdated) { agent, all, picture, old ->
                AgentScreenState(agent, all[key] ?: AgentToolGrant(), picture, outdated = old)
            },
            photo,
            operator,
        ) { base, file, isOperator -> base.copy(photo = file, operator = isOperator) }.stateIn(viewModelScope, SharingStarted.Eagerly, AgentScreenState())

    /** What the location permissions depend on: background mode, and whether any agent uses location. */
    private val permissionState: StateFlow<PermissionState> = combine(phone, grants.grants, PermissionState::of)
        .stateIn(viewModelScope, SharingStarted.Eagerly, PermissionState())

    private val _locationNote = MutableStateFlow(false)

    /** Background location was refused: location works only while the app is open. */
    val locationNote: StateFlow<Boolean> = _locationNote

    /**
     * A tool switch was flipped. Turning off applies at once; turning on returns the permission
     * groups to ask (the screen launches them, then calls [resolved]). Empty: already applied.
     */
    fun toggle(switch: DeviceToolSwitch, on: Boolean): List<List<String>> {
        val tool = switch.tool() ?: return emptyList()
        if (!on) {
            update { it.with(tool, false) }
            return emptyList()
        }
        val plan = permissions.plan(switch, permissionState.value)
        if (plan.isEmpty()) resolved(switch, emptySet())
        return plan
    }

    /** The permission rounds of [switch] finished with [granted] permissions. */
    fun resolved(switch: DeviceToolSwitch, granted: Set<String>) {
        val tool = switch.tool() ?: return
        val outcome = permissions.outcome(switch, permissionState.value, granted)
        if (!outcome.enable) return
        _locationNote.value = outcome.locationNote
        update { it.with(tool, true) }
    }

    fun setSmsSilent(value: Boolean) = update { it.copy(smsSilent = value) }

    fun setPhotoSilent(value: Boolean) = update { it.copy(photoSilent = value) }

    fun setScreenshotSilent(value: Boolean) = update { it.copy(screenshotSilent = value) }

    fun setSmsAutoReply(value: Boolean) = update { it.copy(smsAutoReply = value) }

    fun cancelListening(subscription: SmsSubscription) {
        viewModelScope.launch { stopListening(subscription) }
    }

    fun setSmsContactsOnly(value: Boolean) = update { it.copy(smsContactsOnly = value) }

    private val _shareNotice = MutableStateFlow(false)

    /** The risk notice shown each time "Share with operators" is turned on (operator-sharing S2). */
    val shareNotice: StateFlow<Boolean> = _shareNotice

    /** Off applies at once; on only shows the notice. */
    fun toggleSharing(on: Boolean) {
        if (on) _shareNotice.value = true else update { it.copy(sharedWithOperators = false) }
    }

    fun dismissShareNotice() {
        _shareNotice.value = false
    }

    /** The notice was accepted: the screen now asks the device lock (S3), then calls [shareConfirmed]. */
    fun acceptShareNotice() {
        _shareNotice.value = false
    }

    /** The device lock was passed, or the device has none. */
    fun shareConfirmed() = update { it.copy(sharedWithOperators = true) }

    private val _avatarError = MutableStateFlow<AvatarError?>(null)

    /** Why the last photo change failed; cleared by the next one or [dismissAvatarError]. */
    val avatarError: StateFlow<AvatarError?> = _avatarError

    private val _avatarBusy = MutableStateFlow(false)

    /** A photo change is on its way to the server. */
    val avatarBusy: StateFlow<Boolean> = _avatarBusy

    /**
     * Sets the photo from [jpeg], an image already shrunk to fit the server's cap (see [AvatarUpload]);
     * null means the picked image could not be prepared. Operators only: for anyone else this does nothing.
     */
    fun setAvatarPhoto(jpeg: ByteArray?) = submitPhoto(jpeg, unreadable = jpeg == null)

    /** Removes the photo from the server. Operators only. */
    fun removeAvatarPhoto() = submitPhoto(null, unreadable = false)

    fun dismissAvatarError() {
        _avatarError.value = null
    }

    private fun submitPhoto(jpeg: ByteArray?, unreadable: Boolean) {
        if (!state.value.operator || _avatarBusy.value) return
        _avatarError.value = null
        if (unreadable) {
            _avatarError.value = AvatarError.UNREADABLE
            return
        }
        _avatarBusy.value = true
        viewModelScope.launch {
            try {
                _avatarError.value = changePhoto(jpeg)
            } finally {
                _avatarBusy.value = false
            }
        }
    }

    fun setAvatarColor(color: Int) = avatar { AgentAvatar(key, color) }

    private fun avatar(next: (AgentAvatar?) -> AgentAvatar) {
        viewModelScope.launch { saveAvatar(next(state.value.avatar)) }
    }

    private fun update(transform: (AgentToolGrant) -> AgentToolGrant) {
        viewModelScope.launch { grants.update(key, transform) }
    }

    private fun DeviceToolSwitch.tool(): DeviceTool? = when (this) {
        DeviceToolSwitch.NOTIFY -> DeviceTool.NOTIFY
        DeviceToolSwitch.GET_LOCATION -> DeviceTool.GET_LOCATION
        DeviceToolSwitch.SEND_SMS -> DeviceTool.SEND_SMS
        DeviceToolSwitch.LISTEN_SMS -> DeviceTool.LISTEN_SMS
        DeviceToolSwitch.FIND_CONTACT -> DeviceTool.FIND_CONTACT
        DeviceToolSwitch.TAKE_PHOTO -> DeviceTool.TAKE_PHOTO
        DeviceToolSwitch.TAKE_SCREENSHOT -> DeviceTool.TAKE_SCREENSHOT
        DeviceToolSwitch.BACKGROUND -> null
    }
}
