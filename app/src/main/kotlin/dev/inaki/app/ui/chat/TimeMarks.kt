package dev.inaki.app.ui.chat

import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeParseException

/** A discreet time mark shown above a message. */
sealed interface TimeMark {
    val at: Long

    /** First message of a calendar day: full date and time, with a dividing line. */
    data class Day(override val at: Long) : TimeMark

    /** More than an hour since the previous message of the same day: the time only. */
    data class Hour(override val at: Long) : TimeMark
}

/** Gap after which a message of the same day gets an hour mark. */
private const val HOUR_GAP_MS = 60 * 60 * 1000L

/**
 * The marks to show, by bubble key, for [bubbles] in oldest-first order. Bubbles without a
 * time get no mark and do not count as the previous message.
 */
fun timeMarks(bubbles: List<ChatBubble>, zone: ZoneId): Map<String, TimeMark> {
    val marks = HashMap<String, TimeMark>()
    var previous: Long? = null
    for (bubble in bubbles) {
        val at = bubble.sentAt ?: continue
        val last = previous
        when {
            last == null || day(last, zone) != day(at, zone) -> marks[bubble.key] = TimeMark.Day(at)
            at - last > HOUR_GAP_MS -> marks[bubble.key] = TimeMark.Hour(at)
        }
        previous = at
    }
    return marks
}

private fun day(at: Long, zone: ZoneId) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

/** Epoch millis of a server timestamp; one without an offset is read in [zone]. Null when unreadable. */
fun parseServerTime(timestamp: String?, zone: ZoneId = ZoneId.systemDefault()): Long? {
    if (timestamp.isNullOrBlank()) return null
    return try {
        OffsetDateTime.parse(timestamp).toInstant().toEpochMilli()
    } catch (_: DateTimeParseException) {
        try {
            LocalDateTime.parse(timestamp).atZone(zone).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            null
        }
    }
}
