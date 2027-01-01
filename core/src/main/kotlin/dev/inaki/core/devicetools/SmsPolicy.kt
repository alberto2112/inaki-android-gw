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

    /** Most SMS one text may take (listen-sms S7). */
    const val MAX_PARTS = 3

    /** Characters of [MAX_PARTS] joined SMS, in the basic alphabet and in Unicode. */
    private const val BASIC_LIMIT = MAX_PARTS * 153
    private const val UNICODE_LIMIT = MAX_PARTS * 67

    /** The extension of the GSM 03.38 alphabet: each of these takes two places. */
    private const val EXTENDED = "^{}\\[~]|€\u000C"

    /** The GSM 03.38 alphabet and its extension: any other character makes the whole text Unicode. */
    private const val BASIC = "@£$¥èéùìòÇ\nØø\rÅåΔ_ΦΓΛΩΠΨΣΘΞÆæßÉ !\"#¤%&'()*+,-./0123456789:;<=>?¡" +
        "ABCDEFGHIJKLMNOPQRSTUVWXYZÄÖÑÜ§¿abcdefghijklmnopqrstuvwxyzäöñüà" + EXTENDED

    fun parse(args: JsonObject): SmsParse {
        // Agents often write one number without the list.
        val list = when (val to = args["to"]) {
            is JsonArray -> to
            is JsonPrimitive -> listOf(to)
            else -> return SmsParse.Invalid("`to` must be a list of numbers.")
        }
        val numbers = list.map { element ->
            (element as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
                ?: return SmsParse.Invalid("`to` must only hold non-empty strings.")
        }
        if (numbers.isEmpty()) return SmsParse.Invalid("`to` is empty.")
        if (numbers.size > MAX_RECIPIENTS) return SmsParse.Invalid("`to` has more than $MAX_RECIPIENTS numbers.")
        val text = (args["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (text.isNullOrBlank()) return SmsParse.Invalid("`text` must be a non-empty string.")
        return SmsParse.Valid(SmsRequest(numbers.distinct(), text))
    }

    /**
     * Why [text], which takes [parts] SMS, cannot be sent, or null when it can. The text itself is
     * never changed: the agent decides what to drop (listen-sms S7).
     */
    fun tooLong(text: String, parts: Int): String? {
        if (parts <= MAX_PARTS) return null
        val unicode = text.codePoints().toArray().map { String(Character.toChars(it)) }.filter { it !in BASIC }.distinct()
        val advice = if (unicode.isEmpty()) {
            val double = text.filter { it in EXTENDED }.toSet()
            if (double.isEmpty()) "Shorten it to $BASIC_LIMIT characters or fewer."
            else "Shorten it to $BASIC_LIMIT characters; these count twice: ${double.joinToString(" ")}."
        } else {
            "These characters are not in the basic SMS alphabet and usually make every SMS hold less than half: " +
                "${unicode.take(MAX_LISTED).joinToString(" ")}. Shorten the text to about $UNICODE_LIMIT characters, " +
                "or write it without them and keep it to $BASIC_LIMIT."
        }
        return "The text has ${text.length} characters and takes $parts SMS; the maximum is $MAX_PARTS. $advice " +
            "Nothing was sent: rewrite the text and call send_sms again."
    }

    private const val MAX_LISTED = 20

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
