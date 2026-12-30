package dev.inaki.app.ui.library

import dev.inaki.core.api.FileKind
import dev.inaki.core.api.LibraryFile
import dev.inaki.core.library.DayBucket
import dev.inaki.core.library.DayGroup

/** One line of the timeline list: a day header, a row of up to three thumbnails, or a file row. */
internal sealed interface TimelineItem {
    val key: String
}

internal data class TimelineHeader(val bucket: DayBucket, val count: Int) : TimelineItem {
    override val key get() = "header:$bucket"
}

internal data class TimelineTiles(val files: List<LibraryFile>) : TimelineItem {
    override val key get() = "tiles:${files.first().fileId}"
}

internal data class TimelineRow(val file: LibraryFile) : TimelineItem {
    override val key get() = "row:${file.fileId}"
}

/** Photos and videos are shown as thumbnails; audio and documents as rows. */
internal val LibraryFile.isTile: Boolean get() = kind == FileKind.IMAGE || kind == FileKind.VIDEO

internal const val TILE_COLUMNS = 3

/**
 * The timeline's lines (S6): per [DayGroup] its header, then its photos and videos three to a row,
 * then its audio and documents one to a row.
 */
internal fun timelineOf(groups: List<DayGroup>): List<TimelineItem> = groups.flatMap { group ->
    val (tiles, rows) = group.files.partition { it.isTile }
    buildList {
        add(TimelineHeader(group.key, group.files.size))
        tiles.chunked(TILE_COLUMNS).forEach { add(TimelineTiles(it)) }
        rows.forEach { add(TimelineRow(it)) }
    }
}
