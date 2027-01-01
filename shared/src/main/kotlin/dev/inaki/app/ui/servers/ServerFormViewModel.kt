package dev.inaki.app.ui.servers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.inaki.core.api.ApiResult
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerError
import dev.inaki.core.servers.ServerPairing
import dev.inaki.core.servers.ServerResult
import dev.inaki.core.servers.ServerStatus
import dev.inaki.core.tls.Fingerprint
import dev.inaki.core.tls.PairingCode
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

}

enum class FormProblem {
    BLANK_ALIAS, INVALID_ADDRESS, INVALID_PORT, BLANK_TOKEN, INCOMPLETE_TOKEN, INVALID_CODE, CERTIFICATE_MISMATCH,
    FINGERPRINT_REJECTED, TOKEN_REJECTED, TOO_MANY_ATTEMPTS, UNREACHABLE, SERVER_ERROR, NOT_FOUND,
}

data class ServerFormState(
    val id: String? = null,
    val alias: String = "",
    val url: String = "",
    val port: String = "",
    /** A token as `XXXX-XXXX`, maybe unfinished, or the whole text of a QR. Written with [withCode]. */
    val code: String = "",
    /** The last thing written as the token had a 1 or a 9, which no token has. */
    val oneOrNine: Boolean = false,
    val pairing: ServerPairing? = null,
    val busy: Boolean = false,
    val problem: FormProblem? = null,
    val confirmFingerprint: String? = null,
    val status: ServerStatus? = null,
    /** The connection test is running. */
    val checking: Boolean = false,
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
                _state.update { state ->
                    if (server == null) state.copy(problem = FormProblem.NOT_FOUND)
                    else state.copy(
                        alias = server.alias,
                        url = server.url,
                        port = server.port?.toString().orEmpty(),
                        pairing = server.pairing,
                    )
                }
            }
        }
    }

    fun update(change: (ServerFormState) -> ServerFormState) = _state.update(change)

    /**
     * What the camera read. A QR that carries the server address (the one the server's browser
     * first run draws) fills a NEW server and pairs it at once, with nothing typed. For a server
     * that already exists only the code is taken: a QR never moves a saved server elsewhere.
     */
    fun scanned(text: String) {
        _state.update { it.withCode(text) }
        val form = _state.value
        if (form.id == null && form.problem != FormProblem.INVALID_CODE && PairingCode.parse(text)?.address != null) save()
    }

    fun save() {
        if (_state.value.busy) return
        _state.update { it.withTypedQr() }
        val form = _state.value
        if (form.id == null && isQr(form.url)) return
        // A server with half a token would be left saved but unpaired.
        if (form.token.length in 1 until TokenInput.LENGTH) return fail(FormProblem.INCOMPLETE_TOKEN)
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
                    _state.update { it.copy(id = id, pairing = saved.value.pairing) }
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
