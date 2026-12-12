package dev.inaki.app.ui.servers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.inaki.app.data.db.ServerAvatar
import dev.inaki.core.api.ApiResult
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerError
import dev.inaki.core.servers.ServerPairing
import dev.inaki.core.servers.ServerResult
import dev.inaki.core.servers.ServerStatus
import dev.inaki.core.tls.Fingerprint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the server form needs from the server use cases (an adapter over [dev.inaki.core.servers.ServerManager]). */
interface ServerActions {
    suspend fun get(id: String): Server?
    suspend fun add(alias: String, url: String, port: Int?): ServerResult<Server>
    suspend fun edit(id: String, alias: String, url: String, port: Int?): ServerResult<Server>
    suspend fun pair(id: String, code: String, confirmed: Fingerprint?): ServerResult<Server>
    suspend fun remove(id: String)
    suspend fun check(id: String): ServerStatus

    /** The server's avatar on this device, null for the default look. */
    suspend fun avatar(id: String): ServerAvatar?
    suspend fun setAvatar(avatar: ServerAvatar)
}

enum class FormProblem {
    BLANK_ALIAS, INVALID_ADDRESS, INVALID_PORT, BLANK_TOKEN, INVALID_CODE, CERTIFICATE_MISMATCH,
    FINGERPRINT_REJECTED, TOKEN_REJECTED, TOO_MANY_ATTEMPTS, UNREACHABLE, SERVER_ERROR, NOT_FOUND,
}

data class ServerFormState(
    val id: String? = null,
    val alias: String = "",
    val url: String = "",
    val port: String = "",
    val code: String = "",
    val pairing: ServerPairing? = null,
    val busy: Boolean = false,
    val problem: FormProblem? = null,
    val confirmFingerprint: String? = null,
    val status: ServerStatus? = null,
    /** The connection test is running. */
    val checking: Boolean = false,
    /** Index into the avatar palette; null = derived from the server id. */
    val avatarColor: Int? = null,
    /** A square JPEG picked by the person. */
    val avatarPhoto: ByteArray? = null,
    /** The person picked a color / photo here: written on save, and kept over a late load. */
    val avatarColorChanged: Boolean = false,
    val avatarPhotoChanged: Boolean = false,
    val done: Boolean = false,
)

fun ServerError.toProblem(): FormProblem = when (this) {
    ServerError.BlankAlias -> FormProblem.BLANK_ALIAS
    ServerError.InvalidAddress -> FormProblem.INVALID_ADDRESS
    ServerError.BlankToken -> FormProblem.BLANK_TOKEN
    ServerError.InvalidCode -> FormProblem.INVALID_CODE
    ServerError.CertificateMismatch -> FormProblem.CERTIFICATE_MISMATCH
    is ServerError.ConfirmFingerprint -> FormProblem.FINGERPRINT_REJECTED
    ServerError.NotFound -> FormProblem.NOT_FOUND
    ServerError.NotPaired -> FormProblem.SERVER_ERROR
    // Session titles and instructions never reach this form.
    ServerError.BlankTitle, ServerError.InstructionsTooLong -> FormProblem.SERVER_ERROR
    is ServerError.Api -> when (val cause = cause) {
        is ApiResult.NetworkError -> FormProblem.UNREACHABLE
        is ApiResult.HttpError -> when {
            cause.status == 429 -> FormProblem.TOO_MANY_ATTEMPTS
            cause.error == TOKEN_REJECTED -> FormProblem.TOKEN_REJECTED
            else -> FormProblem.SERVER_ERROR
        }
        is ApiResult.Ok -> FormProblem.SERVER_ERROR
    }
}

/** Server class of `/v1/pair` for a registration token that does not exist, expired or was used. */
private const val TOKEN_REJECTED = "token_invalido"

/**
 * Adds or edits a server and, when a code is given, pairs it (S7, S15). A server with its own
 * certificate and a code without pin stops at [ServerFormState.confirmFingerprint]: the token
 * is sent only after the person confirms the fingerprint matches the one the server shows.
 */
class ServerFormViewModel(serverId: String?, private val actions: ServerActions) : ViewModel() {
    private val _state = MutableStateFlow(ServerFormState(id = serverId))
    val state: StateFlow<ServerFormState> = _state

