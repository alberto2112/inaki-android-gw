package dev.inaki.desktop.servers

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.servers.ServerStatus
import dev.inaki.desktop.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** One card per server: where it is, who this computer is there, and how it answers. */
@Composable
internal fun ServerList(
    servers: List<ServerView>,
    toolsOf: (AgentKey) -> ToolCount?,
    onSessions: (() -> Unit)?,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onPair: (String) -> Unit,
    onCheck: (String) -> Unit,
    onAgent: (AgentKey) -> Unit,
    onDevices: (String) -> Unit,
) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item {
            Row(Modifier.widthIn(max = CONTENT_WIDTH).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.servers_title), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                onSessions?.let { TextButton(onClick = it) { Text(stringResource(Res.string.servers_to_sessions)) } }
                Button(onClick = onAdd) { Text(stringResource(Res.string.servers_add)) }
            }
        }
        if (servers.isEmpty()) {
            item {
                Text(
                    stringResource(Res.string.servers_empty),
                    Modifier.padding(top = 48.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(servers, key = { it.server.id }) { view ->
            val id = view.server.id
            ServerCard(view, toolsOf, onEdit = { onEdit(id) }, onPair = { onPair(id) }, onCheck = { onCheck(id) }, onAgent, onDevices = { onDevices(id) })
        }
    }
}

@Composable
private fun ServerCard(
    view: ServerView,
    toolsOf: (AgentKey) -> ToolCount?,
    onEdit: () -> Unit,
    onPair: () -> Unit,
    onCheck: () -> Unit,
    onAgent: (AgentKey) -> Unit,
    onDevices: () -> Unit,
) {
    ElevatedCard(Modifier.widthIn(max = CONTENT_WIDTH).fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    view.server.alias,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                StatusMark(view.status)
            }
            Field(Res.string.server_address, view.server.url + view.server.port?.let { ":$it" }.orEmpty())
            view.version?.let { Field(Res.string.server_version, it) }
            view.server.pairing?.let { Field(Res.string.server_paired, "${it.user.name} · ${it.user.role}") }
            if (view.agents.isNotEmpty()) {
                Text(stringResource(Res.string.servers_agents), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column {
                    view.agents.forEach {
                        val key = AgentKey(view.server.id, it.id)
                        HorizontalDivider()
                        AgentRow(key, it.name, toolsOf(key), onAgent)
                    }
                }
            }
            when (view.status) {
                ServerStatus.KEY_CHANGED -> Help(Res.string.server_key_changed_help)
                ServerStatus.REVOKED -> Help(Res.string.server_revoked_help)
                else -> Unit
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                when (view.status) {
                    ServerStatus.UNPAIRED -> TextButton(onClick = onPair) { Text(stringResource(Res.string.server_pair)) }
                    ServerStatus.KEY_CHANGED, ServerStatus.REVOKED ->
                        TextButton(onClick = onPair) { Text(stringResource(Res.string.server_pair_again)) }
                    else -> Unit
                }
                if (view.listsDevices) TextButton(onClick = onDevices) { Text(stringResource(Res.string.devices_title)) }
                if (view.server.pairing != null) {
                    TextButton(onClick = onCheck, enabled = view.status != null) { Text(stringResource(Res.string.form_test)) }
                }
                TextButton(onClick = onEdit) { Text(stringResource(Res.string.servers_edit)) }
            }
        }
    }
}

/** A dot and a word: the color never says it alone. */
@Composable
fun StatusMark(status: ServerStatus?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(8.dp).background(status.color(), CircleShape))
        Text(stringResource(status.label()), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun Field(label: StringResource, value: String) = Line(label) { SelectionContainer { Text(value, style = MaterialTheme.typography.bodyMedium) } }

@Composable
private fun Line(label: StringResource, value: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            stringResource(label),
            Modifier.width(144.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(Modifier.weight(1f)) { value() }
    }
}

@Composable
private fun Help(text: StringResource) =
    Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)

internal val CONTENT_WIDTH = 640.dp
