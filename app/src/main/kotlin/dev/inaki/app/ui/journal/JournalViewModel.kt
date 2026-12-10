package dev.inaki.app.ui.journal

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.inaki.core.journal.Journal
import dev.inaki.core.journal.JournalOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** One journal row as the screen shows it. */
data class JournalItem(
    val id: Long,
    val tool: String,
    val outcome: JournalOutcome,
    val summary: String,
    val detail: String,
    /** Calendar days between the entry and today, in the device's time zone; 0 is today. */
    val daysAgo: Int,
)

data class JournalUiState(val items: List<JournalItem> = emptyList(), val loaded: Boolean = false)

/** The journal screen (S10): the last 21 days of tool activity, newest first. Reading purges the older entries. */
class JournalViewModel(private val journal: Journal, private val clock: Clock) : ViewModel() {
    private val _state = MutableStateFlow(JournalUiState())
    val state: StateFlow<JournalUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch { refresh() }
    }

    suspend fun refresh() {
        val today = LocalDate.now(clock)
        val items = journal.entries().map {
            val day = it.at.atZone(clock.zone).toLocalDate()
            JournalItem(
                id = it.id,
                tool = it.tool,
                outcome = it.outcome,
                summary = it.summary,
                detail = it.detail,
                daysAgo = ChronoUnit.DAYS.between(day, today).toInt().coerceAtLeast(0),
            )
        }
        _state.value = JournalUiState(items, loaded = true)
    }
}
