package dev.inaki.core.devicetools

import java.time.Duration
import java.time.Instant

// Ports of the device tools (S5, S8, S9, S12). The Android adapters implement them.

enum class NotifyResult { SHOWN, PERMISSION_DENIED }

fun interface DeviceNotifier {
    suspend fun notify(title: String, text: String): NotifyResult
}

sealed interface LocationResult {
    data class Found(val lat: Double, val lon: Double, val accuracyM: Double, val time: Instant) : LocationResult
    data object PermissionDenied : LocationResult
    data object Unavailable : LocationResult
}

fun interface DeviceLocator {
    suspend fun current(): LocationResult
}

enum class ContactMatch { IN_CONTACTS, NOT_IN_CONTACTS, PERMISSION_DENIED }

/** Matches a number against the address book (Android's `PhoneNumberUtils`, so `+34` vs none is handled). */
fun interface ContactsLookup {
    suspend fun check(number: String): ContactMatch
}

/** The name of the contact with that number, or null. */
fun interface ContactNames {
    suspend fun nameOf(number: String): String?
}

/** One address-book contact found by name (find-contact S1). */
data class FoundContact(val name: String, val numbers: List<String>)

sealed interface ContactSearchResult {
    data class Found(val contacts: List<FoundContact>) : ContactSearchResult
    data object PermissionDenied : ContactSearchResult
}

/** Finds contacts by display name, matched the way Android's contacts filter does (find-contact S1). */
fun interface ContactsDirectory {
    suspend fun search(query: String, limit: Int): ContactSearchResult
}

enum class SmsSendResult { SENT, FAILED, PERMISSION_DENIED }

fun interface SmsSender {
    suspend fun send(number: String, text: String): SmsSendResult
}

/** How many SMS a text takes, as the phone would split it. */
fun interface SmsPartCounter {
    fun count(text: String): Int
}

/** Which camera of the phone `take_photo` uses; the rear one unless told otherwise (capture-tools S1). */
enum class CameraSide(val wire: String) {
    BACK("back"),
    FRONT("front");

    companion object {
        fun fromWire(name: String): CameraSide? = entries.firstOrNull { it.wire == name }
    }
}

sealed interface CaptureResult {
    class Taken(val jpeg: ByteArray) : CaptureResult
    data object PermissionDenied : CaptureResult

    /** [error] is one of [DeviceToolErrors]. */
    data class Failed(val error: String, val detail: String? = null) : CaptureResult
}

fun interface PhotoTaker {
    suspend fun take(camera: CameraSide): CaptureResult
}

fun interface ScreenshotTaker {
    /** [confirmed]: the person was just asked, so the question may still be on the screen. Never on a computer, which asks later. */
    suspend fun take(confirmed: Boolean): CaptureResult
}

/** Something the person must allow on the phone before it happens. */
sealed interface DeviceConfirmationRequest {
    val expiresAt: Instant?

    /** Another operator who asked for it (operator-sharing S8); null for the owner's own. */
    val requestedBy: Requester?

    /** The agent asking (per-agent-device-tools S14). */
    val agent: CallAgent?
}

/** One confirmation for the whole batch (S8): who gets the text, who was refused, and until when it can be answered. */
data class SmsConfirmationRequest(
    val recipients: List<String>,
    val refused: List<String>,
    val text: String,
    override val expiresAt: Instant?,
    override val requestedBy: Requester? = null,
    override val agent: CallAgent? = null,
) : DeviceConfirmationRequest

/** A photo with [camera], or a screenshot when it is null (capture-tools S4). */
data class CaptureConfirmationRequest(
    val camera: CameraSide?,
    override val expiresAt: Instant?,
    override val requestedBy: Requester? = null,
    override val agent: CallAgent? = null,
) : DeviceConfirmationRequest

/** An agent wants to listen to the SMS of [number] for [hours] (listen-sms S10). */
data class ListenSmsConfirmationRequest(
    val number: String,
    val name: String?,
    val purpose: String,
    val hours: Int,
    override val expiresAt: Instant?,
    override val requestedBy: Requester? = null,
    override val agent: CallAgent? = null,
) : DeviceConfirmationRequest

/** An agent wants to run [command] in [folder] of this computer (desktop-tools S4). */
data class CommandConfirmationRequest(
    val command: String,
    val folder: String,
    override val expiresAt: Instant?,
    override val requestedBy: Requester? = null,
    override val agent: CallAgent? = null,
) : DeviceConfirmationRequest

/** An agent wants [jpeg], which was just taken of the screen of this computer. It stays here until the person lets it go. */
class ScreenConfirmationRequest(
    val jpeg: ByteArray,
    override val expiresAt: Instant?,
    override val requestedBy: Requester? = null,
    override val agent: CallAgent? = null,
) : DeviceConfirmationRequest

/** [folder] is one that [CommandRunner.folder] gave. */
data class CommandRequest(val command: String, val folder: String, val timeout: Duration)

sealed interface CommandResult {
    /** [exitCode] is null when it was cut at its time; [truncated] when the middle of [output] is missing. */
    data class Ended(val exitCode: Int?, val output: String, val timedOut: Boolean, val truncated: Boolean) : CommandResult

    data class NotStarted(val detail: String) : CommandResult
}

/** The shell of this computer (desktop-tools S8). */
interface CommandRunner {
    /** Its system: for the agent to know where it ran. */
    val os: String

    /** The whole path of the folder [asked] for, or of the home one; null when there is none. */
    fun folder(asked: String?): String?

    /** Cancelled, it ends the command and what the command started before returning. */
    suspend fun run(request: CommandRequest): CommandResult
}

enum class Confirmation { APPROVED, REJECTED }

/** How a confirmation ended: answered by the user, or not answered before the call expired. */
internal enum class ConfirmationOutcome { APPROVED, REJECTED, TIMED_OUT }

fun interface DeviceConfirmer {
    suspend fun confirm(request: DeviceConfirmationRequest): Confirmation
}
