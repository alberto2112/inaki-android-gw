package dev.inaki.desktop.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.journal.JournalItem
import dev.inaki.app.ui.journal.JournalViewModel
import dev.inaki.core.journal.JournalOutcome
import dev.inaki.desktop.PageHeader
import dev.inaki.desktop.resources.*
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** What the agents asked this computer to do, the newest first. */
@Composable
internal fun JournalPage(journal: JournalViewModel, onBack: () -> Unit) = Column(Modifier.fillMaxSize()) {
    val state by journal.state.collectAsState()
    PageHeader(stringResource(Res.string.journal_title), stringResource(Res.string.journal_hint), onBack) {}
    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        if (state.loaded && state.items.isEmpty()) {
            Text(stringResource(Res.string.journal_empty), Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            LazyColumn(Modifier.widthIn(max = 800.dp).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp)) {
                items(state.items, key = { it.id }) {
                    Entry(it)
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun Entry(item: JournalItem) = Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    val day = if (item.daysAgo == 0) stringResource(Res.string.journal_today) else pluralStringResource(Res.plurals.journal_days_ago, item.daysAgo, item.daysAgo)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(item.summary, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        val (outcome, color) = when (item.outcome) {
            JournalOutcome.DONE -> Res.string.journal_done to MaterialTheme.colorScheme.primary
            JournalOutcome.REFUSED -> Res.string.journal_refused to MaterialTheme.colorScheme.onSurfaceVariant
            JournalOutcome.FAILED -> Res.string.journal_failed to MaterialTheme.colorScheme.error
        }
        Text(stringResource(outcome), color = color, style = MaterialTheme.typography.labelLarge)
    }
    SelectionContainer {
        Text(item.detail, color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
    }
    Text(day, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
}
