package dev.inaki.app.ui.servers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.inaki.app.R
import dev.inaki.app.ui.player.MiniPlayerStrip
import dev.inaki.app.ui.agents.AgentAvatarOf
import dev.inaki.app.ui.common.StatusChip
import dev.inaki.app.ui.common.label
import dev.inaki.app.ui.common.tone
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.devicetools.AgentToolGrant
import dev.inaki.core.servers.ServerStatus

/**
 * Mockup "Servidores": one card per loaded server, for its connection only, with its agents
 * listed inside; an agent opens its own screen (per-agent-device-tools S13, design L10).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServersScreen(
    servers: List<ServerView>,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onPair: (String) -> Unit,
    onOpenJournal: () -> Unit,
    onOpenAgent: (AgentKey) -> Unit = {},
    grants: Map<AgentKey, AgentToolGrant> = emptyMap(),
    outdated: Set<String> = emptySet(),
) {
    Scaffold(
        topBar = { Column {
            TopAppBar(
                title = { Text(stringResource(R.string.servers_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                // What the agents of every server asked this phone to do.
                actions = { TextButton(onClick = onOpenJournal) { Text(stringResource(R.string.device_tools_journal)) } },
            )
            MiniPlayerStrip()
        } },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onAdd,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.servers_add)) },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        ) {
            if (servers.isEmpty()) item { Text(stringResource(R.string.servers_empty)) }
            items(servers, key = { it.server.id }) { view ->
                ServerCard(
                    view,
                    grants = grants,
                    outdated = view.server.id in outdated,
                    onEdit = { onEdit(view.server.id) },
                    onPair = { onPair(view.server.id) },
                    onOpenAgent = onOpenAgent,
                )
            }
        }
    }
}

@Composable
private fun ServerCard(
    view: ServerView,
    grants: Map<AgentKey, AgentToolGrant>,
    outdated: Boolean,
    onEdit: () -> Unit,
    onPair: () -> Unit,
    onOpenAgent: (AgentKey) -> Unit,
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(top = 16.dp, start = 16.dp, end = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ServerIcon(view.status, 40.dp)
                Column(Modifier.weight(1f)) {
                    Text(view.server.alias, style = MaterialTheme.typography.titleMedium)
                    Text(
                        view.server.url + (view.server.port?.let { ":$it" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                StatusChip(view.status.label(), view.status.tone())
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.servers_edit))
                }
            }
            Column(Modifier.padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                view.server.pairing?.let {
                    Text(stringResource(R.string.server_paired_as, it.user.name, it.user.role), style = MaterialTheme.typography.bodyMedium)
                }
                when (view.status) {
                    ServerStatus.KEY_CHANGED -> Help(R.string.server_key_changed_help)
                    ServerStatus.REVOKED -> Help(R.string.server_revoked_help)
                    else -> Unit
                }
                if (outdated) Help(R.string.servers_outdated)
            }
            if (view.agents.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(top = 8.dp, end = 8.dp))
                view.agents.forEach { agent ->
                    val key = AgentKey(view.server.id, agent.id)
                    AgentRow(key, agent.name, grants[key]?.tools?.size ?: 0, onClick = { onOpenAgent(key) })
                }
            }
            val pairLabel = when (view.status) {
                ServerStatus.UNPAIRED -> R.string.server_pair
                ServerStatus.KEY_CHANGED, ServerStatus.REVOKED -> R.string.server_pair_again
                else -> null
            }
            if (pairLabel != null) {
                TextButton(onClick = onPair) { Text(stringResource(pairLabel)) }
            }
        }
    }
}

/** One agent of the server: its avatar, how many phone tools it has on, and a way into its screen. */
@Composable
private fun AgentRow(key: AgentKey, name: String, toolsOn: Int, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AgentAvatarOf(key, name, 36.dp)
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            Text(
                if (toolsOn == 0) stringResource(R.string.servers_agent_tools_none)
                else pluralStringResource(R.plurals.servers_agent_tools, toolsOn, toolsOn),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 8.dp),
        )
    }
}

@Composable
private fun Help(text: Int) {
    Text(stringResource(text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}
