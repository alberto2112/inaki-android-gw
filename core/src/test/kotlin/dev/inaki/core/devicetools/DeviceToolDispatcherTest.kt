package dev.inaki.core.devicetools

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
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
    private var settings = DeviceToolSettings(notify = true, getLocation = true, sendSms = true, findContact = true)

    private var notifyResult = NotifyResult.SHOWN
    private val shown = mutableListOf<Pair<String, String>>()
    private var location: LocationResult =
        LocationResult.Found(40.4, -3.7, 12.5, Instant.parse("2026-12-10T09:59:50Z"))
    private var locationCalls = 0
    private var contacts = mutableMapOf<String, ContactMatch>()
    private val contactChecks = mutableListOf<String>()
    private var sendResults = mutableMapOf<String, SmsSendResult>()
    private val sent = mutableListOf<Pair<String, String>>()
    private var confirmation = SmsConfirmation.APPROVED
    private val confirmations = mutableListOf<SmsConfirmationRequest>()
    private var confirmGate: CompletableDeferred<Unit>? = null
    private var directory: ContactSearchResult = ContactSearchResult.Found(emptyList())
    private val searches = mutableListOf<Pair<String, Int>>()

    private val dispatcher = DeviceToolDispatcher(
        settings = { settings },
        notifier = DeviceNotifier { title, text -> shown += title to text; notifyResult },
        locator = DeviceLocator { locationCalls++; location },
        contacts = ContactsLookup { number -> contactChecks += number; contacts[number] ?: ContactMatch.NOT_IN_CONTACTS },
        directory = ContactsDirectory { query, limit -> searches += query to limit; directory },
        smsSender = SmsSender { number, text -> sent += number to text; sendResults[number] ?: SmsSendResult.SENT },
        smsConfirmer = SmsConfirmer { request ->
            confirmations += request
            confirmGate?.await()
            confirmation
        },
        clock = { now },
    )

    private fun call(tool: String, args: JsonObject = JsonObject(emptyMap()), expires: Instant? = now.plusSeconds(120)) =
        DeviceToolCall("c1", tool, args, expires)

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
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle(call("format_disk")).error())
    }

    @Test
    fun `a disabled tool answers tool_disabled and does nothing`() = runTest {
        settings = DeviceToolSettings()

        assertEquals(DeviceToolErrors.TOOL_DISABLED, dispatcher.handle(notify()).error())
        assertEquals(DeviceToolErrors.TOOL_DISABLED, dispatcher.handle(call("get_location")).error())
        assertEquals(DeviceToolErrors.TOOL_DISABLED, dispatcher.handle(sms("600")).error())
        assertEquals(DeviceToolErrors.TOOL_DISABLED, dispatcher.handle(findContact("isabelle")).error())

        assertEquals(emptyList(), shown)
        assertEquals(0, locationCalls)
        assertEquals(emptyList(), sent)
        assertEquals(emptyList(), confirmations)
        assertEquals(emptyList(), searches)
    }

    @Test
    fun `switches are re-read on every call`() = runTest {
        assertIs<DeviceToolOutcome.Ok>(dispatcher.handle(notify()))

        settings = settings.copy(notify = false)

        assertEquals(DeviceToolErrors.TOOL_DISABLED, dispatcher.handle(notify()).error())
    }

    // --- notify -------------------------------------------------------------------------------

    @Test
    fun `notify shows the notification and answers shown true`() = runTest {
        val outcome = dispatcher.handle(notify("Title", "Body"))

        assertEquals(listOf("Title" to "Body"), shown)
        assertEquals(JsonPrimitive(true), outcome.result()["shown"])
    }

    @Test
    fun `notify without title or text is invalid_args`() = runTest {
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle(call("notify")).error())
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle(notify(title = " ")).error())
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle(call("notify", buildJsonObject { put("title", 3); put("text", "x") })).error())
        assertEquals(emptyList(), shown)
    }

    @Test
    fun `notify without the Android permission is permission_denied`() = runTest {
        notifyResult = NotifyResult.PERMISSION_DENIED

        assertEquals(DeviceToolErrors.PERMISSION_DENIED, dispatcher.handle(notify()).error())
    }

    // --- get_location -------------------------------------------------------------------------

    @Test
    fun `get_location answers lat lon accuracy and time`() = runTest {
        val result = dispatcher.handle(call("get_location")).result()

        assertEquals(40.4, result["lat"]!!.jsonPrimitive.content.toDouble())
        assertEquals(-3.7, result["lon"]!!.jsonPrimitive.content.toDouble())
        assertEquals(12.5, result["accuracy_m"]!!.jsonPrimitive.content.toDouble())
        assertEquals("2026-12-10T09:59:50Z", result["time"]!!.jsonPrimitive.content)
    }

    @Test
    fun `get_location maps a missing permission and a missing fix`() = runTest {
        location = LocationResult.PermissionDenied
        assertEquals(DeviceToolErrors.PERMISSION_DENIED, dispatcher.handle(call("get_location")).error())

        location = LocationResult.Unavailable
        assertEquals(DeviceToolErrors.LOCATION_UNAVAILABLE, dispatcher.handle(call("get_location")).error())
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

        val result = dispatcher.handle(findContact("  isabelle ")).result()

        assertEquals(
            listOf("Isabelle Martin" to listOf("+34600111222", "611333444"), "Isabelle Roux" to listOf("+33612345678")),
            result.contacts(),
        )
        assertEquals(listOf("isabelle" to 10), searches)
    }

    @Test
    fun `find_contact with no match answers an empty list`() = runTest {
        assertEquals(emptyList(), dispatcher.handle(findContact("nobody")).result().contacts())
    }

    @Test
    fun `find_contact drops contacts without numbers, repeated numbers and anything past ten`() = runTest {
        directory = ContactSearchResult.Found(
            listOf(FoundContact("No phone", emptyList()), FoundContact("Twice", listOf("600", "600", "611"))) +
                (1..12).map { FoundContact("C$it", listOf("$it")) },
        )

        val contacts = dispatcher.handle(findContact("c")).result().contacts()

        assertEquals(10, contacts.size)
        assertEquals("Twice" to listOf("600", "611"), contacts.first())
        assertEquals("C9", contacts.last().first)
    }

    @Test
    fun `find_contact without a query is invalid_args`() = runTest {
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle(call("find_contact")).error())
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle(findContact(" ")).error())
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle(call("find_contact", buildJsonObject { put("query", 3) })).error())
        assertEquals(emptyList(), searches)
    }

    @Test
    fun `find_contact without the contacts permission is permission_denied`() = runTest {
        directory = ContactSearchResult.PermissionDenied

        assertEquals(DeviceToolErrors.PERMISSION_DENIED, dispatcher.handle(findContact("isabelle")).error())
    }

    // --- send_sms (S8) ------------------------------------------------------------------------

    @Test
    fun `invalid sms arguments are invalid_args before any lookup or confirmation`() = runTest {
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle(sms()).error())
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle(sms("600", text = " ")).error())
        assertEquals(DeviceToolErrors.INVALID_ARGS, dispatcher.handle(sms(*Array(21) { "600$it" })).error())

        assertEquals(emptyList(), contactChecks)
        assertEquals(emptyList(), confirmations)
        assertEquals(emptyList(), sent)
    }

    @Test
    fun `silent mode sends to everybody without asking`() = runTest {
        settings = settings.copy(smsSilent = true, smsContactsOnly = false)
        sendResults["611"] = SmsSendResult.FAILED

        val outcome = dispatcher.handle(sms("600", "611", text = "hola"))

        assertEquals(emptyList(), confirmations)
        assertEquals(listOf("600" to "hola", "611" to "hola"), sent)
        assertEquals(listOf("600" to "sent", "611" to "failed"), outcome.result().statuses())
    }

    @Test
    fun `contacts only refuses unknown numbers and sends to the rest`() = runTest {
        settings = settings.copy(smsSilent = true, smsContactsOnly = true)
        contacts["611"] = ContactMatch.IN_CONTACTS

        val outcome = dispatcher.handle(sms("600", "611"))

        assertEquals(listOf("611" to "hello"), sent)
        assertEquals(listOf("600" to "not_in_contacts", "611" to "sent"), outcome.result().statuses())
    }

    @Test
    fun `nobody left after contacts only answers without sending or asking`() = runTest {
        settings = settings.copy(smsSilent = false, smsContactsOnly = true)

        val outcome = dispatcher.handle(sms("600", "611"))

        assertEquals(emptyList(), confirmations)
        assertEquals(emptyList(), sent)
        assertEquals(listOf("600" to "not_in_contacts", "611" to "not_in_contacts"), outcome.result().statuses())
    }

    @Test
    fun `contacts only without the contacts permission is permission_denied and sends nothing`() = runTest {
        contacts["600"] = ContactMatch.PERMISSION_DENIED

        assertEquals(DeviceToolErrors.PERMISSION_DENIED, dispatcher.handle(sms("600")).error())
        assertEquals(emptyList(), sent)
    }

    @Test
    fun `contacts are not consulted when contacts only is off`() = runTest {
        settings = settings.copy(smsSilent = true, smsContactsOnly = false)

        dispatcher.handle(sms("600"))

        assertEquals(emptyList(), contactChecks)
    }

    @Test
    fun `the confirmation says which operator asked for the sms`() = runTest {
        settings = settings.copy(smsSilent = false, smsContactsOnly = false)

        dispatcher.handle(sms("611").copy(requestedBy = Requester("marta", "Marta")))
        dispatcher.handle(sms("611"))

        assertEquals(listOf(Requester("marta", "Marta"), null), confirmations.map { it.requestedBy })
    }

    @Test
    fun `not silent asks once for the whole batch listing who gets it and who is refused`() = runTest {
        settings = settings.copy(smsSilent = false, smsContactsOnly = true)
        contacts["611"] = ContactMatch.IN_CONTACTS
        contacts["622"] = ContactMatch.IN_CONTACTS

        val outcome = dispatcher.handle(sms("600", "611", "622", text = "see you"))

        assertEquals(
            listOf(SmsConfirmationRequest(listOf("611", "622"), listOf("600"), "see you", now.plusSeconds(120))),
            confirmations,
        )
        assertEquals(listOf("611", "622"), sent.map { it.first })
        assertEquals(listOf("600" to "not_in_contacts", "611" to "sent", "622" to "sent"), outcome.result().statuses())
    }

    @Test
    fun `a rejected confirmation is rejected_by_user and nothing is sent`() = runTest {
        settings = settings.copy(smsSilent = false, smsContactsOnly = false)
        confirmation = SmsConfirmation.REJECTED

        assertEquals(DeviceToolErrors.REJECTED_BY_USER, dispatcher.handle(sms("600")).error())
        assertEquals(emptyList(), sent)
    }

    @Test
    fun `no answer before expira is confirmation_timeout, not a rejection`() = runTest {
        settings = settings.copy(smsSilent = false, smsContactsOnly = false)
        confirmGate = CompletableDeferred()

        val outcome = dispatcher.handle(sms("600").copy(expiresAt = now.plusSeconds(30)))

        assertEquals(DeviceToolErrors.CONFIRMATION_TIMEOUT, outcome.error())
        assertTrue("did not reject" in (outcome as DeviceToolOutcome.Error).detail.orEmpty())
        assertEquals(30_000L, currentTime)
        assertEquals(emptyList(), sent)
    }

    @Test
    fun `an already expired call is confirmation_timeout without asking`() = runTest {
        settings = settings.copy(smsSilent = false, smsContactsOnly = false)

        val outcome = dispatcher.handle(sms("600").copy(expiresAt = now.minusSeconds(1)))

        assertEquals(DeviceToolErrors.CONFIRMATION_TIMEOUT, outcome.error())
        assertEquals(emptyList(), confirmations)
    }

    @Test
    fun `a missing send permission is permission_denied`() = runTest {
        settings = settings.copy(smsSilent = true, smsContactsOnly = false)
        sendResults["600"] = SmsSendResult.PERMISSION_DENIED

        assertEquals(DeviceToolErrors.PERMISSION_DENIED, dispatcher.handle(sms("600")).error())
    }

    @Test
    fun `a permission loss after some texts went out reports the sent ones and fails the rest`() = runTest {
        settings = settings.copy(smsSilent = true, smsContactsOnly = true)
        contacts["611"] = ContactMatch.IN_CONTACTS
        contacts["622"] = ContactMatch.IN_CONTACTS
        contacts["633"] = ContactMatch.IN_CONTACTS
        sendResults["622"] = SmsSendResult.PERMISSION_DENIED

        val outcome = dispatcher.handle(sms("600", "611", "622", "633"))

        assertEquals(listOf("611", "622"), sent.map { it.first })
        assertEquals(
            listOf("600" to "not_in_contacts", "611" to "sent", "622" to "failed", "633" to "failed"),
            outcome.result().statuses(),
        )
    }
}
