package dev.inaki.app.ui.sessions

import dev.inaki.core.servers.SessionDirectory
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Whether [draft] can be saved as the new title of a session now called [current]. */
fun canRename(draft: String, current: String?): Boolean {
    val trimmed = draft.trim()
    return trimmed.isNotEmpty() && trimmed.length <= SessionDirectory.MAX_TITLE && trimmed != current?.trim()
}

/** Time today, date otherwise; the raw text when the server sent something unexpected. */
fun shortTime(iso: String): String = runCatching {
    val local = OffsetDateTime.parse(iso).atZoneSameInstant(ZoneId.systemDefault())
    val formatter = if (local.toLocalDate() == LocalDate.now()) DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    else DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    local.format(formatter)
}.getOrDefault(iso)

/** Time today, date otherwise, for a moment kept on this device. */
fun shortTime(millis: Long): String {
    val local = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    val formatter = if (local.toLocalDate() == LocalDate.now()) DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    else DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    return local.format(formatter)
}
