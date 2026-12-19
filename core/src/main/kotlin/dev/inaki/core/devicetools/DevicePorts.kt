package dev.inaki.core.devicetools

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

/** One confirmation for the whole batch (S8): who gets the text, who was refused, and until when it can be answered. */
data class SmsConfirmationRequest(
    val recipients: List<String>,
    val refused: List<String>,
    val text: String,
    val expiresAt: Instant?,
    /** Another operator who asked for this SMS (operator-sharing S8); null for the owner's own. */
    val requestedBy: Requester? = null,
    /** The agent asking (per-agent-device-tools S14). */
    val agent: CallAgent? = null,
)

enum class SmsConfirmation { APPROVED, REJECTED }

/** How a confirmation ended: answered by the user, or not answered before the call expired. */
internal enum class SmsConfirmationOutcome { APPROVED, REJECTED, TIMED_OUT }

fun interface SmsConfirmer {
    suspend fun confirm(request: SmsConfirmationRequest): SmsConfirmation
}
