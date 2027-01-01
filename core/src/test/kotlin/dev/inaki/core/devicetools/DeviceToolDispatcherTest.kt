package dev.inaki.core.devicetools

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DeviceToolDispatcherTest {
    private val now = Instant.parse("2026-12-10T10:00:00Z")
    private val dev = AgentKey("s1", "dev")

    /** The grant of [dev] on server `s1`; every other agent has nothing. */
    private var settings = AgentToolGrant(DeviceTool.entries.toSet())
    private val others = mutableMapOf<AgentKey, AgentToolGrant>()

    private var notifyResult = NotifyResult.SHOWN
    private val shown = mutableListOf<Pair<String, String>>()
    private var location: LocationResult =
        LocationResult.Found(40.4, -3.7, 12.5, Instant.parse("2026-12-10T09:59:50Z"))
    private var locationCalls = 0
    private var contacts = mutableMapOf<String, ContactMatch>()
    private val contactChecks = mutableListOf<String>()
    private var sendResults = mutableMapOf<String, SmsSendResult>()
    private val sent = mutableListOf<Pair<String, String>>()
    private var confirmation = Confirmation.APPROVED
    private val confirmations = mutableListOf<SmsConfirmationRequest>()
    private var confirmGate: CompletableDeferred<Unit>? = null
    private var directory: ContactSearchResult = ContactSearchResult.Found(emptyList())
    private var capture: CaptureResult = CaptureResult.Taken(byteArrayOf(1, 2))
    private val photos = mutableListOf<CameraSide>()
    private val screenshots = mutableListOf<Boolean>()
    private val captureConfirmations = mutableListOf<CaptureConfirmationRequest>()
    private val searches = mutableListOf<Pair<String, Int>>()
    private val listenConfirmations = mutableListOf<ListenSmsConfirmationRequest>()
    private val smsSessions = FakeSmsSessions()
    private val smsStore = FakeSmsStore()
    private var smsReceivable = true
    private var background = true
    private val listening = SmsListening(smsStore, smsSessions, String::equals, granted = { true }, clock = { now })

    private val dispatcher = DeviceToolDispatcher(
        grant = { key -> if (key == dev) settings else others[key] ?: AgentToolGrant() },
        notifier = DeviceNotifier { title, text -> shown += title to text; notifyResult },
        locator = DeviceLocator { locationCalls++; location },
        contacts = ContactsLookup { number -> contactChecks += number; contacts[number] ?: ContactMatch.NOT_IN_CONTACTS },
        directory = ContactsDirectory { query, limit -> searches += query to limit; directory },
        smsSender = SmsSender { number, text -> sent += number to text; sendResults[number] ?: SmsSendResult.SENT },
        smsParts = SmsPartCounter { text -> (text.length + 152) / 153 },
        photos = PhotoTaker { camera -> photos += camera; capture },
        screenshots = ScreenshotTaker { confirmed -> screenshots += confirmed; capture },
        listening = listening,
        contactNames = ContactNames { if (it == "600") "Isabelle" else null },
        smsReceivable = { smsReceivable },
        background = { background },
        confirmer = DeviceConfirmer { request ->
            when (request) {
                is SmsConfirmationRequest -> confirmations += request
                is CaptureConfirmationRequest -> captureConfirmations += request
                is ListenSmsConfirmationRequest -> listenConfirmations += request
                is CommandConfirmationRequest, is ScreenConfirmationRequest -> error("only a computer asks for it")
            }
            confirmGate?.await()
            confirmation
        },
        clock = { now },
    )

    private fun call(
        tool: String,
        args: JsonObject = JsonObject(emptyMap()),
        expires: Instant? = now.plusSeconds(120),
        agent: CallAgent? = CallAgent("dev", "Dev"),
        requestedBy: Requester? = null,
    ) = DeviceToolCall("c1", tool, args, expires, requestedBy, agent)

    private fun sms(vararg to: String, text: String = "hello") = call(
        "send_sms",
        buildJsonObject { put("to", JsonArray(to.map { JsonPrimitive(it) })); put("text", text) },
    )

    private fun notify(title: String = "Hi", text: String = "there") =
        call("notify", buildJsonObject { put("title", title); put("text", text) })

    private fun findContact(query: String) = call("find_contact", buildJsonObject { put("query", query) })

    private fun DeviceToolOutcome.error() = assertIs<DeviceToolOutcome.Error>(this).error
    private fun DeviceToolOutcome.result() = assertIs<DeviceToolOutcome.Ok>(this).result
    private fun JsonObject.statuses() =
        this["results"]!!.jsonArray.map { it.jsonObject["to"]!!.jsonPrimitive.content to it.jsonObject["status"]!!.jsonPrimitive.content }

    // --- routing and switches (S5, S6) ------------------------------------------------------

    @Test
    fun `an unknown tool is invalid_args`() = runTest {
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle("s1", call("format_disk")).error())
    }

    @Test
    fun `a disabled tool answers tool_disabled and does nothing`() = runTest {
        settings = AgentToolGrant()

        assertEquals(DeviceToolErrors.TOOL_DISABLED, dispatcher.handle("s1", notify()).error())
        assertEquals(DeviceToolErrors.TOOL_DISABLED, dispatcher.handle("s1", call("get_location")).error())
        assertEquals(DeviceToolErrors.TOOL_DISABLED, dispatcher.handle("s1", sms("600")).error())
        assertEquals(DeviceToolErrors.TOOL_DISABLED, dispatcher.handle("s1", findContact("isabelle")).error())

        assertEquals(emptyList(), shown)
        assertEquals(0, locationCalls)
        assertEquals(emptyList(), sent)
        assertEquals(emptyList(), confirmations)
        assertEquals(emptyList(), searches)
    }

    @Test
    fun `switches are re-read on every call`() = runTest {
        assertIs<DeviceToolOutcome.Ok>(dispatcher.handle("s1", notify()))

        settings = settings.with(DeviceTool.NOTIFY, false)

        assertEquals(DeviceToolErrors.TOOL_DISABLED, dispatcher.handle("s1", notify()).error())
    }

    @Test
    fun `a text over three SMS is refused before asking and sends nothing`() = runTest {
        contacts["600"] = ContactMatch.IN_CONTACTS

        assertEquals(DeviceToolErrors.TEXT_TOO_LONG, dispatcher.handle("s1", sms("600", text = "a".repeat(460))).error())

        assertEquals(emptyList(), confirmations)
        assertEquals(emptyList(), sent)
    }

    @Test
    fun `a text of three SMS goes out exactly as written`() = runTest {
        contacts["600"] = ContactMatch.IN_CONTACTS
        val text = "á😀" + "a".repeat(450)

        dispatcher.handle("s1", sms("600", text = text)).result()

        assertEquals(listOf("600" to text), sent)
    }

    // --- per agent (per-agent-device-tools S9) ---------------------------------------------------

    @Test
    fun `a call with no agent is refused and does nothing`() = runTest {
        assertEquals(DeviceToolErrors.TOOL_DISABLED, dispatcher.handle("s1", notify().copy(agent = null)).error())
        assertEquals(emptyList(), shown)
    }

    @Test
    fun `a tool granted to another agent, or on another server, is refused`() = runTest {
        settings = AgentToolGrant()
        others[AgentKey("s1", "ops")] = AgentToolGrant(DeviceTool.entries.toSet())
        others[AgentKey("s2", "dev")] = AgentToolGrant(DeviceTool.entries.toSet())

        assertEquals(DeviceToolErrors.TOOL_DISABLED, dispatcher.handle("s1", notify()).error())
        assertIs<DeviceToolOutcome.Ok>(dispatcher.handle("s1", notify().copy(agent = CallAgent("ops", "Ops"))))
        assertIs<DeviceToolOutcome.Ok>(dispatcher.handle("s2", notify()))
        assertEquals(2, shown.size)
    }

    @Test
    fun `an operator's call is refused while that agent does not share`() = runTest {
        val asked = notify().copy(requestedBy = Requester("luis", "Luis"))

        assertEquals(DeviceToolErrors.TOOL_DISABLED, dispatcher.handle("s1", asked).error())
        assertEquals(emptyList(), shown)

        settings = settings.copy(sharedWithOperators = true)

        assertIs<DeviceToolOutcome.Ok>(dispatcher.handle("s1", asked))
    }

    @Test
    fun `the owner's own call does not need sharing`() = runTest {
        assertIs<DeviceToolOutcome.Ok>(dispatcher.handle("s1", notify()))
    }

    @Test
    fun `each agent's SMS flags apply to its own calls`() = runTest {
        settings = settings.copy(smsSilent = false, smsContactsOnly = false)
        others[AgentKey("s1", "ops")] = AgentToolGrant(setOf(DeviceTool.SEND_SMS), smsSilent = true, smsContactsOnly = false)

        dispatcher.handle("s1", sms("600").copy(agent = CallAgent("ops", "Ops")))
        assertEquals(emptyList(), confirmations)

        dispatcher.handle("s1", sms("600"))
        assertEquals(1, confirmations.size)
        assertEquals(CallAgent("dev", "Dev"), confirmations.single().agent)
    }

    // --- notify -------------------------------------------------------------------------------

    @Test
    fun `notify shows the notification and answers shown true`() = runTest {
        val outcome = dispatcher.handle("s1", notify("Title", "Body"))

        assertEquals(listOf("Title" to "Body"), shown)
        assertEquals(JsonPrimitive(true), outcome.result()["shown"])
    }

    @Test
    fun `notify without title or text is invalid_args`() = runTest {
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle("s1", call("notify")).error())
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle("s1", notify(title = " ")).error())
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle("s1", call("notify", buildJsonObject { put("title", 3); put("text", "x") })).error())
        assertEquals(emptyList(), shown)
    }

    @Test
    fun `notify without the Android permission is permission_denied`() = runTest {
        notifyResult = NotifyResult.PERMISSION_DENIED

        assertEquals(DeviceToolErrors.PERMISSION_DENIED, dispatcher.handle("s1", notify()).error())
    }

    // --- get_location -------------------------------------------------------------------------

    @Test
    fun `get_location answers lat lon accuracy and time`() = runTest {
        val result = dispatcher.handle("s1", call("get_location")).result()

        assertEquals(40.4, result["lat"]!!.jsonPrimitive.content.toDouble())
        assertEquals(-3.7, result["lon"]!!.jsonPrimitive.content.toDouble())
        assertEquals(12.5, result["accuracy_m"]!!.jsonPrimitive.content.toDouble())
        assertEquals("2026-12-10T09:59:50Z", result["time"]!!.jsonPrimitive.content)
    }

    @Test
    fun `get_location maps a missing permission and a missing fix`() = runTest {
        location = LocationResult.PermissionDenied
        assertEquals(DeviceToolErrors.PERMISSION_DENIED, dispatcher.handle("s1", call("get_location")).error())

        location = LocationResult.Unavailable
        assertEquals(DeviceToolErrors.LOCATION_UNAVAILABLE, dispatcher.handle("s1", call("get_location")).error())
    }

    // --- find_contact (find-contact S1) --------------------------------------------------------

    private fun JsonObject.contacts() = this["contacts"]!!.jsonArray.map { row ->
        row.jsonObject["name"]!!.jsonPrimitive.content to row.jsonObject["numbers"]!!.jsonArray.map { it.jsonPrimitive.content }
    }

    @Test
    fun `find_contact answers the matching contacts with their numbers`() = runTest {
        directory = ContactSearchResult.Found(
            listOf(FoundContact("Isabelle Martin", listOf("+34600111222", "611333444")), FoundContact("Isabelle Roux", listOf("+33612345678"))),
        )

        val result = dispatcher.handle("s1", findContact("  isabelle ")).result()

        assertEquals(
            listOf("Isabelle Martin" to listOf("+34600111222", "611333444"), "Isabelle Roux" to listOf("+33612345678")),
            result.contacts(),
        )
        assertEquals(listOf("isabelle" to 10), searches)
    }

    @Test
    fun `find_contact with no match answers an empty list`() = runTest {
        assertEquals(emptyList(), dispatcher.handle("s1", findContact("nobody")).result().contacts())
    }

    @Test
    fun `find_contact drops contacts without numbers, repeated numbers and anything past ten`() = runTest {
        directory = ContactSearchResult.Found(
            listOf(FoundContact("No phone", emptyList()), FoundContact("Twice", listOf("600", "600", "611"))) +
                (1..12).map { FoundContact("C$it", listOf("$it")) },
        )

        val contacts = dispatcher.handle("s1", findContact("c")).result().contacts()

        assertEquals(10, contacts.size)
        assertEquals("Twice" to listOf("600", "611"), contacts.first())
        assertEquals("C9", contacts.last().first)
    }

    @Test
    fun `find_contact without a query is invalid_args`() = runTest {
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle("s1", call("find_contact")).error())
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle("s1", findContact(" ")).error())
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle("s1", call("find_contact", buildJsonObject { put("query", 3) })).error())
        assertEquals(emptyList(), searches)
    }

    @Test
    fun `find_contact without the contacts permission is permission_denied`() = runTest {
        directory = ContactSearchResult.PermissionDenied

        assertEquals(DeviceToolErrors.PERMISSION_DENIED, dispatcher.handle("s1", findContact("isabelle")).error())
    }

    // --- send_sms (S8) ------------------------------------------------------------------------

    @Test
    fun `invalid sms arguments are invalid_args before any lookup or confirmation`() = runTest {
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle("s1", sms()).error())
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle("s1", sms("600", text = " ")).error())
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle("s1", sms(*Array(21) { "600$it" })).error())

        assertEquals(emptyList(), contactChecks)
        assertEquals(emptyList(), confirmations)
        assertEquals(emptyList(), sent)
    }

    @Test
    fun `silent mode sends to everybody without asking`() = runTest {
        settings = settings.copy(smsSilent = true, smsContactsOnly = false)
        sendResults["611"] = SmsSendResult.FAILED

        val outcome = dispatcher.handle("s1", sms("600", "611", text = "hola"))

        assertEquals(emptyList(), confirmations)
        assertEquals(listOf("600" to "hola", "611" to "hola"), sent)
        assertEquals(listOf("600" to "sent", "611" to "failed"), outcome.result().statuses())
    }

    @Test
    fun `contacts only refuses unknown numbers and sends to the rest`() = runTest {
        settings = settings.copy(smsSilent = true, smsContactsOnly = true)
        contacts["611"] = ContactMatch.IN_CONTACTS

        val outcome = dispatcher.handle("s1", sms("600", "611"))

        assertEquals(listOf("611" to "hello"), sent)
        assertEquals(listOf("600" to "not_in_contacts", "611" to "sent"), outcome.result().statuses())
    }

    @Test
    fun `nobody left after contacts only answers without sending or asking`() = runTest {
        settings = settings.copy(smsSilent = false, smsContactsOnly = true)

        val outcome = dispatcher.handle("s1", sms("600", "611"))

        assertEquals(emptyList(), confirmations)
        assertEquals(emptyList(), sent)
        assertEquals(listOf("600" to "not_in_contacts", "611" to "not_in_contacts"), outcome.result().statuses())
    }

    @Test
    fun `contacts only without the contacts permission is permission_denied and sends nothing`() = runTest {
        contacts["600"] = ContactMatch.PERMISSION_DENIED

        assertEquals(DeviceToolErrors.PERMISSION_DENIED, dispatcher.handle("s1", sms("600")).error())
        assertEquals(emptyList(), sent)
    }

    @Test
    fun `contacts are not consulted when contacts only is off`() = runTest {
        settings = settings.copy(smsSilent = true, smsContactsOnly = false)

        dispatcher.handle("s1", sms("600"))

        assertEquals(emptyList(), contactChecks)
    }

    @Test
    fun `the confirmation says which operator asked for the sms`() = runTest {
        settings = settings.copy(smsSilent = false, smsContactsOnly = false, sharedWithOperators = true)

        dispatcher.handle("s1", sms("611").copy(requestedBy = Requester("marta", "Marta")))
        dispatcher.handle("s1", sms("611"))

        assertEquals(listOf(Requester("marta", "Marta"), null), confirmations.map { it.requestedBy })
    }

    @Test
    fun `not silent asks once for the whole batch listing who gets it and who is refused`() = runTest {
        settings = settings.copy(smsSilent = false, smsContactsOnly = true)
        contacts["611"] = ContactMatch.IN_CONTACTS
        contacts["622"] = ContactMatch.IN_CONTACTS

        val outcome = dispatcher.handle("s1", sms("600", "611", "622", text = "see you"))

        assertEquals(
            listOf(SmsConfirmationRequest(listOf("611", "622"), listOf("600"), "see you", now.plusSeconds(120), agent = CallAgent("dev", "Dev"))),
            confirmations,
        )
        assertEquals(listOf("611", "622"), sent.map { it.first })
        assertEquals(listOf("600" to "not_in_contacts", "611" to "sent", "622" to "sent"), outcome.result().statuses())
    }

    @Test
    fun `a rejected confirmation is rejected_by_user and nothing is sent`() = runTest {
        settings = settings.copy(smsSilent = false, smsContactsOnly = false)
        confirmation = Confirmation.REJECTED

        assertEquals(DeviceToolErrors.REJECTED_BY_USER, dispatcher.handle("s1", sms("600")).error())
        assertEquals(emptyList(), sent)
    }

    @Test
    fun `no answer before expira is confirmation_timeout, not a rejection`() = runTest {
        settings = settings.copy(smsSilent = false, smsContactsOnly = false)
        confirmGate = CompletableDeferred()

        val outcome = dispatcher.handle("s1", sms("600").copy(expiresAt = now.plusSeconds(30)))

        assertEquals(DeviceToolErrors.CONFIRMATION_TIMEOUT, outcome.error())
        assertTrue("did not reject" in (outcome as DeviceToolOutcome.Error).detail.orEmpty())
        assertEquals(30_000L, currentTime)
        assertEquals(emptyList(), sent)
    }

    @Test
    fun `an already expired call is confirmation_timeout without asking`() = runTest {
        settings = settings.copy(smsSilent = false, smsContactsOnly = false)

        val outcome = dispatcher.handle("s1", sms("600").copy(expiresAt = now.minusSeconds(1)))

        assertEquals(DeviceToolErrors.CONFIRMATION_TIMEOUT, outcome.error())
        assertEquals(emptyList(), confirmations)
    }

    @Test
    fun `a missing send permission is permission_denied`() = runTest {
        settings = settings.copy(smsSilent = true, smsContactsOnly = false)
        sendResults["600"] = SmsSendResult.PERMISSION_DENIED

        assertEquals(DeviceToolErrors.PERMISSION_DENIED, dispatcher.handle("s1", sms("600")).error())
    }

    @Test
    fun `a permission loss after some texts went out reports the sent ones and fails the rest`() = runTest {
        settings = settings.copy(smsSilent = true, smsContactsOnly = true)
        contacts["611"] = ContactMatch.IN_CONTACTS
        contacts["622"] = ContactMatch.IN_CONTACTS
        contacts["633"] = ContactMatch.IN_CONTACTS
        sendResults["622"] = SmsSendResult.PERMISSION_DENIED

        val outcome = dispatcher.handle("s1", sms("600", "611", "622", "633"))

        assertEquals(listOf("611", "622"), sent.map { it.first })
        assertEquals(
            listOf("600" to "not_in_contacts", "611" to "sent", "622" to "failed", "633" to "failed"),
            outcome.result().statuses(),
        )
    }

    // --- captures (capture-tools S1, S2, S4) ------------------------------------------------

    private fun photo(camera: String? = null) = call("take_photo", buildJsonObject { camera?.let { put("camera", it) } })

    @Test
    fun `a photo uses the rear camera unless the call says front`() = runTest {
        settings = settings.copy(photoSilent = true)

        val outcome = dispatcher.handle("s1", photo())
        dispatcher.handle("s1", photo("front"))
        dispatcher.handle("s1", photo("back"))

        assertTrue(byteArrayOf(1, 2).contentEquals(assertIs<DeviceToolOutcome.Image>(outcome).jpeg))
        assertEquals(listOf(CameraSide.BACK, CameraSide.FRONT, CameraSide.BACK), photos)
        assertEquals(emptyList(), captureConfirmations)
    }

    @Test
    fun `an argument that is null was not given`() = runTest {
        settings = settings.copy(photoSilent = true)

        dispatcher.handle("s1", call("take_photo", buildJsonObject { put("camera", JsonNull) }))

        assertEquals(listOf(CameraSide.BACK), photos)
    }

    @Test
    fun `an unknown camera is invalid_args and nothing is asked or taken`() = runTest {
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle("s1", photo("side")).error())
        assertEquals(emptyList(), captureConfirmations)
        assertEquals(emptyList(), photos)
    }

    @Test
    fun `captures ask by default, each with its own silent flag`() = runTest {
        dispatcher.handle("s1", photo("front"))
        dispatcher.handle("s1", call("take_screenshot"))
        settings = settings.copy(photoSilent = true)
        dispatcher.handle("s1", photo())
        dispatcher.handle("s1", call("take_screenshot"))
        settings = settings.copy(screenshotSilent = true)
        dispatcher.handle("s1", call("take_screenshot"))

        assertEquals(listOf(CameraSide.FRONT, null, null), captureConfirmations.map { it.camera })
        assertEquals(CallAgent("dev", "Dev"), captureConfirmations.first().agent)
        // The adapter clears the confirmation off the screen only when there was one.
        assertEquals(listOf(true, true, false), screenshots)
    }

    @Test
    fun `a rejected capture takes nothing`() = runTest {
        confirmation = Confirmation.REJECTED

        assertEquals(DeviceToolErrors.REJECTED_BY_USER, dispatcher.handle("s1", photo()).error())
        assertEquals(DeviceToolErrors.REJECTED_BY_USER, dispatcher.handle("s1", call("take_screenshot")).error())
        assertEquals(emptyList(), photos)
        assertEquals(emptyList(), screenshots)
    }

    @Test
    fun `a capture stops waiting for the answer early enough to take and upload it`() = runTest {
        confirmGate = CompletableDeferred()

        val outcome = dispatcher.handle("s1", photo())

        assertEquals(DeviceToolErrors.CONFIRMATION_TIMEOUT, outcome.error())
        assertEquals(90_000L, currentTime)
        assertEquals(now.plusSeconds(90), captureConfirmations.single().expiresAt)
        assertEquals(emptyList(), photos)
    }

    @Test
    fun `a capture that fails answers its own error`() = runTest {
        settings = settings.copy(photoSilent = true, screenshotSilent = true)

        capture = CaptureResult.PermissionDenied
        assertEquals(DeviceToolErrors.PERMISSION_DENIED, dispatcher.handle("s1", photo()).error())
        capture = CaptureResult.Failed(DeviceToolErrors.ACCESSIBILITY_DISABLED, "turn it on")
        assertEquals(
            DeviceToolOutcome.Error(DeviceToolErrors.ACCESSIBILITY_DISABLED, "turn it on"),
            dispatcher.handle("s1", call("take_screenshot")),
        )
    }

    @Test
    fun `a capture that is off is refused before asking`() = runTest {
        settings = AgentToolGrant(setOf(DeviceTool.TAKE_PHOTO))

        assertEquals(DeviceToolErrors.TOOL_DISABLED, dispatcher.handle("s1", call("take_screenshot")).error())
        assertEquals(emptyList(), captureConfirmations)
    }

    // --- listen_sms (listen-sms S5, S10) -----------------------------------------------------------

    private fun listen(action: String, number: String? = "600", purpose: String? = "dinner", hours: Int? = null) = call(
        "listen_sms",
        buildJsonObject {
            put("action", action)
            number?.let { put("number", it) }
            purpose?.let { put("purpose", it) }
            hours?.let { put("hours", it) }
        },
    )

    private fun known() { contacts["600"] = ContactMatch.IN_CONTACTS }

    @Test
    fun `listening asks first, naming who, why and for how long`() = runTest {
        known()
        val result = dispatcher.handle("s1", listen("start", hours = 48)).result()

        val asked = listenConfirmations.single()
        assertEquals(listOf("600", "Isabelle", "dinner", "48"), listOf(asked.number, asked.name, asked.purpose, asked.hours.toString()))
        assertEquals("true", result["listening"]!!.jsonPrimitive.content)
        assertEquals("2026-12-12T10:00:00Z", result["until"]!!.jsonPrimitive.content)
        assertEquals(null, result["warning"])
        assertEquals("Isabelle", smsStore.all().single().name)
    }

    @Test
    fun `without background mode the answer warns`() = runTest {
        known()
        background = false
        assertTrue("warning" in dispatcher.handle("s1", listen("start")).result())
    }

    @Test
    fun `a rejected or refused start subscribes nothing`() = runTest {
        assertEquals(DeviceToolErrors.NOT_IN_CONTACTS, dispatcher.handle("s1", listen("start")).error())
        known()
        smsReceivable = false
        assertEquals(DeviceToolErrors.PERMISSION_DENIED, dispatcher.handle("s1", listen("start")).error())
        smsReceivable = true
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle("s1", listen("start", purpose = null)).error())
        assertEquals(DeviceToolErrors.TOOL_DISABLED, dispatcher.handle("s1", listen("start").copy(requestedBy = Requester("u2", "Ana"))).error())
        assertEquals(emptyList(), listenConfirmations)
        confirmation = Confirmation.REJECTED
        assertEquals(DeviceToolErrors.REJECTED_BY_USER, dispatcher.handle("s1", listen("start")).error())
        confirmation = Confirmation.APPROVED
        smsSessions.fails = true
        assertEquals(DeviceToolErrors.SESSION_FAILED, dispatcher.handle("s1", listen("start")).error())
        assertEquals(emptyList(), smsStore.all())
    }

    @Test
    fun `a number another agent listens to is refused before asking`() = runTest {
        known()
        others[AgentKey("s1", "ops")] = AgentToolGrant(DeviceTool.entries.toSet())
        dispatcher.handle("s1", listen("start").copy(agent = CallAgent("ops", "Ops"))).result()
        listenConfirmations.clear()

        assertEquals(DeviceToolErrors.ALREADY_LISTENING, dispatcher.handle("s1", listen("start")).error())
        assertEquals(emptyList(), listenConfirmations)
    }

    @Test
    fun `list and stop only reach the agent's own subscriptions`() = runTest {
        known()
        others[AgentKey("s1", "ops")] = AgentToolGrant(DeviceTool.entries.toSet())
        dispatcher.handle("s1", listen("start")).result()
        val ops = CallAgent("ops", "Ops")

        fun DeviceToolOutcome.numbers() = result()["subscriptions"]!!.jsonArray.map { it.jsonObject["number"]!!.jsonPrimitive.content }
        assertEquals(listOf("600"), dispatcher.handle("s1", listen("list", null, null)).numbers())
        assertEquals(emptyList(), dispatcher.handle("s1", listen("list", null, null).copy(agent = ops)).numbers())
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle("s1", listen("stop").copy(agent = ops)).error())
        dispatcher.handle("s1", listen("stop")).result()
        assertEquals(emptyList(), dispatcher.handle("s1", listen("list", null, null)).numbers())
    }

    @Test
    fun `an answer goes without asking only with the switch on, for numbers listened to, asked by the owner`() = runTest {
        known()
        contacts["611"] = ContactMatch.IN_CONTACTS
        dispatcher.handle("s1", listen("start")).result()
        dispatcher.handle("s1", sms("600"))
        assertEquals(1, confirmations.size, "switch off")

        settings = settings.copy(smsAutoReply = true, sharedWithOperators = true)
        dispatcher.handle("s1", sms("600"))
        assertEquals(1, confirmations.size, "covered")
        dispatcher.handle("s1", sms("600", "611"))
        assertEquals(2, confirmations.size, "one number is not listened to")
        dispatcher.handle("s1", sms("600").copy(requestedBy = Requester("u2", "Ana")))
        assertEquals(3, confirmations.size, "another operator")
        settings = settings.with(DeviceTool.LISTEN_SMS, false)
        dispatcher.handle("s1", sms("600"))
        assertEquals(4, confirmations.size, "tool off")
    }

    @Test
    fun `a phone refuses a command, even one granted`() = runTest {
        val outcome = dispatcher.handle("s1", call("run_on_user_computer", buildJsonObject { put("command", "ls") }))

        assertEquals(DeviceToolErrors.TOOL_DISABLED, assertIs<DeviceToolOutcome.Error>(outcome).error)
    }
}
