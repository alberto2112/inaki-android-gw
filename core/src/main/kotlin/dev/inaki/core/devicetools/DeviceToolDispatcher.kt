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
    private val smsParts: SmsPartCounter,
    private val photos: PhotoTaker,
    private val screenshots: ScreenshotTaker,
    private val listening: SmsListening,
    private val contactNames: ContactNames,
    /** Whether Android lets the app receive SMS. */
    private val smsReceivable: () -> Boolean,
    /** Whether the agent can reach this phone with the app closed (background mode). */
    private val background: suspend () -> Boolean,
    private val confirmer: DeviceConfirmer,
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
            DeviceTool.SEND_SMS -> sendSms(call, AgentKey(serverId, agent.id), current)
            DeviceTool.LISTEN_SMS -> listenSms(call, AgentKey(serverId, agent.id), agent.name, current)
            DeviceTool.FIND_CONTACT -> findContact(call.args)
            DeviceTool.TAKE_PHOTO -> takePhoto(call, current)
            DeviceTool.TAKE_SCREENSHOT -> takeScreenshot(call, current)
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

    private suspend fun sendSms(call: DeviceToolCall, agent: AgentKey, settings: AgentToolGrant): DeviceToolOutcome {
        val request = when (val parsed = SmsPolicy.parse(call.args)) {
            is SmsParse.Invalid -> return invalid(parsed.detail)
            is SmsParse.Valid -> parsed.request
        }
        SmsPolicy.tooLong(request.text, smsParts.count(request.text))?.let {
            return DeviceToolOutcome.Error(DeviceToolErrors.TEXT_TOO_LONG, it)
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

        if (!settings.smsSilent && !answersAlone(call, agent, settings, split.allowed)) {
            val asked = SmsConfirmationRequest(split.allowed, split.refused, request.text, call.expiresAt, call.requestedBy, call.agent)
            refusal(confirm(asked), "Nothing was sent")?.let { return it }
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

    /** An automatic answer (listen-sms S5): the owner's own call, and only to numbers the agent listens to. */
    private suspend fun answersAlone(call: DeviceToolCall, agent: AgentKey, settings: AgentToolGrant, to: List<String>): Boolean =
        settings.smsAutoReply && settings.isEnabled(DeviceTool.LISTEN_SMS) && call.requestedBy == null && listening.covers(agent, to)

    /** listen-sms S10. Only the owner: what is received goes to a session of theirs. */
    private suspend fun listenSms(call: DeviceToolCall, agent: AgentKey, agentName: String, settings: AgentToolGrant): DeviceToolOutcome {
        if (call.requestedBy != null) return disabled("Only the owner of this phone can have its SMS listened to.")
        return when (val request = SmsListenRequest.parse(call.args)) {
            is SmsListenRequest.Invalid -> invalid(request.detail)
            is SmsListenRequest.Start -> startListening(call, agent, agentName, settings, request)
            is SmsListenRequest.Stop ->
                if (listening.stop(agent, request.number)) DeviceToolOutcome.Ok(buildJsonObject { put("listening", false) })
                else invalid("You are not listening to ${request.number}.")
            SmsListenRequest.List -> DeviceToolOutcome.Ok(
                buildJsonObject {
                    put("subscriptions", buildJsonArray {
                        listening.active(agent).forEach {
                            add(buildJsonObject {
                                put("number", it.number)
                                it.name?.let { name -> put("name", name) }
                                put("purpose", it.purpose)
                                put("until", it.until.toString())
                            })
                        }
                    })
                },
            )
        }
    }

    private suspend fun startListening(
        call: DeviceToolCall,
        agent: AgentKey,
        agentName: String,
        settings: AgentToolGrant,
        request: SmsListenRequest.Start,
    ): DeviceToolOutcome {
        if (!smsReceivable()) return denied()
        if (settings.smsContactsOnly) {
            when (contacts.check(request.number)) {
                ContactMatch.IN_CONTACTS -> Unit
                ContactMatch.NOT_IN_CONTACTS -> return DeviceToolOutcome.Error(
                    DeviceToolErrors.NOT_IN_CONTACTS,
                    "The user only allows numbers in their contacts, and ${request.number} is not one.",
                )
                ContactMatch.PERMISSION_DENIED -> return denied()
            }
        }
        if (listening.takenFrom(agent, request.number)) return alreadyListening()
        val name = contactNames.nameOf(request.number)
        val answerBy = call.expiresAt?.minus(AFTER_ANSWER)
        val asked = ListenSmsConfirmationRequest(request.number, name, request.purpose, request.hours, answerBy, agent = call.agent)
        refusal(confirm(asked), "Nothing is listened to")?.let { return it }
        return when (val started = listening.start(agent, agentName, request, name)) {
            SmsStart.AlreadyListening -> alreadyListening()
            SmsStart.NotAllowed -> disabled("The user turned listen_sms off for this agent.")
            SmsStart.SessionFailed -> DeviceToolOutcome.Error(
                DeviceToolErrors.SESSION_FAILED,
                "The phone could not open the session for these SMS. Nothing is listened to.",
            )
            is SmsStart.Listening -> {
                val canAnswer = background()
                DeviceToolOutcome.Ok(
                    buildJsonObject {
                        put("listening", true)
                        put("until", started.subscription.until.toString())
                        if (!canAnswer) {
                            put("warning", "Background mode is off on the phone: you can only answer while the Inaki app is open. Tell the user.")
                        }
                    },
                )
            }
        }
    }

    private fun alreadyListening() = DeviceToolOutcome.Error(
        DeviceToolErrors.ALREADY_LISTENING,
        "Another agent is listening to that number. The user can end that in the app.",
    )

    private suspend fun takePhoto(call: DeviceToolCall, settings: AgentToolGrant): DeviceToolOutcome {
        val camera = when (val raw = call.args["camera"]) {
            null -> CameraSide.BACK
            else -> (raw as? JsonPrimitive)?.takeIf { it.isString }?.content?.let(CameraSide::fromWire)
                ?: return invalid("`camera` must be `back` or `front`.")
        }
        if (!settings.photoSilent) confirmCapture(call, camera)?.let { return it }
        return photos.take(camera).outcome()
    }

    private suspend fun takeScreenshot(call: DeviceToolCall, settings: AgentToolGrant): DeviceToolOutcome {
        if (!settings.screenshotSilent) confirmCapture(call, camera = null)?.let { return it }
        return screenshots.take(confirmed = !settings.screenshotSilent).outcome()
    }

    /** Null when the person allows it. The answer must leave time to take the image and upload it. */
    private suspend fun confirmCapture(call: DeviceToolCall, camera: CameraSide?): DeviceToolOutcome.Error? {
        val answerBy = call.expiresAt?.minus(AFTER_ANSWER)
        return refusal(confirm(CaptureConfirmationRequest(camera, answerBy, call.requestedBy, call.agent)), "Nothing was captured")
    }

    private fun CaptureResult.outcome(): DeviceToolOutcome = when (this) {
        is CaptureResult.Taken -> DeviceToolOutcome.Image(jpeg)
        CaptureResult.PermissionDenied -> denied()
        is CaptureResult.Failed -> DeviceToolOutcome.Error(error, detail)
    }

    /** The error of a confirmation that was not given, or null when it was. [nothing] says what did not happen. */
    private fun refusal(answer: ConfirmationOutcome, nothing: String): DeviceToolOutcome.Error? = when (answer) {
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

    private fun invalid(detail: String) = DeviceToolOutcome.Error(DeviceToolErrors.INVALID_ARGS, detail)

    private fun disabled(detail: String) = DeviceToolOutcome.Error(DeviceToolErrors.TOOL_DISABLED, detail)

    private fun denied() = DeviceToolOutcome.Error(
        DeviceToolErrors.PERMISSION_DENIED,
        "The Android permission this tool needs is not granted on the phone. The user must grant it in the app settings.",
    )

    companion object {
        /** Most contacts one find_contact call answers (find-contact S1). */
        const val MAX_CONTACTS = 10

        /** Kept from the time to answer a confirmation, for what is done after it: an image to upload, a session to open. */
        private val AFTER_ANSWER: Duration = Duration.ofSeconds(30)
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
}
