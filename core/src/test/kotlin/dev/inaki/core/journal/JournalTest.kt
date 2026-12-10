package dev.inaki.core.journal

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class JournalTest {
    private val now = Instant.parse("2026-12-10T12:00:00Z")
    private val store = FakeStore()
    private val journal = Journal(store, Clock.fixed(now, ZoneOffset.UTC))

    private fun entry(at: Instant, summary: String = "s") =
        JournalEntry(at = at, server = "Casa", tool = "notify", outcome = JournalOutcome.DONE, summary = summary, detail = "d")

    @Test
    fun `retention is 21 days`() {
        assertEquals(Duration.ofDays(21), Journal.RETENTION)
    }

    @Test
    fun `an entry of exactly 21 days is kept and an older one is purged on read`() = runTest {
        store.insert(entry(now - Duration.ofDays(21), "edge"))
        store.insert(entry(now - Duration.ofDays(21) - Duration.ofMillis(1), "old"))
        store.insert(entry(now - Duration.ofDays(1), "recent"))

        assertEquals(listOf("recent", "edge"), journal.entries().map { it.summary })
        assertEquals(setOf("recent", "edge"), store.rows.map { it.summary }.toSet())
    }

    @Test
    fun `recording purges the old entries and stores the new one`() = runTest {
        store.insert(entry(now - Duration.ofDays(30), "old"))

        journal.record(entry(now, "new"))

        assertEquals(listOf("new"), store.rows.map { it.summary })
        assertEquals(listOf("new"), journal.entries().map { it.summary })
    }

    @Test
    fun `entries come newest first`() = runTest {
        journal.record(entry(now - Duration.ofHours(5), "b"))
        journal.record(entry(now - Duration.ofHours(1), "a"))
        journal.record(entry(now - Duration.ofDays(3), "c"))

        assertEquals(listOf("a", "b", "c"), journal.entries().map { it.summary })
    }

    private class FakeStore : JournalStore {
        val rows = mutableListOf<JournalEntry>()
        override suspend fun insert(entry: JournalEntry) { rows += entry.copy(id = rows.size + 1L) }
        override suspend fun entriesSince(from: Instant) = rows.filter { it.at >= from }.sortedByDescending { it.at }
        override suspend fun deleteBefore(cutoff: Instant) { rows.removeAll { it.at < cutoff } }
    }
}
