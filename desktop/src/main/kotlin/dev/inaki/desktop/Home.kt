package dev.inaki.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.inaki.app.ui.sessions.SessionsViewModel
import dev.inaki.desktop.servers.Servers
import dev.inaki.desktop.sessions.Sessions
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf

private enum class Place { SESSIONS, SERVERS }

/** The sessions of every server, or the servers themselves; with none paired it starts on these. */
@Composable
fun Home(graph: DesktopGraph) {
    val servers by graph.hub.servers.collectAsState()
    val sessions = sessionsViewModel(graph)
    var chosen by remember { mutableStateOf<Pair<String, String>?>(null) }
    var place by remember { mutableStateOf<Place?>(null) }
    LaunchedEffect(graph) {
        val loaded = graph.hub.servers.first { it != null }.orEmpty()
        place = if (loaded.any { it.server.pairing != null }) Place.SESSIONS else Place.SERVERS
    }
    LaunchedEffect(graph) { graph.hub.refreshAll() }
    LaunchedEffect(graph) { graph.live.run() }

    when (place) {
        null -> Unit
        Place.SESSIONS -> Sessions(sessions, chosen, onChoose = { chosen = it }, onServers = { place = Place.SERVERS })
        Place.SERVERS -> Servers(
            graph,
            onSessions = { place = Place.SESSIONS }.takeIf { servers.orEmpty().any { it.server.pairing != null } },
        )
    }
}

/** Lives as long as the window, so going to the servers and back keeps the search. */
@Composable
private fun sessionsViewModel(graph: DesktopGraph): SessionsViewModel {
    val store = remember(graph) { ViewModelStore() }
    DisposableEffect(store) { onDispose(store::clear) }
    return remember(store) {
        val factory = viewModelFactory {
            initializer {
                SessionsViewModel(
                    servers = graph.hub.servers,
                    sessions = graph.sessions.observe(),
                    refreshAll = graph.hub::refreshAll,
                    createSession = graph.sessions::create,
                    // Ephemeral sessions are not on the desktop yet: none to list, none to start.
                    ephemerals = flowOf(emptyList()),
                    newEphemeral = { _, _ -> error("No ephemeral sessions on the desktop") },
                    renameSession = graph.sessions::rename,
                    setUnread = graph.sessions::setUnread,
                    pendingUnreads = graph.sessions.observePendingUnreads(),
                )
            }
        }
        ViewModelProvider.create(store, factory)[SessionsViewModel::class]
    }
}
