package dev.inaki.core.devicetools

import dev.inaki.core.journal.JournalOutcome
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeviceToolJournalTest {
    private val at = Instant.parse("2026-12-10T10:00:00Z")

    private fun smsCall(vararg to: String, text: String = "Running late, start without me") = DeviceToolCall(
        "c1", "send_sms",
        buildJsonObject { put("to", JsonArray(to.map { JsonPrimitive(it) })); put("text", text) },
        null,
    )

    private fun smsResult(vararg rows: Pair<String, String>) = DeviceToolOutcome.Ok(
        buildJsonObject {
            put("results", buildJsonArray {
                rows.forEach { (to, status) -> add(buildJsonObject { put("to", to); put("status", status) }) }
            })
        },
    )

    private fun entry(call: DeviceToolCall, outcome: DeviceToolOutcome) =
        DeviceToolJournal.entry(call, outcome, serverName = "Home", at = at)

    @Test
    fun `the journal records which agent made the call, refusals included`() {
        val call = DeviceToolCall("c1", "notify", JsonObject(emptyMap()), null, agent = CallAgent("dev", "Dev"))

        val done = entry(call, DeviceToolOutcome.Ok(buildJsonObject { put("shown", true) }))
        val refused = entry(call, DeviceToolOutcome.Error(DeviceToolErrors.TOOL_DISABLED))
        val unknown = entry(call.copy(agent = null), DeviceToolOutcome.Error(DeviceToolErrors.TOOL_DISABLED))

        assertEquals("dev" to "Dev", done.agentId to done.agentName)
        assertEquals("dev" to "Dev", refused.agentId to refused.agentName)
        assertEquals(JournalOutcome.REFUSED, refused.outcome)
        assertTrue(refused.detail.lines().contains("Agent: Dev"), refused.detail)
        assertEquals(null to null, unknown.agentId to unknown.agentName)
        assertTrue(unknown.detail.lines().contains("Agent: unknown"), unknown.detail)
    }

    @Test
    fun `the journal says who asked for the call`() {
        val location = DeviceToolCall("c1", "get_location", JsonObject(emptyMap()), null)
        val ok = DeviceToolOutcome.Ok(buildJsonObject { put("lat", 1.0) })

        val byOther = entry(location.copy(requestedBy = Requester("marta", "Marta")), ok)
        val own = entry(location, ok)

        assertEquals("Location (by Marta)", byOther.summary)
        assertTrue(byOther.detail.startsWith("Requested by: Marta"))
        assertEquals("Location", own.summary)
        assertTrue(own.detail.startsWith("Requested by: you"))
    }

    @Test
    fun `an sms keeps the full text and every recipient with its status`() {
        val entry = entry(smsCall("Mamá", "+34600", "611"), smsResult("Mamá" to "sent", "+34600" to "not_in_contacts", "611" to "failed"))

        assertEquals(JournalOutcome.DONE, entry.outcome)
        assertEquals(at, entry.at)
        assertEquals("Home", entry.server)
        assertEquals("send_sms", entry.tool)
        assertEquals("To Mamá, +34600, 611", entry.summary)
        assertTrue("Running late, start without me" in entry.detail)
        assertTrue("Mamá: sent" in entry.detail)
        assertTrue("+34600: not_in_contacts" in entry.detail)
        assertTrue("611: failed" in entry.detail)
    }

    @Test
    fun `an sms where nobody was reached is refused or failed by what happened`() {
        assertEquals(JournalOutcome.REFUSED, entry(smsCall("600"), smsResult("600" to "not_in_contacts")).outcome)
        assertEquals(JournalOutcome.FAILED, entry(smsCall("600"), smsResult("600" to "failed")).outcome)
    }

    @Test
    fun `a rejected sms is refused and still keeps the text and recipients`() {
        val entry = entry(smsCall("600", "611"), DeviceToolOutcome.Error(DeviceToolErrors.REJECTED_BY_USER))

        assertEquals(JournalOutcome.REFUSED, entry.outcome)
        assertEquals("To 600, 611: rejected_by_user", entry.summary)
        assertTrue("Running late, start without me" in entry.detail)
        assertTrue("600" in entry.detail && "611" in entry.detail)
        assertTrue(DeviceToolErrors.REJECTED_BY_USER in entry.detail)
    }

    @Test
    fun `refusals by policy are REFUSED and device failures are FAILED`() {
        val call = DeviceToolCall("c", "get_location", JsonObject(emptyMap()), null)

        for (error in listOf(DeviceToolErrors.TOOL_DISABLED, DeviceToolErrors.INVALID_ARGS, DeviceToolErrors.PERMISSION_DENIED, DeviceToolErrors.REJECTED_BY_USER, DeviceToolErrors.CONFIRMATION_TIMEOUT)) {
            assertEquals(JournalOutcome.REFUSED, entry(call, DeviceToolOutcome.Error(error)).outcome, error)
        }
        assertEquals(JournalOutcome.FAILED, entry(call, DeviceToolOutcome.Error(DeviceToolErrors.LOCATION_UNAVAILABLE)).outcome)
    }

    @Test
    fun `an invalid sms with unreadable arguments is still logged`() {
        val call = DeviceToolCall("c", "send_sms", buildJsonObject { put("to", "oops") }, null)

        val entry = entry(call, DeviceToolOutcome.Error(DeviceToolErrors.INVALID_ARGS, "to must be a list"))

        assertEquals(JournalOutcome.REFUSED, entry.outcome)
        assertTrue("invalid_args" in entry.summary)
        assertTrue("to must be a list" in entry.detail)
    }

    @Test
    fun `notify and location are logged with the tool name`() {
        val notify = DeviceToolCall("c", "notify", buildJsonObject { put("title", "Hi"); put("text", "there") }, null)
        val ok = entry(notify, DeviceToolOutcome.Ok(buildJsonObject { put("shown", true) }))
        val location = entry(DeviceToolCall("c", "get_location", JsonObject(emptyMap()), null), DeviceToolOutcome.Ok(buildJsonObject { put("lat", 1) }))

        assertEquals(JournalOutcome.DONE, ok.outcome)
        assertEquals("notify", ok.tool)
        assertTrue("Hi" in ok.summary)
        assertTrue("there" in ok.detail)
        assertEquals(JournalOutcome.DONE, location.outcome)
        assertEquals("get_location", location.tool)
    }

    @Test
    fun `an unknown tool is logged raw as refused`() {
        val entry = entry(DeviceToolCall("c", "format_disk", JsonObject(emptyMap()), null), DeviceToolOutcome.Error(DeviceToolErrors.INVALID_ARGS))

        assertEquals("format_disk", entry.tool)
        assertEquals(JournalOutcome.REFUSED, entry.outcome)
    }

    @Test
    fun `find_contact is logged with the query and the result`() {
        val call = DeviceToolCall("c", "find_contact", buildJsonObject { put("query", "isabelle") }, null)
        val found = DeviceToolOutcome.Ok(buildJsonObject { put("contacts", buildJsonArray { }) })

        val ok = entry(call, found)
        assertEquals(JournalOutcome.DONE, ok.outcome)
        assertEquals("Contacts \"isabelle\"", ok.summary)
        assertEquals("Requested by: you\nAgent: unknown\nQuery: isabelle\nResult: {\"contacts\":[]}", ok.detail)

        val denied = entry(call, DeviceToolOutcome.Error(DeviceToolErrors.PERMISSION_DENIED))
        assertEquals(JournalOutcome.REFUSED, denied.outcome)
        assertEquals("Contacts \"isabelle\": permission_denied", denied.summary)
        assertEquals("Requested by: you\nAgent: unknown\nQuery: isabelle\nError: permission_denied", denied.detail)
    }

    @Test
    fun `a command is logged whole with its folder and its end, never with what it printed`() {
        val args = buildJsonObject { put("command", "cat ~/.netrc\nls"); put("working_dir", "/src") }
        val call = DeviceToolCall("c", "run_on_user_computer", args, null, agent = CallAgent("dev", "Dev"))
        fun ended(exit: Int?, cut: Boolean) = DeviceToolOutcome.Ok(
            buildJsonObject { put("exit_code", exit); put("output", "secret"); put("timed_out", cut); put("truncated", false) },
        )

        val done = entry(call, ended(1, cut = false))
        assertEquals(JournalOutcome.DONE to "Command \"cat ~/.netrc…\"", done.outcome to done.summary)
        assertEquals(
            "Requested by: you\nAgent: Dev\nCommand: cat ~/.netrc\nls\nFolder: /src\nExit code: 1\nOutput: 6 characters",
            done.detail,
        )
        assertTrue(entry(call, ended(null, cut = true)).detail.endsWith("Ended at its time limit\nOutput: 6 characters"))
        // The one that was approved, not the link that was asked for.
        val placed = DeviceToolJournal.entry(call, ended(0, cut = false), "Home", at, folder = "/private/src")
        assertTrue("\nFolder: /private/src\n" in placed.detail, placed.detail)

        val rejected = entry(call, DeviceToolOutcome.Error(DeviceToolErrors.REJECTED_BY_USER))
        assertEquals(JournalOutcome.REFUSED, rejected.outcome)
        assertTrue("Command: cat ~/.netrc\nls" in rejected.detail)
    }

    @Test
    fun `a capture says which camera and how big the image is, never the image`() {
        val photo = DeviceToolCall("c1", "take_photo", buildJsonObject { put("camera", "front") }, null)
        val screenshot = DeviceToolCall("c2", "take_screenshot", JsonObject(emptyMap()), null)

        val done = entry(photo, DeviceToolOutcome.Image(ByteArray(2048)))
        val failed = entry(screenshot, DeviceToolOutcome.Error(DeviceToolErrors.SCREENSHOT_FAILED))

        assertEquals(JournalOutcome.DONE to "Photo (front camera)", done.outcome to done.summary)
        assertTrue(done.detail.lines().contains("Result: image, 2 KB"), done.detail)
        assertEquals(JournalOutcome.FAILED to "Screenshot: screenshot_failed", failed.outcome to failed.summary)
    }
}
