package dev.inaki.core.journal

import java.time.Clock
import java.time.Duration
import java.time.Instant

/** Where journal entries live (S10); the app keeps them in its encrypted database. */
interface JournalStore {
    suspend fun insert(entry: JournalEntry)

    /** Entries at or after [from], newest first. */
    suspend fun entriesSince(from: Instant): List<JournalEntry>

    /** Deletes the entries older than [cutoff]. */
    suspend fun deleteBefore(cutoff: Instant)
}

/** The device tools journal: keeps 21 days of entries and purges the rest on read and on write (S10). */
class Journal(private val store: JournalStore, private val clock: Clock) {
    suspend fun record(entry: JournalEntry) {
        purge()
        store.insert(entry)
    }

    /** Entries of the retention window, newest first. */
    suspend fun entries(): List<JournalEntry> {
        purge()
        return store.entriesSince(cutoff())
    }

    private suspend fun purge() = store.deleteBefore(cutoff())

    private fun cutoff(): Instant = clock.instant() - RETENTION

    companion object {
        val RETENTION: Duration = Duration.ofDays(21)
    }
}
