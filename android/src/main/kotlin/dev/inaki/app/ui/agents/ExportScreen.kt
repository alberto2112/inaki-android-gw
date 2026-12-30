package dev.inaki.app.ui.agents

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.inaki.app.R
import dev.inaki.app.ui.player.MiniPlayerStrip
import dev.inaki.app.ui.settings.ToolCard
import dev.inaki.app.ui.settings.ToolRow
import dev.inaki.core.api.Agent

/**
 * What to copy, and the button that asks the server for it (backup-export-screen S1–S4, S7).
 * [onSent] opens the Bandeja where the reply and the copy arrive.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportScreen(agentName: String, viewModel: ExportViewModel, onBack: () -> Unit, onSent: (inboxId: String) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val choice = state.choice

    LaunchedEffect(state.sentTo) {
        state.sentTo?.let {
            viewModel.opened()
            onSent(it)
        }
    }

    Scaffold(
        topBar = { Column {
            TopAppBar(
                title = { Text(stringResource(R.string.export_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
            MiniPlayerStrip()
        } },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.export_intro, agentName),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )

            Text(stringResource(R.string.export_agents), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            ToolCard {
                ToolRow(
                    stringResource(R.string.export_all_agents),
                    stringResource(R.string.export_all_agents_detail),
                    choice.allAgents,
                    enabled = !state.sending,
                    onChange = viewModel::setAllAgents,
                )
                if (!choice.allAgents) {
                    // A listed agent, or the one this screen was opened from while the list loads.
                    val listed = state.agents.ifEmpty { choice.agents.map { Agent(it, it) } }
                    listed.forEach { agent ->
                        AgentCheckRow(agent.name, agent.id in choice.agents, enabled = !state.sending) { viewModel.setAgent(agent.id, it) }
                    }
                }
            }

            Text(stringResource(R.string.export_contents), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            ToolCard {
                ExportPart.entries.forEach { part ->
                    val (title, detail) = part.texts()
                    ToolRow(stringResource(title), stringResource(detail), part in choice.parts, enabled = !state.sending) {
                        viewModel.setPart(part, it)
                    }
                }
            }

            Text(
                stringResource(R.string.export_footer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            state.failure?.let { failure ->
                Text(failure.message(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }

            Button(
                onClick = viewModel::confirm,
                enabled = choice.ready && !state.sending,
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            ) {
                if (state.sending) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.export_sending))
                } else {
                    Text(stringResource(R.string.export_confirm))
                }
            }
        }
    }
}

@Composable
private fun AgentCheckRow(name: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Spacer(Modifier.width(12.dp))
        Text(name, style = MaterialTheme.typography.bodyLarge)
    }
}

private fun ExportPart.texts(): Pair<Int, Int> = when (this) {
    ExportPart.SUB_AGENTS -> R.string.export_sub_agents to R.string.export_sub_agents_detail
    ExportPart.EXTENSIONS -> R.string.export_extensions to R.string.export_extensions_detail
    ExportPart.DATA -> R.string.export_data to R.string.export_data_detail
    ExportPart.CONFIG -> R.string.export_config to R.string.export_config_detail
    ExportPart.WORKSPACE -> R.string.export_workspace to R.string.export_workspace_detail
}

@Composable
private fun ExportOutcome.Failed.message(): String = when (reason) {
    ExportFailure.NO_INBOX -> stringResource(R.string.export_failed_no_inbox)
    ExportFailure.NETWORK -> stringResource(R.string.export_failed_network)
    ExportFailure.SERVER -> stringResource(R.string.export_failed_server, status ?: 0)
    ExportFailure.OUTDATED -> stringResource(R.string.export_failed_outdated)
}
