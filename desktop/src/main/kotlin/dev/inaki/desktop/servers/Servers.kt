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
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.inaki.app.ui.servers.ServerActions
import dev.inaki.app.ui.servers.ServerFormViewModel
import dev.inaki.desktop.DesktopGraph
import kotlinx.coroutines.launch

/** The form that is open: a new server when [id] is null. */
private data class OpenForm(val id: String?, val pair: Boolean = false)

/** The servers, and the form to add, edit and pair them; [onSessions] once there are sessions to go to. */
@Composable
fun Servers(graph: DesktopGraph, onSessions: (() -> Unit)?) {
    val servers by graph.hub.servers.collectAsState()
    val scope = rememberCoroutineScope()
    var form by remember { mutableStateOf<OpenForm?>(null) }

    val open = form
    if (open != null) {
        key(open) {
            ServerForm(formViewModel(open.id, graph.serverActions), pairOnOpen = open.pair, onClose = { form = null })
        }
    } else {
        // Null until the database answers: nothing to show, and not "no servers".
        servers?.let { list ->
            ServerList(
                list,
                onSessions = onSessions,
                onAdd = { form = OpenForm(null) },
                onEdit = { form = OpenForm(it) },
                onPair = { form = OpenForm(it, pair = true) },
                onCheck = { id -> scope.launch { graph.hub.recheck(id) } },
            )
        }
    }
}

/** A form that lives as long as it is on screen. */
@Composable
private fun formViewModel(id: String?, actions: ServerActions): ServerFormViewModel {
    val store = remember { ViewModelStore() }
    DisposableEffect(store) { onDispose(store::clear) }
    return remember(store) {
        ViewModelProvider.create(store, viewModelFactory { initializer { ServerFormViewModel(id, actions) } })[ServerFormViewModel::class]
    }
}
