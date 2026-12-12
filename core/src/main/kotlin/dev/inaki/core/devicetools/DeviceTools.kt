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
    FIND_CONTACT("find_contact");

    companion object {
        fun fromWire(name: String): DeviceTool? = entries.firstOrNull { it.wire == name }
    }
}

/** The user's switches (S7). Defaults are the safe ones: every tool off. */
data class DeviceToolSettings(
    val notify: Boolean = false,
    val getLocation: Boolean = false,
    val sendSms: Boolean = false,
    val smsSilent: Boolean = false,
    val smsContactsOnly: Boolean = true,
    val background: Boolean = false,
    val findContact: Boolean = false,
    /** Lets other operators call the enabled tools of this phone (odd/tasks/operator-sharing.md, S1). */
    val shareWithOperators: Boolean = false,
) {
    fun isEnabled(tool: DeviceTool): Boolean = when (tool) {
        DeviceTool.NOTIFY -> notify
        DeviceTool.GET_LOCATION -> getLocation
        DeviceTool.SEND_SMS -> sendSms
        DeviceTool.FIND_CONTACT -> findContact
    }

    /** The full enabled set sent by the capability announce (S1). */
    fun enabledTools(): Set<DeviceTool> = DeviceTool.entries.filterTo(mutableSetOf()) { isEnabled(it) }
}

/** The user of the server who asked for a call on this phone, when it is not its owner (operator-sharing S7, S8). */
data class Requester(val id: String, val name: String)

/**
 * One `device.tool_call` from a server (S2). [tool] is kept raw so an unknown name can be refused.
 * [requestedBy] is null for the owner's own calls.
 */
data class DeviceToolCall(
    val callId: String,
    val tool: String,
    val args: JsonObject,
    val expiresAt: Instant?,
    val requestedBy: Requester? = null,
)

/** What the device answers to a call (S3). */
sealed interface DeviceToolOutcome {
    data class Ok(val result: JsonObject) : DeviceToolOutcome
    data class Error(val error: String, val detail: String? = null) : DeviceToolOutcome
}

/** Error classes the device sends (S5). */
object DeviceToolErrors {
    const val TOOL_DISABLED = "tool_disabled"
    const val PERMISSION_DENIED = "permission_denied"
    const val INVALID_ARGS = "invalid_args"
    const val LOCATION_UNAVAILABLE = "location_unavailable"
    const val REJECTED_BY_USER = "rejected_by_user"
    const val CONFIRMATION_TIMEOUT = "confirmation_timeout"
}

/** Per-recipient status of `send_sms` (S5, S8). */
enum class SmsStatus(val wire: String) {
    SENT("sent"),
    FAILED("failed"),
    NOT_IN_CONTACTS("not_in_contacts"),
}
