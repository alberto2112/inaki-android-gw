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
)

enum class SmsConfirmation { APPROVED, REJECTED }

fun interface SmsConfirmer {
    suspend fun confirm(request: SmsConfirmationRequest): SmsConfirmation
}
