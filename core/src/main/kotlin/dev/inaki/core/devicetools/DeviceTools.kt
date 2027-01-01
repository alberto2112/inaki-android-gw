package dev.inaki.core.devicetools

import kotlinx.serialization.json.JsonObject
import java.time.Instant

// Shared types of the device tools feature (odd/tasks/device-tools.md, S1-S8).
// Wire names stay exactly as the server contract spells them.

/** A tool this device can run for the agent. [wire] is the name on the wire (S1, S5). */
enum class DeviceTool(val wire: String) {
    NOTIFY("notify"),
    GET_LOCATION("get_location"),
    SEND_SMS("send_sms"),
    FIND_CONTACT("find_contact"),
    TAKE_PHOTO("take_photo"),
    TAKE_SCREENSHOT("take_screenshot"),
    LISTEN_SMS("listen_sms"),

    /** Only a computer runs it, never a phone (desktop-tools S1). */
    RUN_ON_USER_COMPUTER("run_on_user_computer");

    companion object {
        fun fromWire(name: String): DeviceTool? = entries.firstOrNull { it.wire == name }
    }
}

/**
 * The per-phone settings (per-agent-device-tools S2). Which tools an agent may use, and its SMS
 * and sharing flags, are an [AgentToolGrant].
 */
data class DeviceToolSettings(
    val background: Boolean = false,
)

/** One agent of one paired server: the unit device tools are granted to (per-agent-device-tools S1). */
data class AgentKey(val serverId: String, val agentId: String)

/**
 * What the user granted one agent (per-agent-device-tools S1, S2). Defaults are the safe ones:
 * every tool off, SMS confirmed and only to contacts, captures confirmed, nothing shared with operators.
 */
data class AgentToolGrant(
    val tools: Set<DeviceTool> = emptySet(),
    val smsSilent: Boolean = false,
    val smsContactsOnly: Boolean = true,
    /** Lets other operators call this agent's tools on this device (operator-sharing S1, share-devices S2). */
    val sharedWithOperators: Boolean = false,
    /** Photos are taken without asking first (capture-tools S4). */
    val photoSilent: Boolean = false,
    /** Screenshots are taken without asking first (capture-tools S4). */
    val screenshotSilent: Boolean = false,
    /** SMS to the numbers this agent listens to go out without asking (listen-sms S5). */
    val smsAutoReply: Boolean = false,
    /** Commands run on this computer without asking first (desktop-tools S4). */
    val commandSilent: Boolean = false,
) {
    fun isEnabled(tool: DeviceTool): Boolean = tool in tools

    fun with(tool: DeviceTool, on: Boolean): AgentToolGrant = copy(tools = if (on) tools + tool else tools - tool)
}

/** The agent a `device.tool_call` comes from (per-agent-device-tools S5). */
data class CallAgent(val id: String, val name: String)

/** The user of the server who asked for a call on this phone, when it is not its owner (operator-sharing S7, S8). */
data class Requester(val id: String, val name: String)

/**
 * One `device.tool_call` from a server (S2). [tool] is kept raw so an unknown name can be refused.
 * [requestedBy] is null for the owner's own calls. [agent] is null only from a server that does
 * not send it, and such a call is refused (per-agent-device-tools S9).
 */
data class DeviceToolCall(
    val callId: String,
    val tool: String,
    val args: JsonObject,
    val expiresAt: Instant?,
    val requestedBy: Requester? = null,
    val agent: CallAgent? = null,
)

/** What the device answers to a call (S3). */
sealed interface DeviceToolOutcome {
    data class Ok(val result: JsonObject) : DeviceToolOutcome
    data class Error(val error: String, val detail: String? = null) : DeviceToolOutcome

    /** A capture: the JPEG itself is the answer (capture-tools S5). */
    class Image(val jpeg: ByteArray) : DeviceToolOutcome
}

/** Error classes the device sends (S5). */
object DeviceToolErrors {
    const val TOOL_DISABLED = "tool_disabled"
    const val PERMISSION_DENIED = "permission_denied"
    const val INVALID_ARGS = "invalid_args"

    /** The text takes more SMS than allowed (listen-sms S7). */
    const val TEXT_TOO_LONG = "text_too_long"
    const val LOCATION_UNAVAILABLE = "location_unavailable"
    const val REJECTED_BY_USER = "rejected_by_user"
    const val CONFIRMATION_TIMEOUT = "confirmation_timeout"
    const val CAMERA_UNAVAILABLE = "camera_unavailable"
    const val ACCESSIBILITY_DISABLED = "accessibility_disabled"
    const val SECURE_WINDOW = "secure_window"
    const val NOT_SUPPORTED = "not_supported"
    const val SCREENSHOT_FAILED = "screenshot_failed"

    /** `listen_sms` (listen-sms S10): another agent listens to that number. */
    const val ALREADY_LISTENING = "already_listening"
    const val NOT_IN_CONTACTS = "not_in_contacts"

    /** The session of the subscription could not be opened; nothing is subscribed. */
    const val SESSION_FAILED = "session_failed"

    /** `run_on_user_computer` (desktop-tools S2): nothing ran. */
    const val INVALID_WORKING_DIR = "invalid_working_dir"
    const val START_FAILED = "start_failed"

    /** The server called it off (desktop-tools S7). Only for the journal: nobody waits for the answer. */
    const val CANCELLED = "cancelled"
}

/** Per-recipient status of `send_sms` (S5, S8). */
enum class SmsStatus(val wire: String) {
    SENT("sent"),
    FAILED("failed"),
    NOT_IN_CONTACTS("not_in_contacts"),
}
