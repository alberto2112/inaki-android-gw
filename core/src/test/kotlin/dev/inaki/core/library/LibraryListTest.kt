package dev.inaki.core.library

import dev.inaki.core.api.FileKind
import dev.inaki.core.api.FileOrigin
import dev.inaki.core.api.FilesOrder
import dev.inaki.core.api.FilesPage
import dev.inaki.core.api.FilesQuery
import dev.inaki.core.api.LibraryFile
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LibraryListTest {
    private fun file(
        id: String,
        created: String = "2026-12-10T10:00:00+00:00",
        session: String = "s1",
        mime: String = "image/jpeg",
        name: String = "$id.jpg",
        origin: String? = null,
    ) = LibraryFile(
        fileId = id, name = name, mime = mime, size = 1, origin = origin,
        sessionId = session, messageId = null, created = created,
    )

    private fun page(vararg files: LibraryFile, next: String? = null) = FilesPage(files.toList(), next)

    private fun LibraryList.ids() = files.map { it.fileId }

    @Test
    fun `append keeps the page order, remembers the cursor and tracks the end`() {
        val list = LibraryList.empty(FilesQuery())
            .append(page(file("a", "2026-12-10T10:00:00+00:00"), file("b", "2026-12-09T10:00:00+00:00"), next = "c1"))

        assertEquals(listOf("a", "b"), list.ids())
        assertEquals("c1", list.nextCursor)
        assertFalse(list.endReached)

        val done = list.append(page(file("c", "2026-12-08T10:00:00+00:00"), next = null))
        assertEquals(listOf("a", "b", "c"), done.ids())
        assertNull(done.nextCursor)
        assertTrue(done.endReached)
    }

    @Test
    fun `append dedupes by file id keeping the first copy`() {
        val first = file("a", name = "first.jpg")
        val list = LibraryList.empty(FilesQuery())
            .append(page(first, file("b"), next = "c1"))
            .append(page(file("b", name = "dup.jpg"), file("a", name = "dup.jpg"), file("c"), next = null))

        assertEquals(listOf("a", "b", "c"), list.ids())
        assertSame(first, list.files[0])
    }

    @Test
    fun `a new list is not at the end until a page says so`() {
        val list = LibraryList.empty(FilesQuery())
        assertFalse(list.endReached)
        assertNull(list.nextCursor)
        assertTrue(list.files.isEmpty())
    }

    @Test
    fun `removeSession drops every file of that session only`() {
        val list = LibraryList.empty(FilesQuery())
            .append(page(file("a", session = "s1"), file("b", session = "s2"), file("c", session = "s1"), next = "n"))
            .removeSession("s1")

        assertEquals(listOf("b"), list.ids())
        assertEquals("n", list.nextCursor)
    }

    @Test
    fun `insertCreated puts a matching new file at the top`() {
        val list = LibraryList.empty(FilesQuery())
            .append(page(file("a", "2026-12-10T10:00:00+00:00"), next = null))
            .insertCreated(file("n", "2026-12-10T11:00:00+00:00"))

        assertEquals(listOf("n", "a"), list.ids())
    }

    @Test
    fun `insertCreated keeps newest first and puts an equal timestamp above existing ones`() {
        val list = LibraryList.empty(FilesQuery())
            .append(page(file("a", "2026-12-10T10:00:00+00:00"), file("b", "2026-12-09T10:00:00+00:00"), next = null))
            .insertCreated(file("mid", "2026-12-09T12:00:00+00:00"))
            .insertCreated(file("same", "2026-12-10T10:00:00+00:00"))

        assertEquals(listOf("same", "a", "mid", "b"), list.ids())
    }

    @Test
    fun `insertCreated ignores a file already present`() {
        val list = LibraryList.empty(FilesQuery()).append(page(file("a"), next = null))
        assertSame(list, list.insertCreated(file("a")))
    }

    @Test
    fun `insertCreated does not add a file older than everything loaded while more pages exist`() {
        val list = LibraryList.empty(FilesQuery())
            .append(page(file("a", "2026-12-10T10:00:00+00:00"), next = "more"))

        assertSame(list, list.insertCreated(file("old", "2026-01-01T10:00:00+00:00")))
    }

    @Test
    fun `insertCreated appends an older file when the end was reached`() {
        val list = LibraryList.empty(FilesQuery())
            .append(page(file("a", "2026-12-10T10:00:00+00:00"), next = null))

        assertEquals(listOf("a", "old"), list.insertCreated(file("old", "2026-01-01T10:00:00+00:00")).ids())
    }

    @Test
    fun `oldest first, insertCreated puts a new file last once the end was reached`() {
        val list = LibraryList.empty(FilesQuery(order = FilesOrder.OLDEST))
            .append(page(file("a", "2026-12-09T10:00:00+00:00"), file("b", "2026-12-10T10:00:00+00:00"), next = null))
            .insertCreated(file("n", "2026-12-10T11:00:00+00:00"))
            .insertCreated(file("mid", "2026-12-09T12:00:00+00:00"))
            .insertCreated(file("same", "2026-12-10T10:00:00+00:00"))

        assertEquals(listOf("a", "mid", "b", "same", "n"), list.ids())
    }

    @Test
    fun `oldest first, insertCreated leaves a new file to paging while more pages exist`() {
        val list = LibraryList.empty(FilesQuery(order = FilesOrder.OLDEST))
            .append(page(file("a", "2026-12-09T10:00:00+00:00"), next = "more"))

        assertSame(list, list.insertCreated(file("n", "2026-12-10T11:00:00+00:00")))
    }

    @Test
    fun `insertCreated respects the session filter`() {
        val list = LibraryList.empty(FilesQuery(sessionId = "s1")).append(page(next = null))

        assertEquals(listOf("in"), list.insertCreated(file("in", session = "s1")).insertCreated(file("out", session = "s2")).ids())
    }

    @Test
    fun `insertCreated respects the kind filter derived from the mime`() {
        val cases = mapOf(
            FileKind.IMAGE to listOf("image/png", "image/jpeg"),
            FileKind.VIDEO to listOf("video/mp4"),
            FileKind.AUDIO to listOf("audio/ogg"),
            FileKind.DOCUMENT to listOf("application/pdf", "text/plain", "application/octet-stream"),
        )
        val allMimes = cases.values.flatten()
        for ((kind, mimes) in cases) {
            val list = LibraryList.empty(FilesQuery(kind = kind)).append(page(next = null))
            val kept = allMimes.fold(list) { acc, mime -> acc.insertCreated(file(mime, mime = mime)) }.files.map { it.mime }.toSet()
            assertEquals(mimes.toSet(), kept, "kind $kind")
        }
    }

    @Test
    fun `insertCreated respects the origin filter and drops files of unknown origin`() {
        val user = LibraryList.empty(FilesQuery(origin = FileOrigin.USER)).append(page(next = null))
            .insertCreated(file("u", origin = "usuario"))
            .insertCreated(file("a", origin = "agente"))
            .insertCreated(file("x", origin = null))
        assertEquals(listOf("u"), user.ids())

        val agent = LibraryList.empty(FilesQuery(origin = FileOrigin.AGENT)).append(page(next = null))
            .insertCreated(file("u", origin = "usuario"))
            .insertCreated(file("a", origin = "agente"))
        assertEquals(listOf("a"), agent.ids())
    }

    @Test
    fun `insertCreated without an origin filter accepts unknown origins`() {
        assertEquals(listOf("x"), LibraryList.empty(FilesQuery()).append(page(next = null)).insertCreated(file("x", origin = null)).ids())
    }

    @Test
    fun `insertCreated matches q as a case-insensitive substring of the name`() {
        val list = LibraryList.empty(FilesQuery(q = "InFor")).append(page(next = null))
            .insertCreated(file("1", name = "Mi informe final.pdf"))
            .insertCreated(file("2", name = "foto.jpg"))
            .insertCreated(file("3", name = "INFORMACION.txt"))

        assertEquals(listOf("3", "1"), list.ids())
    }

    @Test
    fun `a blank q matches everything`() {
        val list = LibraryList.empty(FilesQuery(q = "")).append(page(next = null)).insertCreated(file("1"))
        assertEquals(listOf("1"), list.ids())
    }

    @Test
    fun `all filters must hold together`() {
        val query = FilesQuery(sessionId = "s1", kind = FileKind.IMAGE, origin = FileOrigin.AGENT, q = "gato")
        val list = LibraryList.empty(query).append(page(next = null))
            .insertCreated(file("ok", name = "Gato.png", mime = "image/png", origin = "agente"))
            .insertCreated(file("wrong-session", session = "s2", name = "gato.png", mime = "image/png", origin = "agente"))
            .insertCreated(file("wrong-kind", name = "gato.pdf", mime = "application/pdf", origin = "agente"))
            .insertCreated(file("wrong-origin", name = "gato.png", mime = "image/png", origin = "usuario"))
            .insertCreated(file("wrong-name", name = "perro.png", mime = "image/png", origin = "agente"))

        assertEquals(listOf("ok"), list.ids())
    }

    // --- day grouping --------------------------------------------------------------------

    private val zone = ZoneId.of("Europe/Madrid")
    // Wednesday 2026-12-16 15:00 Madrid (14:00 UTC).
    private val now = Instant.parse("2026-12-16T14:00:00Z")

    private fun at(local: String) = file(local, created = "${local}+01:00")

    private fun keys(vararg locals: String) = groupByDay(locals.map { at(it) }, now, zone).map { it.key }

    @Test
    fun `today starts at local midnight and tomorrow clock skew still counts as today`() {
        assertEquals(listOf(DayBucket.Today), keys("2026-12-16T00:00:00", "2026-12-16T23:59:59"))
        assertEquals(listOf(DayBucket.Today), keys("2026-12-17T08:00:00"))
    }

    @Test
    fun `yesterday spans the whole previous local day`() {
        assertEquals(listOf(DayBucket.Yesterday), keys("2026-12-15T23:59:59", "2026-12-15T00:00:00"))
    }

    @Test
    fun `this week covers the days two to six before today and month starts at the seventh`() {
        assertEquals(listOf(DayBucket.ThisWeek), keys("2026-12-14T23:59:59", "2026-12-10T00:00:00"))
        assertEquals(listOf(DayBucket.Month(YearMonth.of(2026, 12))), keys("2026-12-09T23:59:59"))
    }

    @Test
    fun `the local zone decides the day, not utc`() {
        // 23:30 UTC on the 15th is 00:30 on the 16th in Madrid: today.
        val lateUtc = file("x", created = "2026-12-15T23:30:00+00:00")
        assertEquals(listOf(DayBucket.Today), groupByDay(listOf(lateUtc), now, zone).map { it.key })
        assertEquals(listOf(DayBucket.Yesterday), groupByDay(listOf(lateUtc), now, ZoneOffset.UTC).map { it.key })
    }

    @Test
    fun `older files bucket by year and month, across the year boundary`() {
        val groups = groupByDay(
            listOf(at("2026-12-01T10:00:00"), at("2026-11-30T10:00:00"), at("2026-11-02T10:00:00"), at("2025-12-31T10:00:00")),
            now, zone,
        )
        assertEquals(
            listOf(DayBucket.Month(YearMonth.of(2026, 12)), DayBucket.Month(YearMonth.of(2026, 11)), DayBucket.Month(YearMonth.of(2025, 12))),
            groups.map { it.key },
        )
        assertEquals(listOf(1, 2, 1), groups.map { it.files.size })
    }

    @Test
    fun `groups keep the input order and one group per run of the same key`() {
        val items = listOf(at("2026-12-16T09:00:00"), at("2026-12-16T08:00:00"), at("2026-12-15T09:00:00"), at("2026-12-12T09:00:00"), at("2026-10-01T09:00:00"))
        val groups = groupByDay(items, now, zone)

        assertEquals(
            listOf(DayBucket.Today, DayBucket.Yesterday, DayBucket.ThisWeek, DayBucket.Month(YearMonth.of(2026, 10))),
            groups.map { it.key },
        )
        assertEquals(items.map { it.fileId }, groups.flatMap { g -> g.files.map { it.fileId } })
        assertTrue(groupByDay(emptyList(), now, zone).isEmpty())
    }

    @Test
    fun `a daylight saving change does not shift the day buckets`() {
        // Spring forward 2026-03-29 in Madrid; "now" is 00:30 local on the 29th (23:30 UTC the 28th).
        val dstNow = Instant.parse("2026-03-28T23:30:00Z")
        val sameDay = file("a", created = "2026-03-29T00:10:00+01:00")
        val previous = file("b", created = "2026-03-28T23:59:00+01:00")
        assertEquals(
            listOf(DayBucket.Today, DayBucket.Yesterday),
            groupByDay(listOf(sameDay, previous), dstNow, zone).map { it.key },
        )
    }
}
