package dev.inaki.core.devicetools

import dev.inaki.core.journal.JournalEntry
import dev.inaki.core.journal.JournalOutcome
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.time.Instant

/** Turns a handled call into the journal line (S10). Pure: the caller stores it. */
object DeviceToolJournal {
    private val REFUSALS = setOf(
        DeviceToolErrors.TOOL_DISABLED,
        DeviceToolErrors.INVALID_ARGS,
        DeviceToolErrors.TEXT_TOO_LONG,
        DeviceToolErrors.ALREADY_LISTENING,
        DeviceToolErrors.NOT_IN_CONTACTS,
        DeviceToolErrors.PERMISSION_DENIED,
        DeviceToolErrors.REJECTED_BY_USER,
        DeviceToolErrors.CONFIRMATION_TIMEOUT,
    )

    fun entry(call: DeviceToolCall, outcome: DeviceToolOutcome, serverName: String, at: Instant): JournalEntry {
        val sms = call.tool == DeviceTool.SEND_SMS.wire
        val recipients = if (sms) recipientsOf(call.args) else emptyList()
        val statuses = if (sms && outcome is DeviceToolOutcome.Ok) statusesOf(outcome.result) else emptyList()
        val subject = subject(call, if (statuses.isNotEmpty()) statuses.map { it.first } else recipients) +
            (call.requestedBy?.let { " (by ${it.name})" } ?: "")
        return JournalEntry(
            at = at,
            server = serverName,
            tool = call.tool,
            outcome = outcomeOf(outcome, statuses),
            summary = when (outcome) {
                is DeviceToolOutcome.Ok, is DeviceToolOutcome.Image -> subject
                is DeviceToolOutcome.Error -> "$subject: ${outcome.error}"
            },
            detail = detail(call, outcome, sms, recipients, statuses),
            agentId = call.agent?.id,
            agentName = call.agent?.name,
        )
    }

    private fun outcomeOf(outcome: DeviceToolOutcome, statuses: List<Pair<String, String>>): JournalOutcome = when (outcome) {
        is DeviceToolOutcome.Error -> if (outcome.error in REFUSALS) JournalOutcome.REFUSED else JournalOutcome.FAILED
        is DeviceToolOutcome.Image -> JournalOutcome.DONE
        is DeviceToolOutcome.Ok -> when {
            statuses.isEmpty() || statuses.any { it.second == SmsStatus.SENT.wire } -> JournalOutcome.DONE
            statuses.any { it.second == SmsStatus.FAILED.wire } -> JournalOutcome.FAILED
            else -> JournalOutcome.REFUSED
        }
    }

    private fun subject(call: DeviceToolCall, recipients: List<String>): String = when (call.tool) {
        DeviceTool.SEND_SMS.wire -> if (recipients.isEmpty()) "SMS" else "To ${recipients.joinToString(", ")}"
        DeviceTool.NOTIFY.wire -> "Notification \"${text(call.args, "title").orEmpty()}\""
        DeviceTool.GET_LOCATION.wire -> "Location"
        DeviceTool.FIND_CONTACT.wire -> "Contacts \"${text(call.args, "query").orEmpty()}\""
        DeviceTool.TAKE_PHOTO.wire -> "Photo (${text(call.args, "camera") ?: CameraSide.BACK.wire} camera)"
        DeviceTool.TAKE_SCREENSHOT.wire -> "Screenshot"
        DeviceTool.LISTEN_SMS.wire -> when (text(call.args, "action")) {
            "start" -> "Listen to SMS from ${text(call.args, "number").orEmpty()}"
            "stop" -> "Stop listening to SMS from ${text(call.args, "number").orEmpty()}"
            else -> "SMS subscriptions"
        }
        else -> call.tool
    }

    private fun detail(
        call: DeviceToolCall,
        outcome: DeviceToolOutcome,
        sms: Boolean,
        recipients: List<String>,
        statuses: List<Pair<String, String>>,
    ): String = buildList {
        add("Requested by: ${call.requestedBy?.name ?: "you"}")
        add("Agent: ${call.agent?.name ?: "unknown"}")
        when {
            sms -> {
                add("Text: ${text(call.args, "text").orEmpty()}")
                add("Recipients:")
                if (statuses.isNotEmpty()) statuses.forEach { (to, status) -> add("  $to: $status") }
                else recipients.forEach { add("  $it") }
            }
            call.tool == DeviceTool.NOTIFY.wire -> {
                add("Title: ${text(call.args, "title").orEmpty()}")
                add("Text: ${text(call.args, "text").orEmpty()}")
            }
            call.tool == DeviceTool.LISTEN_SMS.wire -> listOf("purpose" to "Purpose", "context" to "Context", "hours" to "Hours")
                .forEach { (key, label) -> text(call.args, key)?.let { add("$label: $it") } }
            call.tool == DeviceTool.FIND_CONTACT.wire -> add("Query: ${text(call.args, "query").orEmpty()}")
        }
        when (outcome) {
            is DeviceToolOutcome.Ok -> if (!sms) add("Result: ${outcome.result}")
            is DeviceToolOutcome.Image -> add("Result: image, ${outcome.jpeg.size / 1024} KB")
            is DeviceToolOutcome.Error -> add("Error: ${outcome.error}" + (outcome.detail?.let { " ($it)" } ?: ""))
        }
    }.joinToString("\n")

    private fun text(args: JsonObject, key: String): String? = (args[key] as? JsonPrimitive)?.content

    private fun recipientsOf(args: JsonObject): List<String> =
        (args["to"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()

    private fun statusesOf(result: JsonObject): List<Pair<String, String>> =
        (result["results"] as? JsonArray).orEmpty().mapNotNull { row ->
            val obj = (row as? JsonObject) ?: return@mapNotNull null
            val to = text(obj, "to") ?: return@mapNotNull null
            to to (text(obj, "status") ?: return@mapNotNull null)
        }
}
