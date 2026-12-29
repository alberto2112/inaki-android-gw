package dev.inaki.app.data.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.inaki.core.journal.JournalEntry
import dev.inaki.core.journal.JournalOutcome
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomJournalStoreTest {
    private lateinit var db: InakiDatabase
    private lateinit var store: RoomJournalStore

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), InakiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        store = RoomJournalStore(db)
    }

    @After
    fun tearDown() = db.close()

    private fun entry(at: String, summary: String, outcome: JournalOutcome = JournalOutcome.DONE) = JournalEntry(
        at = Instant.parse(at),
        server = "Casa",
        tool = "send_sms",
        outcome = outcome,
        summary = summary,
        detail = "full text of $summary",
    )

    @Test
    fun `an entry round-trips with every field, outcome included`() = runTest {
        val saved = entry("2026-12-10T12:00:00.123Z", "To Lucía", JournalOutcome.FAILED)
        store.insert(saved)

        val read = store.entriesSince(Instant.EPOCH).single()
        assertEquals(saved.copy(id = read.id), read)
        assertTrue(read.id > 0)
    }

    @Test
    fun `entries since a moment are newest first and include that moment`() = runTest {
        store.insert(entry("2026-12-01T00:00:00Z", "old"))
        store.insert(entry("2026-12-05T00:00:00Z", "edge"))
        store.insert(entry("2026-12-09T00:00:00Z", "newer"))

        val read = store.entriesSince(Instant.parse("2026-12-05T00:00:00Z"))
        assertEquals(listOf("newer", "edge"), read.map { it.summary })
    }

    @Test
    fun `deleting before a moment drops older entries only`() = runTest {
        store.insert(entry("2026-12-01T00:00:00Z", "old"))
        store.insert(entry("2026-12-05T00:00:00Z", "edge"))

        store.deleteBefore(Instant.parse("2026-12-05T00:00:00Z"))

        assertEquals(listOf("edge"), store.entriesSince(Instant.EPOCH).map { it.summary })
    }
}
