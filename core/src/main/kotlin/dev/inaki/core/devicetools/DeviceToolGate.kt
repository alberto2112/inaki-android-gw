package dev.inaki.core.devicetools

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import java.time.Duration
import java.time.Instant

/**
 * What every call passes before anything happens on this device: the grant of its agent, read again
 * on every call (S6), and the person's answer. The server's view of it is never trusted
 * (per-agent-device-tools S9).
 */
internal class DeviceToolGate(
    private val grant: suspend (AgentKey) -> AgentToolGrant,
    private val confirmer: DeviceConfirmer,
    private val clock: () -> Instant,
) {
    sealed interface Entry {
        class Allowed(val tool: DeviceTool, val agent: CallAgent, val key: AgentKey, val grant: AgentToolGrant) : Entry
        class Refused(val outcome: DeviceToolOutcome.Error) : Entry
    }

    /**
     * Refused with `tool_disabled` when the call names no agent, when that agent was not granted the
     * tool on that server, or when another user asks and that agent does not share.
     */
    suspend fun enter(serverId: String, call: DeviceToolCall): Entry {
        val tool = DeviceTool.fromWire(call.tool) ?: return Entry.Refused(invalid("Unknown tool `${call.tool}`."))
        val agent = call.agent ?: return Entry.Refused(disabled("The call does not say which agent asks for it."))
        val key = AgentKey(serverId, agent.id)
        val current = grant(key)
        if (!current.isEnabled(tool)) return Entry.Refused(disabled("The user has not enabled this tool for this agent in the app."))
        if (call.requestedBy != null && !current.sharedWithOperators) {
            return Entry.Refused(disabled("The user does not share this agent's tools with operators."))
        }
        return Entry.Allowed(tool, agent, key, current)
    }

    /** Null when the person allows it, or the error to answer. [nothing] says what did not happen. */
    suspend fun ask(request: DeviceConfirmationRequest, nothing: String): DeviceToolOutcome.Error? = when (confirm(request)) {
        ConfirmationOutcome.APPROVED -> null
        ConfirmationOutcome.REJECTED -> DeviceToolOutcome.Error(
            DeviceToolErrors.REJECTED_BY_USER,
            "The user saw the confirmation and rejected it. $nothing.",
        )
        ConfirmationOutcome.TIMED_OUT -> DeviceToolOutcome.Error(
            DeviceToolErrors.CONFIRMATION_TIMEOUT,
            "The user did not answer the confirmation in time. $nothing; the user did not reject it.",
        )
    }

    /** No answer before the call expires is a timeout, not a rejection. */
    private suspend fun confirm(request: DeviceConfirmationRequest): ConfirmationOutcome {
        val expiresAt = request.expiresAt
        val answer = if (expiresAt == null) {
            confirmer.confirm(request)
        } else {
            val remaining = Duration.between(clock(), expiresAt)
            if (remaining.isZero || remaining.isNegative) return ConfirmationOutcome.TIMED_OUT
            withTimeoutOrNull(remaining.toMillis()) { confirmer.confirm(request) } ?: return ConfirmationOutcome.TIMED_OUT
        }
        return if (answer == Confirmation.APPROVED) ConfirmationOutcome.APPROVED else ConfirmationOutcome.REJECTED
    }
}

/** An argument sent as null was not given. */
internal fun DeviceToolCall.withoutNulls() = copy(args = JsonObject(args.filterValues { it !is JsonNull }))

internal fun invalid(detail: String) = DeviceToolOutcome.Error(DeviceToolErrors.INVALID_ARGS, detail)

internal fun disabled(detail: String) = DeviceToolOutcome.Error(DeviceToolErrors.TOOL_DISABLED, detail)
