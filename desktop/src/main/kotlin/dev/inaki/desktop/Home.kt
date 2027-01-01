package dev.inaki.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.inaki.app.ui.chat.EphemeralChatViewModel
import dev.inaki.app.ui.instructions.SessionInstructionsViewModel
import dev.inaki.app.ui.sessions.SessionsViewModel
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.servers.ServerStatus
import dev.inaki.desktop.agents.AgentPage
import dev.inaki.desktop.agents.Avatars
import dev.inaki.desktop.agents.ExportPage
import dev.inaki.desktop.agents.LocalAvatars
import dev.inaki.desktop.artifacts.PanelWidth
import dev.inaki.desktop.audio.MiniPlayer
import dev.inaki.desktop.chat.Picking
import dev.inaki.desktop.instructions.InstructionsPage
import dev.inaki.desktop.library.Library
import dev.inaki.desktop.library.LibraryCommands
import dev.inaki.desktop.library.OpenLibrary
import dev.inaki.desktop.library.Shelf
import dev.inaki.desktop.menu.AppCommands
import dev.inaki.desktop.servers.Servers
import dev.inaki.desktop.sessions.GoTo
import dev.inaki.desktop.sessions.SessionCommands
import dev.inaki.desktop.sessions.Sessions
import dev.inaki.desktop.sessions.entry
import dev.inaki.desktop.sessions.name
import dev.inaki.desktop.settings.SettingsPage
import dev.inaki.desktop.tools.CommandQuestion
import dev.inaki.desktop.tools.JournalPage
import dev.inaki.desktop.voice.VoiceNote
import dev.inaki.desktop.voice.VoicePhase
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

private enum class Place { SESSIONS, SERVERS, LIBRARY, AGENT, EXPORT, INSTRUCTIONS, SETTINGS, JOURNAL }

