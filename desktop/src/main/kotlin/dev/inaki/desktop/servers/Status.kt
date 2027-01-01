package dev.inaki.desktop.servers

import androidx.compose.ui.graphics.Color
import dev.inaki.app.ui.servers.FormProblem
import dev.inaki.core.servers.ServerStatus
import dev.inaki.desktop.resources.*
import org.jetbrains.compose.resources.StringResource

/** What a server's last answer says; null while it is being asked. */
fun ServerStatus?.label(): StringResource = when (this) {
    null -> Res.string.status_checking
    ServerStatus.ONLINE -> Res.string.status_connected
    ServerStatus.OFFLINE -> Res.string.status_offline
    ServerStatus.KEY_CHANGED -> Res.string.status_key_changed
    ServerStatus.REVOKED -> Res.string.status_revoked
    ServerStatus.UNPAIRED -> Res.string.status_unpaired
}

/** The colors of the Android app. */
fun ServerStatus?.color(): Color = when (this) {
    ServerStatus.ONLINE -> Color(0xFF2E7D32)
    ServerStatus.UNPAIRED -> Color(0xFFF9A825)
    ServerStatus.KEY_CHANGED, ServerStatus.REVOKED -> Color(0xFFBA1A1A)
    ServerStatus.OFFLINE, null -> Color(0xFF888888)
}

fun FormProblem.message(): StringResource = when (this) {
    FormProblem.BLANK_ALIAS -> Res.string.problem_blank_alias
    FormProblem.INVALID_ADDRESS -> Res.string.problem_invalid_address
    FormProblem.INVALID_PORT -> Res.string.problem_invalid_port
    FormProblem.BLANK_TOKEN -> Res.string.problem_blank_token
    FormProblem.INCOMPLETE_TOKEN -> Res.string.problem_incomplete_token
    FormProblem.INVALID_CODE -> Res.string.problem_invalid_code
    FormProblem.CERTIFICATE_MISMATCH -> Res.string.problem_certificate_mismatch
    FormProblem.FINGERPRINT_REJECTED -> Res.string.problem_fingerprint_rejected
    FormProblem.TOKEN_REJECTED -> Res.string.problem_token_rejected
    FormProblem.TOO_MANY_ATTEMPTS -> Res.string.problem_too_many_attempts
    FormProblem.UNREACHABLE -> Res.string.problem_unreachable
    FormProblem.SERVER_ERROR -> Res.string.problem_server_error
    FormProblem.NOT_FOUND -> Res.string.problem_not_found
}
