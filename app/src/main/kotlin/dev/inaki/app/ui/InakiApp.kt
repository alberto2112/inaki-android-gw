package dev.inaki.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dev.inaki.app.AppGraph
import dev.inaki.app.R
import dev.inaki.app.ui.chat.ChatScreen
import dev.inaki.app.ui.chat.ChatViewModel
import dev.inaki.app.ui.chat.EphemeralChatScreen
import dev.inaki.app.ui.chat.EphemeralChatViewModel
import dev.inaki.app.ui.chat.LiveEphemeralSource
import dev.inaki.app.ui.chat.LiveChatSource
import dev.inaki.app.ui.servers.ServerFormScreen
import dev.inaki.app.ui.servers.ServerFormViewModel
import dev.inaki.app.ui.servers.ServersScreen
import dev.inaki.app.ui.sessions.SessionsScreen
import dev.inaki.app.ui.sessions.SessionsViewModel
import dev.inaki.app.ui.welcome.WelcomeScreen
import kotlinx.serialization.Serializable

@Serializable
private data object SessionsRoute

@Serializable
private data object ServersRoute

@Serializable
private data class ServerFormRoute(val serverId: String? = null, val scan: Boolean = false, val pair: Boolean = false)

@Serializable
private data class ChatRoute(val serverId: String, val sessionId: String, val title: String? = null)

@Serializable
private data class EphemeralRoute(val serverId: String, val ephId: String)

@Composable
fun InakiApp(graph: AppGraph) {
    val nav = rememberNavController()
    val servers by graph.hub.servers.collectAsStateWithLifecycle()

    // Ask every server once per start; the sessions screen refreshes again on pull.
    LaunchedEffect(graph) { graph.hub.refreshAll() }

    NavHost(nav, startDestination = SessionsRoute) {
        composable<SessionsRoute> {
            when {
                servers == null -> Loading()
                servers!!.isEmpty() -> WelcomeScreen(
                    dataWasLost = graph.dataWasLost,
                    onScan = { nav.navigate(ServerFormRoute(scan = true)) },
                    onPaste = { nav.navigate(ServerFormRoute()) },
                )
                else -> {
                    val viewModel = viewModel {
                        SessionsViewModel(
                            graph.hub.servers,
                            graph.sessions.observe(),
                            graph.hub::refreshAll,
                            graph.sessions::create,
                            graph.ephemerals.observe(),
                            graph::newEphemeral,
                        )
                    }
                    SessionsScreen(
                        viewModel = viewModel,
                        onOpen = { serverId, sessionId, title -> nav.navigate(ChatRoute(serverId, sessionId, title)) },
                        onOpenEphemeral = { serverId, ephId -> nav.navigate(EphemeralRoute(serverId, ephId)) },
                        onServers = { nav.navigate(ServersRoute) },
                    )
                }
            }
        }
        composable<ServersRoute> {
            ServersScreen(
                servers = servers.orEmpty(),
                onBack = { nav.popBackStack() },
                onAdd = { nav.navigate(ServerFormRoute()) },
                onEdit = { id -> nav.navigate(ServerFormRoute(serverId = id)) },
                onPair = { id -> nav.navigate(ServerFormRoute(serverId = id, pair = true)) },
            )
        }
        composable<ServerFormRoute> { entry ->
            val route = entry.toRoute<ServerFormRoute>()
            val viewModel = viewModel { ServerFormViewModel(route.serverId, graph.serverActions) }
            ServerFormScreen(
                viewModel = viewModel,
                scanOnOpen = route.scan,
                pairOnOpen = route.pair,
                onBack = { nav.popBackStack() },
                onDone = { nav.popBackStack() },
            )
        }
        composable<ChatRoute> { entry ->
            val route = entry.toRoute<ChatRoute>()
            val viewModel = viewModel {
                val source = LiveChatSource(
                    serverId = route.serverId,
                    sessionId = route.sessionId,
                    servers = graph.servers,
                    manager = graph.manager,
                    cached = graph.sessions.observe(),
                    updates = graph.live.updates,
                    outbox = graph.outbox,
                    scheduleOutbox = graph.scheduleOutbox,
                )
                ChatViewModel(route.title, source)
            }
            val cached by graph.sessions.observe().collectAsStateWithLifecycle(emptyList())
            val session = cached.firstOrNull { it.serverId == route.serverId && it.session.id == route.sessionId }?.session
            val view = servers.orEmpty().firstOrNull { it.server.id == route.serverId }
            val agentId = session?.agentId
            val agentName = view?.agents?.firstOrNull { it.id == agentId }?.name ?: agentId ?: stringResource(R.string.app_name)
            ChatScreen(
                viewModel = viewModel,
                agentName = agentName,
                kindLabel = stringResource(if (session?.isInbox == true) R.string.chat_kind_inbox else R.string.chat_kind_persistent),
                untitled = stringResource(if (session?.isInbox == true) R.string.inbox_title else R.string.session_untitled),
                onBack = { nav.popBackStack() },
                onDeleted = { nav.popBackStack(SessionsRoute, inclusive = false) },
            )
        }
        composable<EphemeralRoute> { entry ->
            val route = entry.toRoute<EphemeralRoute>()
            val viewModel = viewModel {
                EphemeralChatViewModel(
                    LiveEphemeralSource(route.serverId, route.ephId, graph.servers, graph.manager, graph.ephemerals, graph.online),
                )
            }
            val ephemerals by graph.ephemerals.observe().collectAsStateWithLifecycle(emptyList())
            val agentId = ephemerals.firstOrNull { it.serverId == route.serverId && it.ephId == route.ephId }?.agentId
            val view = servers.orEmpty().firstOrNull { it.server.id == route.serverId }
            val agentName = view?.agents?.firstOrNull { it.id == agentId }?.name ?: agentId ?: stringResource(R.string.app_name)
            EphemeralChatScreen(
                viewModel = viewModel,
                agentName = agentName,
                onBack = { nav.popBackStack() },
                onClosed = { nav.popBackStack(SessionsRoute, inclusive = false) },
            )
        }
    }
}

@Composable
fun Loading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}
