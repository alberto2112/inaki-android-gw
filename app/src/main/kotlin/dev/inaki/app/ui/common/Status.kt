package dev.inaki.app.ui.common

import androidx.annotation.StringRes
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import dev.inaki.app.R
import dev.inaki.app.ui.servers.FormProblem
import dev.inaki.app.ui.sessions.OverallStatus
import dev.inaki.core.servers.ServerStatus

@StringRes
fun ServerStatus?.label(): Int = when (this) {
    null -> R.string.status_checking
    ServerStatus.ONLINE -> R.string.status_connected
    ServerStatus.OFFLINE -> R.string.status_offline
    ServerStatus.KEY_CHANGED -> R.string.status_key_changed
    ServerStatus.REVOKED -> R.string.status_revoked
    ServerStatus.UNPAIRED -> R.string.status_unpaired
}

@StringRes
fun OverallStatus.label(): Int = when (this) {
    OverallStatus.CONNECTED -> R.string.status_connected
    OverallStatus.CHECKING -> R.string.status_checking
    OverallStatus.OFFLINE -> R.string.status_offline
    OverallStatus.ATTENTION -> R.string.status_attention
    OverallStatus.UNPAIRED -> R.string.status_unpaired
}

@StringRes
fun FormProblem.message(): Int = when (this) {
    FormProblem.BLANK_ALIAS -> R.string.problem_blank_alias
    FormProblem.INVALID_ADDRESS -> R.string.problem_invalid_address
    FormProblem.INVALID_PORT -> R.string.problem_invalid_port
    FormProblem.BLANK_TOKEN -> R.string.problem_blank_token
    FormProblem.INVALID_CODE -> R.string.problem_invalid_code
    FormProblem.CERTIFICATE_MISMATCH -> R.string.problem_certificate_mismatch
    FormProblem.FINGERPRINT_REJECTED -> R.string.problem_fingerprint_rejected
    FormProblem.TOKEN_REJECTED -> R.string.problem_token_rejected
    FormProblem.TOO_MANY_ATTEMPTS -> R.string.problem_too_many_attempts
    FormProblem.UNREACHABLE -> R.string.problem_unreachable
    FormProblem.SERVER_ERROR -> R.string.problem_server_error
    FormProblem.NOT_FOUND -> R.string.problem_not_found
}

enum class Tone { GOOD, NEUTRAL, BAD }

fun ServerStatus?.tone(): Tone = when (this) {
    ServerStatus.ONLINE -> Tone.GOOD
    ServerStatus.KEY_CHANGED, ServerStatus.REVOKED -> Tone.BAD
    else -> Tone.NEUTRAL
}

fun OverallStatus.tone(): Tone = when (this) {
    OverallStatus.CONNECTED -> Tone.GOOD
    OverallStatus.ATTENTION -> Tone.BAD
    else -> Tone.NEUTRAL
}

/** The text and border color of a status with this tone. */
@Composable
fun Tone.color(): Color = when (this) {
    Tone.GOOD -> ConnectionColors.connected
    Tone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
    Tone.BAD -> MaterialTheme.colorScheme.error
}

@Composable
fun StatusChip(@StringRes label: Int, tone: Tone) {
    val color = tone.color()
    AssistChip(
        onClick = {},
        label = { Text(stringResource(label)) },
        colors = AssistChipDefaults.assistChipColors(labelColor = color),
    )
}
