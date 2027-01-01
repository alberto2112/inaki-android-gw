package dev.inaki.desktop.servers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.inaki.app.ui.servers.OwnDevicesViewModel
import dev.inaki.app.ui.servers.ServerActions
import dev.inaki.app.ui.servers.ServerFormViewModel
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.desktop.DesktopGraph
import dev.inaki.desktop.rememberViewModel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** The form that is open: a new server when [id] is null. */
private data class OpenForm(val id: String?, val pair: Boolean = false)

/** The servers, and the form to add, edit and pair them; [onSessions] once there are sessions to go to. [onWriting] tells whether one is being written. */
@Composable
fun Servers(graph: DesktopGraph, onSessions: (() -> Unit)?, onWriting: (Boolean) -> Unit, onAgent: (AgentKey) -> Unit) {
    val servers by graph.hub.servers.collectAsState()
    val scope = rememberCoroutineScope()
    var form by remember { mutableStateOf<OpenForm?>(null) }
    /** The server whose devices are on screen. */
    var devicesOf by remember { mutableStateOf<String?>(null) }

    DisposableEffect(form != null) {
        onWriting(form != null)
        onDispose { onWriting(false) }
    }

    val open = form
    val withDevices = devicesOf
    if (withDevices != null) {
        val viewModel = rememberViewModel(withDevices) { OwnDevicesViewModel(graph.devicesOn(withDevices)) }
        val state by viewModel.state.collectAsState()
        OwnDevices(
            state,
            server = servers?.firstOrNull { it.server.id == withDevices }?.server?.alias.orEmpty(),
            onBack = { devicesOf = null },
            onRetry = viewModel::load,
            onRemove = viewModel::remove,
        )
    } else if (open != null) {
        key(open) {
            ServerForm(formViewModel(open.id, graph.serverActions), pairOnOpen = open.pair, onClose = { form = null })
        }
    } else {
        // Null until the database answers: nothing to show, and not "no servers".
        servers?.let { list ->
            val counts = remember(graph) { graph.tools?.counts ?: flowOf(null) }.collectAsState(null).value
            ServerList(
                list,
                toolsOf = { counts?.invoke(it) },
                onSessions = onSessions,
                onAdd = { form = OpenForm(null) },
                onEdit = { form = OpenForm(it) },
                onPair = { form = OpenForm(it, pair = true) },
                onCheck = { id -> scope.launch { graph.hub.recheck(id) } },
                onAgent = onAgent,
                onDevices = { devicesOf = it },
            )
        }
    }
}

/** A form that lives as long as it is on screen. */
@Composable
private fun formViewModel(id: String?, actions: ServerActions): ServerFormViewModel =
    rememberViewModel(Unit) { ServerFormViewModel(id, actions) }
