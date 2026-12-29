package dev.inaki.desktop.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.inaki.core.servers.ServerStatus
import dev.inaki.desktop.resources.*
import dev.inaki.desktop.servers.label
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/** The server of a conversation: its name, and how it answered last. */
internal data class Connection(val server: String, val status: ServerStatus?)

/** Says why nothing moves in this conversation, what happens to what is written meanwhile, and what to do. */
@Composable
internal fun ConnectionNotice(connection: Connection, onServers: () -> Unit, onReconnect: () -> Unit) {
    val status = connection.status
    var lasting by remember(status) { mutableStateOf(false) }
    LaunchedEffect(status) {
        // Most cuts are over before anyone could read about them.
        if (status == ServerStatus.OFFLINE) delay(SHORT_CUT_MS)
        lasting = true
    }
    val offline = status == ServerStatus.OFFLINE
    if (!lasting || status == null || status == ServerStatus.ONLINE) return
    Surface(
        Modifier.fillMaxWidth(),
        color = if (offline) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.errorContainer,
    ) {
        Row(
            Modifier.padding(start = 24.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                if (offline) stringResource(Res.string.chat_offline, connection.server)
                else stringResource(Res.string.chat_shut_out, connection.server, stringResource(status.label())),
                Modifier.weight(1f).padding(vertical = 12.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = if (offline) onReconnect else onServers) {
                Text(stringResource(if (offline) Res.string.chat_try_now else Res.string.servers_title))
            }
        }
    }
}

private const val SHORT_CUT_MS = 2_000L
