package dev.inaki.core.devicetools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.time.Duration
import java.time.Instant

/** Runs a [DeviceToolCall] on a computer, as [DeviceToolDispatcher] does on a phone (desktop-tools S1-S6). */
class ComputerToolDispatcher(
    grant: suspend (AgentKey) -> AgentToolGrant,
    private val runner: CommandRunner,
    confirmer: DeviceConfirmer,
    private val clock: () -> Instant,
) {
    private val gate = DeviceToolGate(grant, confirmer, clock)

    suspend fun handle(serverId: String, call: DeviceToolCall): DeviceToolOutcome {
        val entry = when (val entry = gate.enter(serverId, call)) {
            is DeviceToolGate.Entry.Refused -> return entry.outcome
            is DeviceToolGate.Entry.Allowed -> entry
        }
        if (entry.tool != DeviceTool.RUN_ON_USER_COMPUTER) return disabled("This computer does not offer this tool.")
        // Whatever the sharing says: nobody else runs commands here (S5).
        if (call.requestedBy != null) return disabled("Only the owner of this computer can have commands run on it.")
        return run(call, entry.grant)
    }

    private suspend fun run(call: DeviceToolCall, settings: AgentToolGrant): DeviceToolOutcome {
        val command = call.args.text("command") ?: return invalid("`command` must be a non-empty string.")
        val seconds = when (val raw = call.args["timeout"]) {
            null -> DEFAULT_SECONDS
            else -> (raw as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull?.takeIf { it in 1..MAX_SECONDS }
                ?: return invalid("`timeout` must be an integer from 1 to $MAX_SECONDS.")
        }
        val asked = when {
            "working_dir" !in call.args -> null
            else -> call.args.text("working_dir") ?: return invalid("`working_dir` must be a non-empty string.")
        }
        val folder = runner.folder(asked)
            ?: return DeviceToolOutcome.Error(DeviceToolErrors.INVALID_WORKING_DIR, "There is no such folder on this computer. Nothing ran.")
        val timeout = Duration.ofSeconds(seconds.toLong())
        // The server stops waiting then: the command needs its whole time before that.
        val startBy = call.expiresAt?.minus(timeout)?.minus(MARGIN)
        if (!settings.commandSilent) {
            gate.ask(CommandConfirmationRequest(command, folder, startBy, agent = call.agent), "Nothing ran")?.let { return it }
        }
        // A computer that slept reads, or is answered, long after: nobody waits for that command any more.
        if (startBy != null && clock() > startBy) {
            return DeviceToolOutcome.Error(
                DeviceToolErrors.START_FAILED,
                "The call reached this computer too late, or its clock is wrong. Nothing ran.",
            )
        }
        return when (val result = runner.run(CommandRequest(command, folder, timeout))) {
            is CommandResult.NotStarted -> DeviceToolOutcome.Error(DeviceToolErrors.START_FAILED, result.detail)
            is CommandResult.Ended -> DeviceToolOutcome.Ok(
                buildJsonObject {
                    put("exit_code", result.exitCode)
                    put("output", result.output)
                    put("timed_out", result.timedOut)
                    put("truncated", result.truncated)
                    put("computer", runner.computer)
                    put("os", runner.os)
                },
            )
        }
    }

    /** As it is: a command is not trimmed. */
    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

    companion object {
        const val DEFAULT_SECONDS = 120
        const val MAX_SECONDS = 900

        /** What the server waits on top of the time to answer and the time of the command. */
        private val MARGIN: Duration = Duration.ofSeconds(10)
    }
}

/**
 * [command] with the characters that are not seen, or that change the order of the others, written
 * out: what is approved is what is read.
 */
fun visibleCommand(command: String): String = buildString {
    command.codePoints().forEach { point ->
        val hidden = when (Character.getType(point).toByte()) {
            Character.CONTROL -> point != '\n'.code && point != '\t'.code
            Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR, Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED -> true
            else -> false
        }
        if (hidden) append("⟨U+%04X⟩".format(point)) else appendCodePoint(point)
    }
}
