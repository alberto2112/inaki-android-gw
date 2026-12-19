package dev.inaki.core.journal

import java.time.Instant

// One journal entry of the device tools feature (odd/tasks/device-tools.md, S10).

enum class JournalOutcome { DONE, REFUSED, FAILED }

data class JournalEntry(
    val id: Long = 0,
    val at: Instant,
    /** Display name of the server that made the call. */
    val server: String,
    /** Wire name of the tool (`send_sms`, ...), kept raw so unknown tools are logged too. */
    val tool: String,
    val outcome: JournalOutcome,
    /** One line for the list, e.g. "To Lucía, Mamá" or "Rejected by you". */
    val summary: String,
    /** Full detail: the whole SMS text and every recipient with its status, or the error class. */
    val detail: String,
    /** The agent that made the call (per-agent-device-tools S14); null when the call named none. */
    val agentId: String? = null,
    val agentName: String? = null,
)
