package dev.inaki.core.devicetools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A well formed `send_sms` request. [to] has no repeated numbers and keeps the caller's order. */
data class SmsRequest(val to: List<String>, val text: String)

sealed interface SmsParse {
    data class Valid(val request: SmsRequest) : SmsParse
    data class Invalid(val detail: String) : SmsParse
}

data class SmsSplit(val allowed: List<String>, val refused: List<String>)

/** The pure part of the SMS policy (S8). The dispatcher does the I/O between these steps. */
object SmsPolicy {
    const val MAX_RECIPIENTS = 20

    fun parse(args: JsonObject): SmsParse {
        val list = args["to"] as? JsonArray ?: return SmsParse.Invalid("`to` must be a list of numbers.")
        val numbers = list.map { element ->
            (element as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
                ?: return SmsParse.Invalid("`to` must only hold non-empty strings.")
        }
        if (numbers.isEmpty()) return SmsParse.Invalid("`to` is empty.")
        if (numbers.size > MAX_RECIPIENTS) return SmsParse.Invalid("`to` has more than $MAX_RECIPIENTS numbers.")
        val text = (args["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (text.isNullOrBlank()) return SmsParse.Invalid("`text` must be a non-empty string.")
        return SmsParse.Valid(SmsRequest(numbers.distinct(), text))
    }

    /** With "Contacts only", numbers outside [inContacts] are refused and the rest go on. */
    fun partition(to: List<String>, contactsOnly: Boolean, inContacts: Set<String>): SmsSplit {
        if (!contactsOnly) return SmsSplit(allowed = to, refused = emptyList())
        val (allowed, refused) = to.partition { it in inContacts }
        return SmsSplit(allowed, refused)
    }

    /** `{"results":[{"to","status"}]}` in the order of [to]; [refused] are `not_in_contacts`, the rest read [sent]. */
    fun result(to: List<String>, refused: List<String>, sent: Map<String, SmsStatus>): JsonObject = buildJsonObject {
        put("results", buildJsonArray {
            to.forEach { number ->
                val status = if (number in refused) SmsStatus.NOT_IN_CONTACTS else sent[number] ?: SmsStatus.FAILED
                add(buildJsonObject { put("to", number); put("status", status.wire) })
            }
        })
    }
}
