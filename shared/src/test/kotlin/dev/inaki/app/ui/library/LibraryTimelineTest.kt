package dev.inaki.app.ui.library

import java.time.ZoneOffset
import java.util.Locale
import dev.inaki.core.api.LibraryFile
import dev.inaki.core.library.DayBucket
import dev.inaki.core.library.groupByDay
import java.time.Instant
import java.time.ZoneId
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals

/** media-library S6: a day's photos and videos in a 3-column grid, its audio and documents as rows. */
class LibraryTimelineTest {
    private val now = Instant.parse("2026-12-15T12:00:00Z")
    private val zone = ZoneId.of("UTC")

    private fun file(id: String, mime: String, created: String = "2026-12-15T10:00:00+00:00") =
        LibraryFile(id, "$id.bin", mime, 1, sessionId = "s", created = created)

    private fun items(vararg files: LibraryFile) = timelineOf(groupByDay(files.toList(), now, zone))

    @Test
    fun `photos and videos go in rows of three and audio and documents each in a row of their own`() {
        val timeline = items(
            file("p1", "image/jpeg"), file("p2", "image/png"), file("v1", "video/mp4"), file("p3", "image/jpeg"),
            file("a1", "audio/mpeg"), file("d1", "application/pdf"),
        )

        assertEquals(
            listOf("header", "tiles:p1,p2,v1", "tiles:p3", "row:a1", "row:d1"),
            timeline.map(::describe),
        )
        assertEquals(DayBucket.Today, (timeline.first() as TimelineHeader).bucket)
        assertEquals(6, (timeline.first() as TimelineHeader).count)
    }

    @Test
    fun `each day bucket has its own header in newest first order`() {
        val timeline = items(
            file("a", "image/jpeg", "2026-12-15T09:00:00+00:00"),
            file("b", "image/jpeg", "2026-12-14T09:00:00+00:00"),
            file("c", "image/jpeg", "2026-12-12T09:00:00+00:00"),
            file("d", "image/jpeg", "2026-11-03T09:00:00+00:00"),
        )

        assertEquals(
            listOf(DayBucket.Today, DayBucket.Yesterday, DayBucket.ThisWeek, DayBucket.Month(YearMonth.of(2026, 11))),
            timeline.filterIsInstance<TimelineHeader>().map { it.bucket },
        )
    }

    @Test
    fun `no files is an empty timeline`() {
        assertEquals(emptyList(), items())
    }

    @Test
    fun `the keys of the items are unique`() {
        val timeline = items(file("p1", "image/jpeg"), file("a1", "audio/mpeg"), file("p2", "image/jpeg", "2026-12-14T09:00:00+00:00"))

        assertEquals(timeline.size, timeline.map { it.key }.toSet().size)
    }

    private fun describe(item: TimelineItem) = when (item) {
        is TimelineHeader -> "header"
        is TimelineTiles -> "tiles:" + item.files.joinToString(",") { it.fileId }
        is TimelineRow -> "row:" + item.file.fileId
    }

    @Test
    fun `a month has its year once it is another one, and a row the shortest date its day allows`() {
        val now = YearMonth.of(2026, 12)
        assertEquals("November", monthTitle(YearMonth.of(2026, 11), now, Locale.UK))
        assertEquals("November 2025", monthTitle(YearMonth.of(2025, 11), now, Locale.UK))

        val at = Instant.parse("2026-12-15T10:05:00Z")
        fun row(bucket: DayBucket) = formatRowDate(at, bucket, ZoneOffset.UTC, Locale.UK)
        assertEquals("10:05", row(DayBucket.Today))
        assertEquals("Tue, 10:05", row(DayBucket.ThisWeek))
        assertEquals("15 Dec", row(DayBucket.Month(now)))
    }
}
