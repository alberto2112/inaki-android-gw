package dev.inaki.core.devicetools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.text.Normalizer
import java.time.Duration
import java.time.Instant

/** Runs a [DeviceToolCall] on a computer, as [DeviceToolDispatcher] does on a phone (desktop-tools S1-S6). */
class ComputerToolDispatcher(
    grant: suspend (AgentKey) -> AgentToolGrant,
    private val runner: CommandRunner,
    private val screenshots: ScreenshotTaker,
    /** How this computer is called, as the servers know it: for the agent to know where it ran. */
    private val name: suspend () -> String,
    confirmer: DeviceConfirmer,
    private val clock: () -> Instant,
) {
    private val gate = DeviceToolGate(grant, confirmer, clock)

    /** [onFolder] gets the folder the command is to run in, before anybody is asked about it. */
    suspend fun handle(serverId: String, call: DeviceToolCall, onFolder: (String) -> Unit = {}): DeviceToolOutcome {
        val entry = when (val entry = gate.enter(serverId, call)) {
            is DeviceToolGate.Entry.Refused -> return entry.outcome
            is DeviceToolGate.Entry.Allowed -> entry
        }
        // Whatever the sharing says: nobody else uses this computer (S5).
        if (call.requestedBy != null) return disabled("Only the owner of this computer can use its tools.")
        return when (entry.tool) {
            DeviceTool.RUN_ON_USER_COMPUTER -> run(call.withoutNulls(), entry.grant, onFolder)
            DeviceTool.TAKE_SCREENSHOT -> takeScreenshot(call, entry.grant)
            else -> disabled("This computer does not offer this tool.")
        }
    }

    /** Taken first and asked about later: the question would be in it, and the person sees what they let go. */
    private suspend fun takeScreenshot(call: DeviceToolCall, settings: AgentToolGrant): DeviceToolOutcome {
        if (call.expiresAt != null && clock() > call.expiresAt) {
            return DeviceToolOutcome.Error(DeviceToolErrors.SCREENSHOT_FAILED, "The call reached this computer too late, or its clock is wrong.")
        }
        val jpeg = when (val taken = screenshots.take(confirmed = false)) {
            is CaptureResult.Taken -> taken.jpeg
            CaptureResult.PermissionDenied -> return DeviceToolOutcome.Error(
                DeviceToolErrors.PERMISSION_DENIED,
                "The system of this computer does not let Inaki capture the screen. The user must allow it in its settings.",
            )
            is CaptureResult.Failed -> return DeviceToolOutcome.Error(taken.error, taken.detail?.take(MAX_DETAIL))
        }
        if (!settings.screenshotSilent) {
            val request = ScreenConfirmationRequest(jpeg, call.expiresAt?.minus(DeviceToolDispatcher.AFTER_ANSWER), agent = call.agent)
            gate.ask(request, "Nothing was sent")?.let { return it }
        }
        return DeviceToolOutcome.Image(jpeg)
    }

    private suspend fun run(call: DeviceToolCall, settings: AgentToolGrant, onFolder: (String) -> Unit): DeviceToolOutcome {
        // Leaving one out could run something else than what was asked.
        val unknown = call.args.keys - ARGUMENTS
        if (unknown.isNotEmpty()) return invalid("Unknown arguments: ${unknown.sorted().joinToString()}. Nothing ran.")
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
        onFolder(folder)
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
            is CommandResult.NotStarted -> DeviceToolOutcome.Error(DeviceToolErrors.START_FAILED, result.detail.take(MAX_DETAIL))
            is CommandResult.Ended -> DeviceToolOutcome.Ok(
                buildJsonObject {
                    put("exit_code", result.exitCode)
                    put("output", result.output)
                    put("timed_out", result.timedOut)
                    put("truncated", result.truncated)
                    put("computer", name())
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

        private val ARGUMENTS = setOf("command", "timeout", "working_dir")

        /** The server refuses an answer with a longer one than twice this. */
        private const val MAX_DETAIL = 500

        /** What the server waits on top of the time to answer and the time of the command. */
        private val MARGIN: Duration = Duration.ofSeconds(10)
    }
}

/**
 * [command] with the characters that are not seen, that change the order of the others or that pass
 * for a space or a sign of the shell, written out: what is approved is what is read.
 */
fun visibleCommand(command: String): String = buildString {
    command.codePoints().forEach { point ->
        val hidden = when (Character.getType(point).toByte()) {
            Character.CONTROL -> point != '\n'.code && point != '\t'.code
            Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR, Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED -> true
            Character.SPACE_SEPARATOR -> point != ' '.code
            else -> point in BLANK || BLANKS.any { point in it } || point.passesForASign()
        }
        if (hidden) append("⟨U+%04X⟩".format(point)) else appendCodePoint(point)
    }
}

/** Letters and marks that are drawn as nothing, or as a gap: Hangul and Khmer fillers, the joiner of marks, an empty Braille cell and a few rarer ones. */
private val BLANK = setOf(0x034F, 0x115F, 0x1160, 0x17B4, 0x17B5, 0x2800, 0x3164, 0xFFA0, 0x13441, 0x16FE4, 0x1D159)

/** What chooses between two drawings of the character before it. */
private val BLANKS = listOf(0x180B..0x180F, 0xFE00..0xFE0F, 0xE0100..0xE01EF)

/** Whether it is another way to write one of the signs of ASCII, as the wide `＃` is of `#`. */
private fun Int.passesForASign(): Boolean {
    if (this < 0x80) return false
    val plain = Normalizer.normalize(String(Character.toChars(this)), Normalizer.Form.NFKC)
    return plain.length == 1 && plain[0] in '!'..'~' && !plain[0].isLetterOrDigit()
}
