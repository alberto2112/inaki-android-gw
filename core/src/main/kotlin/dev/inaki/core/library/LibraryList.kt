package dev.inaki.core.library

import dev.inaki.core.api.FilesOrder
import dev.inaki.core.api.FilesPage
import dev.inaki.core.api.FilesQuery
import dev.inaki.core.api.LibraryFile
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * The library list for one [query]: pages accumulated in its order (newest first unless it asks
 * for oldest first), no duplicates. Immutable: every operation returns the new list.
 */
class LibraryList private constructor(
    val query: FilesQuery,
    val files: List<LibraryFile>,
    /** Cursor for the next page; null before the first page and at the end. */
    val nextCursor: String?,
    /** True once a page came back without a next cursor. */
    val endReached: Boolean,
) {
    /** Adds the following page after what is loaded, skipping files already present. */
    fun append(page: FilesPage): LibraryList {
        val seen = files.mapTo(HashSet()) { it.fileId }
        val fresh = page.files.filter { seen.add(it.fileId) }
        return LibraryList(query, files + fresh, page.next, endReached = page.next == null)
    }

    /** Drops every file of [sessionId] (session deleted, or messages rewound there). */
    fun removeSession(sessionId: String): LibraryList =
        LibraryList(query, files.filterNot { it.sessionId == sessionId }, nextCursor, endReached)

    /**
     * Adds a file created while the list is open, at its place by date, when it matches [query]
     * and is not there yet: a tie goes where the server puts the later row (first when newest
     * first, last when oldest first). A file past everything loaded is left to paging while more
     * pages exist.
     */
    fun insertCreated(file: LibraryFile): LibraryList {
        if (!matches(query, file) || files.any { it.fileId == file.fileId }) return this
        val at = file.createdAt
        val index = when (query.order) {
            FilesOrder.NEWEST -> files.indexOfFirst { it.createdAt <= at }
            FilesOrder.OLDEST -> files.indexOfFirst { it.createdAt > at }
        }.let { if (it < 0) files.size else it }
        if (index == files.size && !endReached) return this
        return LibraryList(query, files.toMutableList().apply { add(index, file) }, nextCursor, endReached)
    }

    companion object {
        fun empty(query: FilesQuery) = LibraryList(query, emptyList(), nextCursor = null, endReached = false)

        /** The filter rules of `GET /v1/files` applied to one file (paging fields ignored). */
        fun matches(query: FilesQuery, file: LibraryFile): Boolean =
            (query.sessionId == null || query.sessionId == file.sessionId) &&
                (query.kind == null || query.kind == file.kind) &&
                (query.origin == null || query.origin == file.fileOrigin) &&
                (query.q.isNullOrBlank() || file.name.contains(query.q!!, ignoreCase = true))
    }
}

/** Where a file sits in the timeline; the UI localizes it. */
sealed interface DayBucket {
    data object Today : DayBucket

    data object Yesterday : DayBucket

    /** Two to six days before today (with today and yesterday, the last 7 days). */
    data object ThisWeek : DayBucket

    data class Month(val month: YearMonth) : DayBucket
}

data class DayGroup(val key: DayBucket, val files: List<LibraryFile>)

/**
 * Groups [files] (newest first) into consecutive runs of the same [DayBucket], by local date in
 * [zone] relative to [now]. A date after today (clock skew) counts as today.
 */
fun groupByDay(files: List<LibraryFile>, now: Instant, zone: ZoneId): List<DayGroup> {
    val today = now.atZone(zone).toLocalDate()
    val groups = ArrayList<DayGroup>()
    for (file in files) {
        val date = file.createdAt.atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(date, today)
        val key = when {
            days <= 0 -> DayBucket.Today
            days == 1L -> DayBucket.Yesterday
            days < 7 -> DayBucket.ThisWeek
            else -> DayBucket.Month(YearMonth.from(date))
        }
        val last = groups.lastOrNull()
        if (last != null && last.key == key) {
            groups[groups.lastIndex] = last.copy(files = last.files + file)
        } else {
            groups += DayGroup(key, listOf(file))
        }
    }
    return groups
}