/** The sessions of every server, their files, or the servers themselves; with none paired it starts on these. */
@Composable
fun Home(graph: DesktopGraph, window: MainWindow) {
    val servers by graph.hub.servers.collectAsState()
    val unsent by graph.unsent.collectAsState()
    val sessions = sessionsViewModel(graph)
    // Kept while the app is open, like what is written: another session or the servers do not lose them.
    val scope = rememberCoroutineScope()
    val picking = remember(graph) { mutableMapOf<Pair<String, String>, Picking>() }
    val voices = remember(graph) { mutableMapOf<Pair<String, String>, VoiceNote>() }
    // The turn of an ephemeral runs in its conversation: it goes on while another one is on screen.
    val ephemerals = remember(graph) { Kept(EphemeralChatViewModel::class) { (server, id): Pair<String, String> -> graph.ephemeralChat(server, id) } }
    DisposableEffect(ephemerals) { onDispose(ephemerals::clear) }
    val avatars by graph.agents.avatars.collectAsState(remember { Avatars() })
    // The agent that is open, and where it was opened from.
    var agent by remember { mutableStateOf<AgentKey?>(null) }
    var before by remember { mutableStateOf(Place.SESSIONS) }
    var beforeSettings by remember { mutableStateOf(Place.SESSIONS) }
    var beforeJournal by remember { mutableStateOf(Place.SETTINGS) }
    // A command waits for an answer: what is behind it is not to be changed.
    val asked = { graph.tools?.asking?.value.orEmpty().isNotEmpty() }
    // What is written in them is not lost when a message is gone to: only leaving them does.
    var instructed by remember { mutableStateOf<Pair<String, String>?>(null) }
    val instructions = remember(graph) { Kept(SessionInstructionsViewModel::class) { (server, id): Pair<String, String> -> graph.instructions(server, id) } }
    DisposableEffect(instructions) { onDispose(instructions::clear) }
    val panel = remember { PanelWidth() }
    var chosen by remember { mutableStateOf<Pair<String, String>?>(null) }
    var place by remember { mutableStateOf<Place?>(null) }
    var goTo by remember { mutableStateOf<GoTo?>(null) }
    // A server, or instructions, being written are not to be lost for a key.
    var writing by remember { mutableStateOf(false) }
    val commands = remember(graph) {
        SessionCommands(
            sessions,
            chosen = { chosen },
            onChoose = { chosen = it },
            mayShow = { !writing && !asked() && graph.hub.servers.value.orEmpty().any { it.server.pairing != null } },
            onShow = { place = Place.SESSIONS },
        )
    }
    // Kept once left, to come back to it from a message.
    var shelf by remember { mutableStateOf<Shelf?>(null) }
    val library = shelf?.let { on -> rememberViewModel(on) { graph.libraries.open(on) }.let { remember(it) { OpenLibrary(on, it) } } }
    LaunchedEffect(library) { library?.let { graph.libraries.follow(it.viewModel) } }
    val currentLibrary by rememberUpdatedState(library)
    val libraryCommands = remember(graph) {
        LibraryCommands(
            mayOpen = { commands.canShow && !(place == Place.LIBRARY && shelf?.session == null) },
            open = {
                val left = currentLibrary?.takeIf { it.shelf.session == null }?.viewModel?.state?.value?.serverId
                // Its server may have been removed since.
                val there = left != null && graph.hub.servers.value.orEmpty().any { it.server.id == left && it.server.pairing != null }
                if (!there) shelf = sessions.state.value.libraryServer?.let { Shelf(it, null) }
                if (shelf != null) place = Place.LIBRARY
            },
            openOf = { (server, session) ->
                if (shelf?.server != server || shelf?.session != session) shelf = Shelf(server, session)
                place = Place.LIBRARY
            },
            onScreen = { place == Place.LIBRARY },
        )
    }
    val openInstructions = { session: Pair<String, String> ->
        instructed = session
        place = Place.INSTRUCTIONS
    }
    val openAgent = { key: AgentKey ->
        before = place ?: Place.SESSIONS
        agent = key
        place = Place.AGENT
    }
    val openSettings = {
        // Not from the journal, which may have been opened from here.
        if (place != Place.JOURNAL) beforeSettings = place ?: Place.SESSIONS
        place = Place.SETTINGS
    }
    val openJournal = {
        beforeJournal = place ?: Place.SETTINGS
        place = Place.JOURNAL
    }
    DisposableEffect(commands) {
        window.commands = AppCommands(
            commands, libraryCommands, graph.audio,
            canShowServers = { place != Place.SERVERS && commands.canShow },
            onServers = { place = Place.SERVERS },
            // Also before there is a server.
            canShowSettings = { place != null && place != Place.SETTINGS && !writing && !asked() && commands.nothingAsked },
            onSettings = openSettings,
            onInstructions = openInstructions,
        )
        onDispose { window.commands = null }
    }
    LaunchedEffect(graph) {
        val loaded = graph.hub.servers.first { it != null }.orEmpty()
        place = if (loaded.any { it.server.pairing != null }) Place.SESSIONS else Place.SERVERS
    }
    LaunchedEffect(graph) { graph.hub.refreshAll() }
    LaunchedEffect(graph) { graph.follow() }
    LaunchedEffect(graph) {
        window.wanted.filterNotNull().collect {
            place = Place.SESSIONS
            chosen = it
            goTo = GoTo(it, message = null)
            window.sessionShown(it)
        }
    }
    // Nobody goes on recording with the window closed.
    DisposableEffect(window) {
        window.onHide = { voices.values.filter { it.phase != VoicePhase.IDLE }.forEach(VoiceNote::leave) }
        onDispose { window.onHide = {} }
    }

    graph.tools?.let { CommandQuestion(it) }
    CompositionLocalProvider(LocalAvatars provides avatars) { Column(Modifier.fillMaxSize()) {
        MiniPlayer(graph.audio, onOpen = {
            val session = it.chat.serverId to it.chat.sessionId
            place = Place.SESSIONS
            chosen = session
            goTo = GoTo(session, it.messageId)
        })
        Box(Modifier.weight(1f)) {
            when (place) {
                null -> Unit
                Place.SESSIONS -> Sessions(
                    sessions,
                    servers.orEmpty(),
                    unsent,
                    graph::chat,
                    ephemerals::get,
                    graph.audio,
                    picking = { picking.getOrPut(it) { Picking(scope) } },
                    voice = { voices.getOrPut(it, graph::voiceNote) },
                    panel,
                    graph.listWidth,
                    chosen,
                    onChoose = { chosen = it },
                    goTo,
                    onGone = { goTo = null },
                    onServers = { place = Place.SERVERS },
                    onReconnect = graph::reconnect,
                    commands,
                    libraryCommands,
                    onSettings = openSettings,
                    onAgent = openAgent,
                    onInstructions = openInstructions,
                )
                Place.LIBRARY -> library?.let { open ->
                    Library(
                        open,
                        online = { server -> servers.orEmpty().none { it.server.id == server && it.status == ServerStatus.OFFLINE } },
                        panel,
                        graph.libraries::unpack,
                        libraryCommands,
                        onCovered = { commands.covered = it },
                        onBack = { place = Place.SESSIONS },
                        onGoTo = { server, file ->
                            val session = server to file.sessionId
                            place = Place.SESSIONS
                            chosen = session
                            goTo = GoTo(session, file.messageId)
                        },
                    )
                }
                Place.SERVERS -> Servers(
                    graph,
                    onSessions = { place = Place.SESSIONS }.takeIf { servers.orEmpty().any { it.server.pairing != null } },
                    onWriting = { writing = it },
                    onAgent = openAgent,
                )
                Place.AGENT, Place.EXPORT -> agent?.let { key ->
                    val open = rememberViewModel(key) { graph.agents.open(key) }
                    if (place == Place.AGENT) {
                        AgentPage(open, graph.tools, onBack = { place = before }, onExport = { place = Place.EXPORT }, onJournal = openJournal)
                    } else {
                        ExportPage(
                            rememberViewModel(key) { graph.agents.export(key) },
                            open.state.collectAsState().value?.info?.name.orEmpty(),
                            onBack = { place = Place.AGENT },
                            onSent = { inbox ->
                                val session = key.serverId to inbox
                                place = Place.SESSIONS
                                chosen = session
                                goTo = GoTo(session, message = null)
                            },
                        )
                    }
                }
                Place.SETTINGS -> SettingsPage(graph.settings, onJournal = openJournal.takeIf { graph.tools != null }, onBack = { place = beforeSettings })
                Place.JOURNAL -> graph.tools?.let { tools -> JournalPage(rememberViewModel(tools) { tools.journal() }, onBack = { place = beforeJournal }) }
                Place.INSTRUCTIONS -> instructed?.let { session ->
                    val shown = sessions.state.collectAsState().value.entry(session)
                    InstructionsPage(
                        // With nothing unsaved they are read again: they may have changed on the phone.
                        remember(session) { instructions.unless(session) { !it.state.value.dirty } },
                        shown?.name().orEmpty(),
                        onChanged = { writing = it },
                        onLeave = {
                            instructions.letGo(session)
                            place = Place.SESSIONS
                        },
                    )
                }
            }
        }
    } }
}