    /** The key shown in [ServerFormState.confirmFingerprint], waiting for the person. */
    private var pendingKey: Fingerprint? = null

    init {
        if (serverId != null) {
            viewModelScope.launch {
                val server = actions.get(serverId)
                val avatar = server?.let { actions.avatar(serverId) }
                _state.update { state ->
                    if (server == null) state.copy(problem = FormProblem.NOT_FOUND)
                    else state.copy(
                        alias = server.alias,
                        url = server.url,
                        port = server.port?.toString().orEmpty(),
                        pairing = server.pairing,
                        // A choice made before the load finished wins over the stored one, field by field.
                        avatarColor = if (state.avatarColorChanged) state.avatarColor else avatar?.color,
                        avatarPhoto = if (state.avatarPhotoChanged) state.avatarPhoto else avatar?.photo,
                    )
                }
            }
        }
    }

    fun update(change: (ServerFormState) -> ServerFormState) = _state.update(change)

    fun setAvatarPhoto(photo: ByteArray) = _state.update { it.copy(avatarPhoto = photo, avatarPhotoChanged = true) }

    fun removeAvatarPhoto() = _state.update { it.copy(avatarPhoto = null, avatarPhotoChanged = true) }

    fun setAvatarColor(color: Int) = _state.update { it.copy(avatarColor = color, avatarColorChanged = true) }

    fun save() {
        val form = _state.value
        if (form.busy) return
        val port = form.port.trim().let { text ->
            if (text.isEmpty()) null
            else text.toIntOrNull()?.takeIf { it in 1..65535 } ?: return fail(FormProblem.INVALID_PORT)
        }
        work {
            val saved = when (val id = form.id) {
                null -> actions.add(form.alias, form.url, port)
                else -> actions.edit(id, form.alias, form.url, port)
            }
            when (saved) {
                is ServerResult.Err -> fail(saved.error.toProblem())
                is ServerResult.Ok -> {
                    val id = saved.value.id
                    if (form.avatarColorChanged || form.avatarPhotoChanged) {
                        actions.setAvatar(ServerAvatar(id, form.avatarColor, form.avatarPhoto))
                    }
                    _state.update { it.copy(id = id, pairing = saved.value.pairing, avatarColorChanged = false, avatarPhotoChanged = false) }
                    if (form.code.isBlank()) finish() else pair(saved.value.id, form.code, confirmed = null)
                }
            }
        }
    }

    fun confirmFingerprint() {
        val key = pendingKey ?: return
        val id = _state.value.id ?: return
        pendingKey = null
        _state.update { it.copy(confirmFingerprint = null) }
        work { pair(id, _state.value.code, key) }
    }

    /** The fingerprints differ: nothing is sent, the server stays unpaired. */
    fun rejectFingerprint() {
        pendingKey = null
        _state.update { it.copy(confirmFingerprint = null, problem = FormProblem.FINGERPRINT_REJECTED) }
    }

    fun check() {
        val id = _state.value.id ?: return
        _state.update { it.copy(checking = true) }
        work {
            val status = actions.check(id)
            _state.update { it.copy(status = status, busy = false, checking = false) }
        }
    }

    fun remove() {
        val id = _state.value.id ?: return
        work {
            actions.remove(id)
            finish()
        }
    }

    private suspend fun pair(id: String, code: String, confirmed: Fingerprint?) {
        when (val result = actions.pair(id, code, confirmed)) {
            is ServerResult.Ok -> finish()
            is ServerResult.Err -> when (val error = result.error) {
                is ServerError.ConfirmFingerprint -> {
                    pendingKey = error.fingerprint
                    _state.update { it.copy(busy = false, confirmFingerprint = error.fingerprint.display) }
                }
                else -> fail(error.toProblem())
            }
        }
    }

    private fun work(block: suspend () -> Unit) {
        _state.update { it.copy(busy = true, problem = null, status = null) }
        viewModelScope.launch { block() }
    }

    private fun finish() = _state.update { it.copy(busy = false, done = true) }

    private fun fail(problem: FormProblem) = _state.update { it.copy(busy = false, problem = problem) }
}
