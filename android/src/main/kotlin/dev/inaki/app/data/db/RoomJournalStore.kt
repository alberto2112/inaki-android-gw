package dev.inaki.app.data.db

import dev.inaki.core.journal.JournalEntry
import dev.inaki.core.journal.JournalOutcome
import dev.inaki.core.journal.JournalStore
import java.time.Instant

/** [JournalStore] in the encrypted database: SMS texts and recipients are not kept in the clear. */
class RoomJournalStore(db: InakiDatabase) : JournalStore {
    private val dao = db.journalDao()

    override suspend fun insert(entry: JournalEntry) = dao.insert(entry.toEntity())

    override suspend fun entriesSince(from: Instant): List<JournalEntry> =
        dao.since(from.toEpochMilli()).map { it.toEntry() }

    override suspend fun deleteBefore(cutoff: Instant) = dao.deleteBefore(cutoff.toEpochMilli())
}

private fun JournalEntry.toEntity() = JournalEntity(
    id = id,
    at = at.toEpochMilli(),
    server = server,
    tool = tool,
    outcome = outcome.name,
    summary = summary,
    detail = detail,
    agentId = agentId,
    agentName = agentName,
)

private fun JournalEntity.toEntry() = JournalEntry(
    id = id,
    at = Instant.ofEpochMilli(at),
    server = server,
    tool = tool,
    outcome = JournalOutcome.valueOf(outcome),
    summary = summary,
    detail = detail,
    agentId = agentId,
    agentName = agentName,
)
