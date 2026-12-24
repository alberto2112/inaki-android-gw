package dev.inaki.app.ui.share

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.inaki.app.R
import dev.inaki.app.data.view.SessionGrouping
import dev.inaki.app.ui.player.MiniPlayerStrip
import dev.inaki.app.ui.sessions.NewSessionSheet
import dev.inaki.app.ui.sessions.newSessionLayout
import java.util.Locale

/** Mockup "Compartir": what was shared, an optional comment, where to send it, and Send. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareScreen(viewModel: ShareViewModel, onClose: () -> Unit, onOpened: (ShareTarget) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var newSheet by remember { mutableStateOf<Boolean?>(null) }

    LaunchedEffect(state.opened) { state.opened?.let(onOpened) }
    // Back gives up the share, like the close button: it goes back to the app it came from.
    BackHandler(onBack = onClose)

    Scaffold(
        topBar = { Column {
            TopAppBar(
                title = { Text(stringResource(R.string.share_title)) },
                navigationIcon = {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cancel)) }
                },
            )
            MiniPlayerStrip()
        } },
        bottomBar = {
            Button(
                onClick = viewModel::send,
                enabled = state.canSend,
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(16.dp),
            ) {
                if (state.busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.share_send))
            }
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Shared(state.content)
            if (state.tooLarge.isNotEmpty()) {
                Text(
                    stringResource(R.string.share_too_large, state.tooLarge.joinToString(", ")),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            OutlinedTextField(
                value = state.comment,
                onValueChange = viewModel::setComment,
                label = { Text(stringResource(R.string.share_comment)) },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 4,
            )
            Text(stringResource(R.string.share_to), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            val sections = state.sections
            (sections.inbox + sections.persistent).forEach { row ->
                val target = ShareTarget.Session(row.serverId, row.sessionId, row.title)
                val untitled = stringResource(if (row in sections.inbox) R.string.inbox_title else R.string.session_untitled)
                val kind = stringResource(if (row in sections.inbox) R.string.chat_kind_inbox else R.string.chat_kind_persistent)
                Destination(
                    title = row.title ?: untitled,
                    detail = listOfNotNull(row.agentName, kind, row.serverAlias).joinToString(" · "),
                    selected = state.selected == target,
                    onSelect = { viewModel.select(target) },
                )
            }
            sections.ephemeral.forEach { row ->
                val target = ShareTarget.Ephemeral(row.serverId, row.ephId)
                Destination(
                    title = row.title ?: stringResource(R.string.ephemeral_untitled),
                    detail = listOfNotNull(row.agentName, stringResource(R.string.share_kind_ephemeral), row.serverAlias).joinToString(" · "),
                    selected = state.selected == target,
                    onSelect = { viewModel.select(target) },
                )
            }
            (state.selected as? ShareTarget.New)?.let { chosen ->
                val view = state.targets.firstOrNull { it.server.id == chosen.serverId }
                val agent = view?.agents?.firstOrNull { it.id == chosen.agentId }?.name ?: chosen.agentId
                Destination(
                    title = stringResource(if (chosen.ephemeral) R.string.share_new_ephemeral else R.string.share_new_persistent),
                    detail = listOfNotNull(agent, view?.server?.alias?.takeIf { state.targets.size > 1 }).joinToString(" · "),
                    selected = true,
                    onSelect = {},
                )
            }
            if (state.createFailed) {
                Text(stringResource(R.string.share_create_failed), color = MaterialTheme.colorScheme.error)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (ephemeral in listOf(false, true)) {
                    OutlinedButton(
                        onClick = {
                            // One agent to choose from: no need to ask which.
                            val only = state.targets.singleOrNull()?.agents?.singleOrNull()
                            if (only != null) {
                                viewModel.select(ShareTarget.New(state.targets.single().server.id, only.id, ephemeral))
                            } else {
                                newSheet = ephemeral
                            }
                        },
                        enabled = state.targets.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("+ " + stringResource(if (ephemeral) R.string.share_new_ephemeral else R.string.share_new_persistent))
                    }
                }
            }
        }
    }

    newSheet?.let { ephemeral ->
        NewSessionSheet(
            layout = newSessionLayout(state.targets, SessionGrouping.NONE),
            onCreate = { serverId, agentId, chosen ->
                newSheet = null
                viewModel.select(ShareTarget.New(serverId, agentId, chosen))
            },
            onDismiss = { newSheet = null },
            initiallyEphemeral = ephemeral,
        )
    }
}

@Composable
private fun Shared(content: SharedContent) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            content.files.forEach { file ->
                Column {
                    Text(file.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val kind = stringResource(
                        when {
                            file.mime.startsWith("image/") -> R.string.share_kind_photo
                            file.mime.startsWith("video/") -> R.string.share_kind_video
                            file.mime.startsWith("audio/") -> R.string.share_kind_audio
                            else -> R.string.share_kind_file
                        },
                    )
                    Text(
                        listOfNotNull(kind, file.size?.let(::readableSize)).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            content.text?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Destination(title: String, detail: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, onClick = onSelect, role = Role.RadioButton).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

/** "2,3 MB" in the device's locale. */
private fun readableSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024))
    bytes >= 1024 -> String.format(Locale.getDefault(), "%d KB", bytes / 1024)
    else -> "$bytes B"
}
