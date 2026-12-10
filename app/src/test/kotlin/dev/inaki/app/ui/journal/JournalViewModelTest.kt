package dev.inaki.app.ui.journal

import dev.inaki.app.ui.MainDispatcherRule
import dev.inaki.core.journal.Journal
import dev.inaki.core.journal.JournalEntry
import dev.inaki.core.journal.JournalOutcome
import dev.inaki.core.journal.JournalStore
import org.junit.Rule
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JournalViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val now = Instant.parse("2026-12-10T12:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val rows = mutableListOf<JournalEntry>()
    private val journal = Journal(
        object : JournalStore {
            override suspend fun insert(entry: JournalEntry) { rows += entry }
            override suspend fun entriesSince(from: Instant) = rows.filter { it.at >= from }.sortedByDescending { it.at }
            override suspend fun deleteBefore(cutoff: Instant) { rows.removeAll { it.at < cutoff } }
        },
        clock,
    )

    private fun entry(at: String, tool: String = "notify", outcome: JournalOutcome = JournalOutcome.DONE, summary: String = tool) =
        JournalEntry(at = Instant.parse(at), server = "Casa", tool = tool, outcome = outcome, summary = summary, detail = "detail of $summary")

    @Test
    fun `nothing recorded is an empty, loaded list`() {
        val state = JournalViewModel(journal, clock).state.value

        assertTrue(state.loaded)
        assertEquals(emptyList(), state.items)
    }

    @Test
    fun `items come newest first with their fields and the days since they happened`() {
        rows += entry("2026-12-07T08:00:00Z", "get_location", JournalOutcome.FAILED, "No fix")
        rows += entry("2026-12-10T00:30:00Z", "send_sms", JournalOutcome.DONE, "To Lucía")
        rows += entry("2026-12-09T23:59:00Z", "notify", JournalOutcome.REFUSED, "Disabled")

        val items = JournalViewModel(journal, clock).state.value.items

        assertEquals(listOf("send_sms", "notify", "get_location"), items.map { it.tool })
        assertEquals(listOf(0, 1, 3), items.map { it.daysAgo })
        assertEquals(
            listOf(JournalOutcome.DONE, JournalOutcome.REFUSED, JournalOutcome.FAILED),
            items.map { it.outcome },
        )
        assertEquals("To Lucía", items.first().summary)
        assertEquals("detail of To Lucía", items.first().detail)
    }

    @Test
    fun `entries older than 21 days are not shown and are purged`() {
        rows += entry("2026-11-01T00:00:00Z", summary = "old")
        rows += entry("2026-12-10T10:00:00Z", summary = "new")

        val state = JournalViewModel(journal, clock).state.value

        assertEquals(listOf("new"), state.items.map { it.summary })
        assertFalse(rows.any { it.summary == "old" })
    }
}