/** Lives as long as the window, so going to the servers and back keeps the search. */
@Composable
private fun sessionsViewModel(graph: DesktopGraph): SessionsViewModel = rememberViewModel(graph) {
    SessionsViewModel(
        servers = graph.hub.servers,
        sessions = graph.sessions.observe(),
        refreshAll = graph.hub::refreshAll,
        createSession = graph.sessions::create,
        ephemerals = graph.ephemerals.observe(),
        newEphemeral = graph::newEphemeral,
        renameSession = graph.sessions::rename,
        setUnread = graph.sessions::setUnread,
        pendingUnreads = graph.sessions.observePendingUnreads(),
        grouping = graph.settings.grouping,
        serverOrder = graph.settings.serverOrder,
        saveServerOrder = graph.settings::setServerOrder,
        agentOrder = graph.settings.agentOrder,
        saveAgentOrder = graph.settings::setAgentOrder,
        lastMessagePreview = graph.settings.lastMessage,
        lastMessages = graph.lastMessages,
        lastEphemeralMessages = graph.lastEphemeralMessages,
        libraryServer = graph.libraries.lastServer,
        folders = graph.folders,
        readFoldersHidden = graph.settings.readFoldersHidden,
        saveReadFoldersHidden = graph.settings::setReadFoldersHidden,
    )
}
