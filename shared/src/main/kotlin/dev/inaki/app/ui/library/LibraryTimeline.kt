package dev.inaki.app.ui.library

import dev.inaki.core.api.FileKind
import dev.inaki.core.api.LibraryFile
import dev.inaki.core.library.DayBucket
import dev.inaki.core.library.DayGroup
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/** One line of the timeline list: a day header, a row of up to three thumbnails, or a file row. */
sealed interface TimelineItem {
    val key: String
}

data class TimelineHeader(val bucket: DayBucket, val count: Int) : TimelineItem {
    override val key get() = "header:$bucket"
}

data class TimelineTiles(val files: List<LibraryFile>) : TimelineItem {
    override val key get() = "tiles:${files.first().fileId}"
}

data class TimelineRow(val file: LibraryFile) : TimelineItem {
    override val key get() = "row:${file.fileId}"
}

/** Photos and videos are shown as thumbnails; audio and documents as rows. */
val LibraryFile.isTile: Boolean get() = kind == FileKind.IMAGE || kind == FileKind.VIDEO

const val TILE_COLUMNS = 3

/**
 * The timeline's lines (S6): per [DayGroup] its header, then its photos and videos three to a row,
 * then its audio and documents one to a row.
 */
fun timelineOf(groups: List<DayGroup>): List<TimelineItem> = groups.flatMap { group ->
    val (tiles, rows) = group.files.partition { it.isTile }
    buildList {
        add(TimelineHeader(group.key, group.files.size))
        tiles.chunked(TILE_COLUMNS).forEach { add(TimelineTiles(it)) }
        rows.forEach { add(TimelineRow(it)) }
    }
}

/** The month's name, with its year once it is not this year's. */
fun monthTitle(month: YearMonth, now: YearMonth, locale: Locale): String {
    val name = month.month.getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) }
    return if (month.year == now.year) name else "$name ${month.year}"
}

/** When a row's file was sent, in the shortest way its day bucket allows: the time, the weekday and time, or the date. */
fun formatRowDate(at: Instant, bucket: DayBucket, zone: ZoneId, locale: Locale): String {
    val local = at.atZone(zone)
    return when (bucket) {
        DayBucket.Today, DayBucket.Yesterday -> DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(local)
        DayBucket.ThisWeek -> DateTimeFormatter.ofPattern("EEE", locale).format(local) + ", " +
            DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(local)
        is DayBucket.Month -> DateTimeFormatter.ofPattern("d MMM", locale).format(local)
    }
}
