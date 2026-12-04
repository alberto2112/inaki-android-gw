package dev.inaki.app.ui.sessions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.inaki.app.R
import dev.inaki.app.ui.servers.ServerView

/** Mockup "NuevaSesion": pick a server's agent and whether the session is persistent or ephemeral. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewSessionSheet(
    targets: List<ServerView>,
    onCreate: (serverId: String, agentId: String, ephemeral: Boolean) -> Unit,
    onDismiss: () -> Unit,
    initiallyEphemeral: Boolean = false,
) {
    var ephemeral by rememberSaveable { mutableStateOf(initiallyEphemeral) }
    // "serverId/agentId" of the chosen agent; the first one by default.
    var chosen by rememberSaveable(targets) {
        mutableStateOf(targets.firstOrNull()?.let { "${it.server.id}/${it.agents.first().id}" })
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.new_session), style = MaterialTheme.typography.titleLarge)
            if (targets.isEmpty()) {
                Text(stringResource(R.string.new_session_no_targets), modifier = Modifier.padding(vertical = 16.dp))
                return@Column
            }
            Text(
                stringResource(R.string.new_session_agent),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 16.dp),
            )
            targets.forEach { view ->
                if (targets.size > 1) {
                    Text(
                        view.server.alias,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
                view.agents.forEach { agent ->
                    val key = "${view.server.id}/${agent.id}"
                    Row(
                        Modifier.fillMaxWidth().clickable { chosen = key },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = chosen == key, onClick = { chosen = key })
                        Column {
                            Text(agent.name)
                            agent.description?.takeIf { it.isNotBlank() }?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            Text(
                stringResource(R.string.new_session_kind),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 16.dp),
            )
            KindOption(R.string.new_session_persistent, R.string.new_session_persistent_body, selected = !ephemeral) { ephemeral = false }
            KindOption(R.string.new_session_ephemeral, R.string.new_session_ephemeral_body, selected = ephemeral) { ephemeral = true }
            Button(
                onClick = {
                    val (serverId, agentId) = chosen!!.split("/", limit = 2)
                    onCreate(serverId, agentId, ephemeral)
                },
                enabled = chosen != null,
                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
            ) {
                Text(stringResource(R.string.new_session_create))
            }
        }
    }
}

@Composable
private fun KindOption(title: Int, body: Int, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onSelect).padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        RadioButton(selected = selected, onClick = onSelect)
        Column(Modifier.padding(top = 12.dp)) {
            Text(stringResource(title))
            Text(stringResource(body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
