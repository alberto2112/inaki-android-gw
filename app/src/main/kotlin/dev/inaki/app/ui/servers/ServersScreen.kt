package dev.inaki.app.ui.servers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.inaki.app.R
import dev.inaki.app.ui.common.StatusChip
import dev.inaki.app.ui.common.label
import dev.inaki.app.ui.common.tone
import dev.inaki.core.servers.ServerStatus

/** Mockup "Servidores": one card per loaded server. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServersScreen(
    servers: List<ServerView>,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onPair: (String) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.servers_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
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
                ServerCard(view, onEdit = { onEdit(view.server.id) }, onPair = { onPair(view.server.id) })
            }
        }
    }
}

@Composable
private fun ServerCard(view: ServerView, onEdit: () -> Unit, onPair: () -> Unit) {
    ElevatedCard(onClick = onEdit, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ServerAvatarOf(view.server.id, view.server.alias, 40.dp)
                Column(Modifier.weight(1f)) {
                    Text(view.server.alias, style = MaterialTheme.typography.titleMedium)
                    Text(
                        view.server.url + (view.server.port?.let { ":$it" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StatusChip(view.status.label(), view.status.tone())
            }
            view.server.pairing?.let {
                Text(stringResource(R.string.server_paired_as, it.user.name, it.user.role), style = MaterialTheme.typography.bodyMedium)
            }
            when (view.status) {
                ServerStatus.KEY_CHANGED -> Help(R.string.server_key_changed_help)
                ServerStatus.REVOKED -> Help(R.string.server_revoked_help)
                else -> Unit
            }
            if (view.agents.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    view.agents.forEach { SuggestionChip(onClick = {}, label = { Text(it.name) }) }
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

@Composable
private fun Help(text: Int) {
    Text(stringResource(text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}
