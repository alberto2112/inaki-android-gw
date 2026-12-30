package dev.inaki.desktop.agents

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.agents.ExportFailure
import dev.inaki.app.ui.agents.ExportOutcome
import dev.inaki.app.ui.agents.ExportPart
import dev.inaki.app.ui.agents.ExportViewModel
import dev.inaki.core.api.Agent
import dev.inaki.desktop.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What to copy of the agents of a server. The copy arrives in the inbox [onSent] is given. */
@Composable
internal fun ExportPage(export: ExportViewModel, agent: String, onBack: () -> Unit, onSent: (inbox: String) -> Unit) {
    val state by export.state.collectAsState()
    LaunchedEffect(state.sentTo) {
        state.sentTo?.let {
            export.opened()
            onSent(it)
        }
    }
    val choice = state.choice
    Page(stringResource(Res.string.export_title), subtitle = null, onBack) {
        Text(stringResource(Res.string.export_intro, agent), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Title(Res.string.export_agents)
        Check(stringResource(Res.string.export_all_agents), stringResource(Res.string.export_all_agents_detail), choice.allAgents, !state.sending, export::setAllAgents)
        if (!choice.allAgents) {
            // While the list loads, the one this was opened from.
            state.agents.ifEmpty { choice.agents.map { Agent(it, it) } }.forEach { one ->
                Check(one.name, detail = null, one.id in choice.agents, !state.sending) { export.setAgent(one.id, it) }
            }
        }
        Title(Res.string.export_contents)
        ExportPart.entries.forEach { part ->
            val (title, detail) = part.texts()
            Check(stringResource(title), stringResource(detail), part in choice.parts, !state.sending) { export.setPart(part, it) }
        }
        Text(stringResource(Res.string.export_footer), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        state.failure?.let { Text(it.text(), color = MaterialTheme.colorScheme.error) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = export::confirm, enabled = choice.ready && !state.sending) { Text(stringResource(Res.string.export_confirm)) }
            if (state.sending) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(stringResource(Res.string.export_sending))
            }
        }
    }
}

@Composable
internal fun Title(text: StringResource) = Text(stringResource(text), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)

/** A line that is on or off: the whole of it is pressed. */
@Composable
internal fun Check(title: String, detail: String?, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, enabled = enabled, role = Role.Checkbox, onValueChange = onChange).padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Checkbox(on, onCheckedChange = null, enabled = enabled)
    Column(Modifier.weight(1f)) {
        Text(title)
        detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

private fun ExportPart.texts() = when (this) {
    ExportPart.SUB_AGENTS -> Res.string.export_sub_agents to Res.string.export_sub_agents_detail
    ExportPart.EXTENSIONS -> Res.string.export_extensions to Res.string.export_extensions_detail
    ExportPart.DATA -> Res.string.export_data to Res.string.export_data_detail
    ExportPart.CONFIG -> Res.string.export_config to Res.string.export_config_detail
    ExportPart.WORKSPACE -> Res.string.export_workspace to Res.string.export_workspace_detail
}

@Composable
private fun ExportOutcome.Failed.text() = when (reason) {
    ExportFailure.NO_INBOX -> stringResource(Res.string.export_failed_no_inbox)
    ExportFailure.NETWORK -> stringResource(Res.string.export_failed_network)
    ExportFailure.SERVER -> stringResource(Res.string.export_failed_server, status ?: 0)
    ExportFailure.OUTDATED -> stringResource(Res.string.export_failed_outdated)
}
