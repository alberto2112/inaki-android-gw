package dev.inaki.core.devicetools

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Duration
import java.time.Instant

/**
 * Runs a [DeviceToolCall] on this device (S5). The calling agent's grant is read again on every
 * call (S6): the server's view of it is never trusted (per-agent-device-tools S9).
 */
class DeviceToolDispatcher(
    private val grant: suspend (AgentKey) -> AgentToolGrant,
    private val notifier: DeviceNotifier,
    private val locator: DeviceLocator,
    private val contacts: ContactsLookup,
    private val directory: ContactsDirectory,
    private val smsSender: SmsSender,
    private val smsConfirmer: SmsConfirmer,
    private val clock: () -> Instant,
) {
    /**
     * Runs [call] from server [serverId]. Refused with `tool_disabled` when the call names no
     * agent, when that agent was not granted the tool on that server, or when another user asks
     * and that agent does not share (per-agent-device-tools S9).
     */
    suspend fun handle(serverId: String, call: DeviceToolCall): DeviceToolOutcome {
        val tool = DeviceTool.fromWire(call.tool) ?: return invalid("Unknown tool `${call.tool}`.")
        val agent = call.agent ?: return disabled("The call does not say which agent asks for it.")
        val current = grant(AgentKey(serverId, agent.id))
        if (!current.isEnabled(tool)) return disabled("The user has not enabled this tool for this agent in the app.")
        if (call.requestedBy != null && !current.sharedWithOperators) {
            return disabled("The user does not share this agent's tools with operators.")
        }
        return when (tool) {
            DeviceTool.NOTIFY -> notify(call.args)
            DeviceTool.GET_LOCATION -> location()
            DeviceTool.SEND_SMS -> sendSms(call, current)
            DeviceTool.FIND_CONTACT -> findContact(call.args)
        }
    }

    /** find-contact S1: contacts with no number are useless to the agent; at most [MAX_CONTACTS]. */
    private suspend fun findContact(args: JsonObject): DeviceToolOutcome {
        val query = args.text("query")?.trim() ?: return invalid("`query` must be a non-empty string.")
        val found = when (val result = directory.search(query, MAX_CONTACTS)) {
            is ContactSearchResult.Found -> result.contacts
            ContactSearchResult.PermissionDenied -> return denied()
        }
        val contacts = found
            .map { it.copy(numbers = it.numbers.distinct()) }
            .filter { it.numbers.isNotEmpty() }
            .take(MAX_CONTACTS)
        return DeviceToolOutcome.Ok(
            buildJsonObject {
                put("contacts", buildJsonArray {
                    contacts.forEach { contact ->
                        add(buildJsonObject {
                            put("name", contact.name)
                            put("numbers", buildJsonArray { contact.numbers.forEach { add(it) } })
                        })
                    }
                })
            },
        )
    }

    private suspend fun notify(args: JsonObject): DeviceToolOutcome {
        val title = args.text("title")
        val text = args.text("text")
        if (title == null || text == null) return invalid("`title` and `text` must be non-empty strings.")
        return when (notifier.notify(title, text)) {
            NotifyResult.SHOWN -> DeviceToolOutcome.Ok(buildJsonObject { put("shown", true) })
            NotifyResult.PERMISSION_DENIED -> denied()
        }
    }

    private suspend fun location(): DeviceToolOutcome = when (val fix = locator.current()) {
        is LocationResult.Found -> DeviceToolOutcome.Ok(
            buildJsonObject {
                put("lat", fix.lat)
                put("lon", fix.lon)
                put("accuracy_m", fix.accuracyM)
                put("time", fix.time.toString())
            },
        )
        LocationResult.PermissionDenied -> denied()
        LocationResult.Unavailable -> DeviceToolOutcome.Error(DeviceToolErrors.LOCATION_UNAVAILABLE)
    }

    private suspend fun sendSms(call: DeviceToolCall, settings: AgentToolGrant): DeviceToolOutcome {
        val request = when (val parsed = SmsPolicy.parse(call.args)) {
            is SmsParse.Invalid -> return invalid(parsed.detail)
            is SmsParse.Valid -> parsed.request
        }
        val known = mutableSetOf<String>()
        if (settings.smsContactsOnly) {
            for (number in request.to) {
                when (contacts.check(number)) {
                    ContactMatch.IN_CONTACTS -> known += number
                    ContactMatch.NOT_IN_CONTACTS -> Unit
                    ContactMatch.PERMISSION_DENIED -> return denied()
                }
            }
        }
        val split = SmsPolicy.partition(request.to, settings.smsContactsOnly, known)
        if (split.allowed.isEmpty()) return DeviceToolOutcome.Ok(SmsPolicy.result(request.to, split.refused, emptyMap()))

        if (!settings.smsSilent) {
            val asked = SmsConfirmationRequest(split.allowed, split.refused, request.text, call.expiresAt, call.requestedBy, call.agent)
            when (confirm(asked)) {
                SmsConfirmationOutcome.APPROVED -> Unit
                SmsConfirmationOutcome.REJECTED -> return DeviceToolOutcome.Error(
                    DeviceToolErrors.REJECTED_BY_USER,
                    "The user saw the confirmation and rejected it. Nothing was sent.",
                )
                SmsConfirmationOutcome.TIMED_OUT -> return DeviceToolOutcome.Error(
                    DeviceToolErrors.CONFIRMATION_TIMEOUT,
                    "The user did not answer the confirmation in time. Nothing was sent; the user did not reject it.",
                )
            }
        }

        val sent = mutableMapOf<String, SmsStatus>()
        for (number in split.allowed) {
            sent[number] = when (smsSender.send(number, request.text)) {
                SmsSendResult.SENT -> SmsStatus.SENT
                SmsSendResult.FAILED -> SmsStatus.FAILED
                // Once something went out, report it: an error would make the agent retry and duplicate.
                SmsSendResult.PERMISSION_DENIED ->
                    if (SmsStatus.SENT in sent.values) break else return denied()
            }
        }
        return DeviceToolOutcome.Ok(SmsPolicy.result(request.to, split.refused, sent))
    }

    /** No answer before the call expires is a timeout, not a rejection. */
    private suspend fun confirm(request: SmsConfirmationRequest): SmsConfirmationOutcome {
        val expiresAt = request.expiresAt
        val answer = if (expiresAt == null) {
            smsConfirmer.confirm(request)
        } else {
            val remaining = Duration.between(clock(), expiresAt)
            if (remaining.isZero || remaining.isNegative) return SmsConfirmationOutcome.TIMED_OUT
            withTimeoutOrNull(remaining.toMillis()) { smsConfirmer.confirm(request) } ?: return SmsConfirmationOutcome.TIMED_OUT
        }
        return if (answer == SmsConfirmation.APPROVED) SmsConfirmationOutcome.APPROVED else SmsConfirmationOutcome.REJECTED
    }

    private fun invalid(detail: String) = DeviceToolOutcome.Error(DeviceToolErrors.INVALID_ARGS, detail)

    private fun disabled(detail: String) = DeviceToolOutcome.Error(DeviceToolErrors.TOOL_DISABLED, detail)

    private fun denied() = DeviceToolOutcome.Error(
        DeviceToolErrors.PERMISSION_DENIED,
        "The Android permission this tool needs is not granted on the phone. The user must grant it in the app settings.",
    )

    companion object {
        /** Most contacts one find_contact call answers (find-contact S1). */
        const val MAX_CONTACTS = 10
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
}
