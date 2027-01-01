package dev.inaki.app.ui

import android.annotation.SuppressLint
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import dev.inaki.app.ui.agents.agentInfo
import dev.inaki.app.ui.agents.isOperator
import dev.inaki.app.ui.agents.AgentNotificationSound
import dev.inaki.app.ui.agents.AgentScreen
import dev.inaki.app.ui.agents.AgentViewModel
import dev.inaki.app.ui.agents.AvatarError
import dev.inaki.app.ui.agents.LocalAgentAvatarFiles
import kotlinx.coroutines.flow.distinctUntilChanged
import dev.inaki.app.ui.agents.LocalAgentAvatars
import dev.inaki.core.devicetools.AgentKey
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.toRoute
import dev.inaki.app.AppGraph
import dev.inaki.app.R
import dev.inaki.app.ui.player.MiniPlayerHost
import dev.inaki.app.data.view.FolderStyle
import dev.inaki.app.data.view.ListStyle
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import dev.inaki.app.ui.agents.ExportScreen
import dev.inaki.app.ui.agents.ExportViewModel
import dev.inaki.app.ui.agents.LiveBackupExport
import dev.inaki.app.ui.chat.AutoPlayViewModel
import dev.inaki.app.ui.chat.ChatScreen
import dev.inaki.app.ui.chat.MessageMenuHost
import dev.inaki.app.ui.chat.ContentFileSaver
import dev.inaki.app.ui.chat.ContentPickedFiles
import dev.inaki.app.ui.chat.ChatViewModel
import dev.inaki.app.ui.artifact.artifactStore
import dev.inaki.app.ui.chat.EphemeralChatScreen
import dev.inaki.app.ui.chat.EphemeralChatViewModel
import dev.inaki.app.ui.chat.LiveEphemeralSource
import dev.inaki.app.ui.chat.LiveChatSource
import dev.inaki.app.ui.instructions.SessionInstructionsScreen
import dev.inaki.app.ui.library.LibraryScreen
import dev.inaki.app.ui.library.LibraryViewModel
import dev.inaki.app.ui.library.LiveLibrarySource
import dev.inaki.app.ui.instructions.SessionInstructionsViewModel
import dev.inaki.app.ui.servers.DevicesScreen
import dev.inaki.app.ui.servers.LiveOwnDevices
import dev.inaki.app.ui.servers.OwnDevicesViewModel
import dev.inaki.app.ui.servers.ServerFormScreen
import dev.inaki.app.ui.servers.ServerFormViewModel
import dev.inaki.app.ui.servers.ServersScreen
import dev.inaki.app.ui.sessions.SessionsScreen
import dev.inaki.app.ui.sessions.SessionsViewModel
import dev.inaki.app.ui.devicetools.ConfirmationHost
import dev.inaki.app.ui.journal.JournalScreen
import dev.inaki.app.ui.journal.JournalViewModel
import android.app.Activity
import dev.inaki.app.ui.settings.AppLanguage
import dev.inaki.app.ui.settings.DeviceToolsScreen
import dev.inaki.app.ui.settings.DeviceToolsViewModel
import dev.inaki.app.ui.settings.LockControl
import dev.inaki.app.ui.settings.PermissionState
import dev.inaki.app.ui.settings.DeviceNameSetting
import dev.inaki.app.ui.settings.SettingsScreen
import dev.inaki.app.ui.settings.StorageSettings
import dev.inaki.app.data.media.MediaCacheLimit
import dev.inaki.app.ui.share.ShareScreen
import dev.inaki.app.ui.share.ShareTarget
import dev.inaki.app.ui.share.ShareViewModel
import dev.inaki.app.ui.share.SharedContent
import dev.inaki.app.notifications.ChatToOpen
import dev.inaki.app.ui.welcome.WelcomeScreen
import java.time.Clock
import kotlinx.serialization.Serializable

@Serializable
internal data object SessionsRoute

@Serializable
private data object ServersRoute

@Serializable
private data class ServerFormRoute(val serverId: String? = null, val scan: Boolean = false, val pair: Boolean = false)

/** The person's devices on a server (remove-devices S1). */
@Serializable
private data class OwnDevicesRoute(val serverId: String)

@Serializable
internal data class ChatRoute(val serverId: String, val sessionId: String, val title: String? = null, val focus: Long? = null)

/** Saved-state key a chat already open is told to show a message through ("Ir al mensaje"). */
private const val FOCUS_MESSAGE = "focus-message"

/** The media library of [serverId]; locked to [sessionId] (its chat's files) when there is one. */
@Serializable
private data class LibraryRoute(val serverId: String, val sessionId: String? = null, val title: String? = null)

@Serializable
private data class InstructionsRoute(val serverId: String, val sessionId: String, val title: String)

@Serializable
internal data class EphemeralRoute(val serverId: String, val ephId: String)

@Serializable
private data object ShareRoute

@Serializable
private data object SettingsRoute

@Serializable
private data object DeviceToolsRoute

@Serializable
private data object JournalRoute

/** One agent of one server (per-agent-device-tools S13). */
@Serializable
private data class AgentRoute(val serverId: String, val agentId: String)

/** What to copy from a server, opened from one agent's screen (backup-export-screen S1). */
@Serializable
private data class ExportRoute(val serverId: String, val agentId: String)

/**
 * [share] is what another app shared with this one (S12), until it is sent or dismissed:
 * [onShareHandled] says it was handed to a chat, [onShareClosed] that the person gave up.
 */
@Composable
fun InakiApp(
    graph: AppGraph,
    lock: LockControl? = null,
    share: SharedContent? = null,
    onShareHandled: () -> Unit = {},
    onShareClosed: () -> Unit = {},
    openChat: ChatToOpen? = null,
    onOpenChatHandled: () -> Unit = {},
) {
    val nav = rememberNavController()
    val servers by graph.hub.servers.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resolver = context.contentResolver

    // Ask every server once per start; the sessions screen refreshes again on pull.
    LaunchedEffect(graph) { graph.hub.refreshAll() }

    // A share opens the picker over the sessions, once there is a server to send it to.
    val canShare = share != null && !share.isEmpty && !servers.isNullOrEmpty()
    LaunchedEffect(share, canShare) { if (canShare) nav.navigate(ShareRoute) { launchSingleTop = true } }

    // A tapped message notification opens its chat over the sessions.
    LaunchedEffect(openChat) {
        openChat?.let {
            nav.openConversation(ChatRoute(it.serverId, it.sessionId, it.title))
            onOpenChatHandled()
        }
    }

    // The SMS confirmation the agent asked for, while the app is on screen (S9).
    ConfirmationHost(graph.confirmations)

    // "Ir al mensaje" of the media library (media-library S8): the one place a file's message is opened.
    // The chat opens on the message (scrolled to and highlighted). A library opened from that chat pops
    // back to it and tells it, so no second copy of the chat is stacked.
    fun openMessage(serverId: String, sessionId: String, messageId: Long?, title: String?) {
        // No public API lists the whole back stack; the nearest chat may sit below other screens.
        @SuppressLint("RestrictedApi")
        val stack = nav.currentBackStack.value
        val chats = stack.map { entry ->
            if (entry.destination.hasRoute<ChatRoute>()) entry.toRoute<ChatRoute>().let { it.serverId to it.sessionId } else null
        }
        val existing = chatToReturnTo(chats, serverId, sessionId)?.let { stack[it] }
        if (existing == null) {
            nav.openConversation(ChatRoute(serverId, sessionId, title, focus = messageId))
        } else {
            if (messageId != null) existing.savedStateHandle[FOCUS_MESSAGE] = messageId
            nav.popBackStack(existing.destination.id, inclusive = false)
        }
    }

    val avatarsFlow = remember(graph) { graph.avatars.observe() }
    val avatars by avatarsFlow.collectAsStateWithLifecycle(emptyMap())

    val avatarFiles by graph.agentAvatarFiles.files.collectAsStateWithLifecycle()

    CompositionLocalProvider(LocalAgentAvatars provides avatars, LocalAgentAvatarFiles provides avatarFiles) {
    // Over every screen, always at the same place: what plays, to pause it or stop it from anywhere.
    val sidePlayer by graph.audioSettings.sidePlayer.collectAsStateWithLifecycle(null)
    val sidePlayerHeight by graph.audioSettings.sidePlayerHeight.collectAsStateWithLifecycle(null)
    val playerScope = rememberCoroutineScope()
    // Outlives the Servers screen, so leaving it does not leave a server stuck "checking".
    val checkScope = rememberCoroutineScope()
    val top by nav.currentBackStackEntryAsState()
    MiniPlayerHost(
        player = graph.audioPlayer,
        sideTab = sidePlayer,
        sideHeight = sidePlayerHeight,
        onSideHeight = { height -> playerScope.launch { graph.audioSettings.setSidePlayerHeight(height) } },
        ephemeral = top?.destination?.hasRoute<EphemeralRoute>() == true,
        onOpen = { openMessage(it.chat.serverId, it.chat.sessionId, it.messageId, it.chat.title) },
    ) {
    NavHost(
        nav,
        startDestination = SessionsRoute,
        popEnterTransition = { popEnter() },
        popExitTransition = { popExit() },
        predictivePopEnterTransition = { gesturePopEnter() },
        predictivePopExitTransition = { gesturePopExit() },
    ) {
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
                            graph.sessions::rename,
                            graph.sessions::setUnread,
                            graph.sessions.observePendingUnreads(),
                            graph.viewSettings.sessionGrouping,
                            graph.viewSettings.serverOrder,
                            graph.viewSettings::setServerOrder,
                            graph.viewSettings.agentOrder,
                            graph.viewSettings::setAgentOrder,
                            graph.viewSettings.lastMessagePreview,
                            graph.messages.observeLast(),
                            graph.ephemerals.observeLast(),
                            graph.viewSettings.libraryServer,
                            graph.folders,
                            graph.smsListening.observe(),
                            graph.smsListening::renew,
                            graph.viewSettings.readFoldersHidden,
                            graph.viewSettings::setReadFoldersHidden,
                        )
                    }
                    val listStyle by graph.viewSettings.listStyle.collectAsStateWithLifecycle(ListStyle.CARDS)
                    val folderStyle by graph.viewSettings.folderStyle.collectAsStateWithLifecycle(FolderStyle.THREAD)
                    SessionsScreen(
                        viewModel = viewModel,
                        listStyle = listStyle,
                        folderStyle = folderStyle,
                        onOpen = { serverId, sessionId, title -> nav.openConversation(ChatRoute(serverId, sessionId, title)) },
                        onOpenEphemeral = { serverId, ephId -> nav.openConversation(EphemeralRoute(serverId, ephId)) },
                        onServers = { nav.navigate(ServersRoute) },
                        onSettings = lock?.let { { nav.navigate(SettingsRoute) } },
                        onLibrary = { serverId -> nav.navigate(LibraryRoute(serverId)) },
                        onOpenServer = { serverId -> nav.navigate(ServerFormRoute(serverId = serverId)) },
                        onOpenAgent = { key -> nav.navigate(AgentRoute(key.serverId, key.agentId)) },
                    )
                }
            }
        }
        composable<SettingsRoute> { entry ->
            lock?.let {
                val grouping by graph.viewSettings.sessionGrouping.collectAsStateWithLifecycle(null)
                val lastMessage by graph.viewSettings.lastMessagePreview.collectAsStateWithLifecycle(null)
                val scope = rememberCoroutineScope()
                val mediaLimit by graph.mediaSettings.limit.collectAsStateWithLifecycle(MediaCacheLimit.DEFAULT)
                val mediaUsage by graph.mediaCache.usage.collectAsStateWithLifecycle()
                val cascade by graph.audioSettings.cascade.collectAsStateWithLifecycle(null)
                val discreetAutoPlay by graph.audioSettings.discreetAutoPlay.collectAsStateWithLifecycle(null)
                val sounds by graph.notificationSounds.sounds.collectAsStateWithLifecycle(null)
                SettingsScreen(
                    lock = it,
                    onBack = { nav.leave(entry) },
                    onOpenDeviceTools = { nav.navigate(DeviceToolsRoute) },
                    grouping = grouping,
                    lastMessagePreview = lastMessage,
                    onLastMessagePreview = { on -> scope.launch { graph.viewSettings.setLastMessagePreview(on) } },
                    listStyle = graph.viewSettings.listStyle.collectAsStateWithLifecycle(null).value,
                    onListStyle = { style -> scope.launch { graph.viewSettings.setListStyle(style) } },
                    folderStyle = graph.viewSettings.folderStyle.collectAsStateWithLifecycle(null).value,
                    onFolderStyle = { style -> scope.launch { graph.viewSettings.setFolderStyle(style) } },
                    onGrouping = { option -> scope.launch { graph.viewSettings.setSessionGrouping(option) } },
                    storage = StorageSettings(
                        limit = mediaLimit,
                        usageBytes = mediaUsage,
                        onLimit = { limit -> scope.launch { graph.mediaSettings.setLimit(limit) } },
                        onClear = { scope.launch { graph.mediaCache.clear() } },
                    ),
                    audioCascade = cascade,
                    onAudioCascade = { on -> scope.launch { graph.audioSettings.setCascade(on) } },
                    discreetAutoPlay = discreetAutoPlay,
                    onDiscreetAutoPlay = { on -> scope.launch { graph.audioSettings.setDiscreetAutoPlay(on) } },
                    sidePlayer = sidePlayer,
                    onSidePlayer = { on -> scope.launch { graph.audioSettings.setSidePlayer(on) } },
                    notificationSound = sounds?.global,
                    onNotificationSound = { sound -> scope.launch { graph.notificationSounds.setGlobal(sound) } },
                    deviceName = graph.deviceName.name.collectAsStateWithLifecycle(null).value?.let { name ->
                        DeviceNameSetting(name, graph.deviceName.own) { given -> scope.launch { graph.deviceName.set(given) } }
                    },
                    language = AppLanguage.current(context),
                    onLanguage = { tag -> (context as? Activity)?.let { act -> AppLanguage.set(act, tag) } },
                )
            }
        }
        composable<DeviceToolsRoute> { entry ->
            val viewModel = viewModel { DeviceToolsViewModel(graph.deviceToolSettings, graph.agentToolGrants.grants) }
            DeviceToolsScreen(
                viewModel,
                onBack = { nav.leave(entry) },
                onOpenJournal = { nav.navigate(JournalRoute) },
            )
        }
        composable<JournalRoute> { entry ->
            val viewModel = viewModel { JournalViewModel(graph.journal, Clock.systemDefaultZone()) }
            JournalScreen(viewModel, onBack = { nav.leave(entry) })
        }
        composable<ServersRoute> { entry ->
            val grants by graph.agentToolGrants.grants.collectAsStateWithLifecycle(emptyMap())
            val outdated by graph.deviceToolsOutdated.collectAsStateWithLifecycle()
            ServersScreen(
                servers = servers.orEmpty(),
                onBack = { nav.leave(entry) },
                onAdd = { nav.navigate(ServerFormRoute()) },
                onEdit = { id -> nav.navigate(ServerFormRoute(serverId = id)) },
                onPair = { id -> nav.navigate(ServerFormRoute(serverId = id, pair = true)) },
                onOpenJournal = { nav.navigate(JournalRoute) },
                onOpenAgent = { key -> nav.navigate(AgentRoute(key.serverId, key.agentId)) },
                grants = grants,
                outdated = outdated,
                onCheck = { id -> checkScope.launch { graph.hub.recheck(id) } },
                onOpenDevices = { id -> nav.navigate(OwnDevicesRoute(id)) },
            )
        }
        composable<OwnDevicesRoute> { entry ->
            val serverId = entry.toRoute<OwnDevicesRoute>().serverId
            val viewModel = viewModel { OwnDevicesViewModel(LiveOwnDevices(serverId, graph.servers, graph.manager)) }
            val state by viewModel.state.collectAsStateWithLifecycle()
            DevicesScreen(
                state = state,
                server = servers?.firstOrNull { it.server.id == serverId }?.server?.alias.orEmpty(),
                onBack = { nav.leave(entry) },
                onRetry = viewModel::load,
                onRemove = viewModel::remove,
            )
        }
        composable<AgentRoute> { entry ->
            val route = entry.toRoute<AgentRoute>()
            val key = AgentKey(route.serverId, route.agentId)
            val viewModel = viewModel {
                AgentViewModel(
                    key = key,
                    info = graph.hub.servers.map { it?.agentInfo(key) },
                    grants = graph.agentToolGrants,
                    phone = graph.deviceToolSettings.settings,
                    avatar = graph.avatars.observe().map { it[key] },
                    saveAvatar = graph.avatars::put,
                    outdated = graph.deviceToolsOutdated.map { key.serverId in it },
                    photo = graph.agentAvatarFiles.files.map { it[key] }.distinctUntilChanged(),
                    // The role the server last told this device (kept on the pairing, refreshed by every me()).
                    operator = graph.hub.servers.map { it?.isOperator(key.serverId) == true }.distinctUntilChanged(),
                    changePhoto = { jpeg -> AvatarError.of(graph.manager.changeAgentAvatar(key.serverId, key.agentId, jpeg)) },
                    subscriptions = graph.smsListening.observe(),
                    stopListening = { graph.smsListening.stop(it.serverId, it.sessionId) },
                )
            }
            val export = remember(key) { LiveBackupExport(key.serverId, key.agentId, graph.servers, graph.manager, graph.sessions) }
            val operator by produceState(false, key) { value = export.isOperator() }
            val sounds by graph.notificationSounds.sounds.collectAsStateWithLifecycle(null)
            val soundScope = rememberCoroutineScope()
            AgentScreen(
                key = key,
                viewModel = viewModel,
                onBack = { nav.leave(entry) },
                onOpenDeviceTools = { nav.navigate(DeviceToolsRoute) },
                confirmSharing = { onNoDeviceLock -> lock?.confirmSharing(key, onNoDeviceLock) ?: onNoDeviceLock() },
                onExport = if (operator) ({ nav.navigate(ExportRoute(key.serverId, key.agentId)) }) else null,
                notificationSound = sounds?.let { AgentNotificationSound(it.agents[key], it.global) },
                onNotificationSound = { sound -> soundScope.launch { graph.notificationSounds.setAgent(key, sound) } },
            )
        }
        composable<ExportRoute> { entry ->
            val route = entry.toRoute<ExportRoute>()
            val export = remember(route) { LiveBackupExport(route.serverId, route.agentId, graph.servers, graph.manager, graph.sessions) }
            val listed = remember(route) { graph.hub.servers.map { views -> views?.firstOrNull { it.server.id == route.serverId }?.agents.orEmpty() } }
            val viewModel = viewModel { ExportViewModel(route.agentId, listed, export::send) }
            val name = servers?.firstOrNull { it.server.id == route.serverId }?.agents?.firstOrNull { it.id == route.agentId }?.name
            val inboxTitle = stringResource(R.string.inbox_title)
            ExportScreen(
                agentName = name ?: route.agentId,
                viewModel = viewModel,
                onBack = { nav.leave(entry) },
                onSent = { inboxId ->
                    nav.openConversation(ChatRoute(route.serverId, inboxId, inboxTitle))
                },
            )
        }
        composable<ServerFormRoute> { entry ->
            val route = entry.toRoute<ServerFormRoute>()
            val viewModel = viewModel { ServerFormViewModel(route.serverId, graph.serverActions) }
            ServerFormScreen(
                viewModel = viewModel,
                scanOnOpen = route.scan,
                pairOnOpen = route.pair,
                onBack = { nav.leave(entry) },
                onDone = { nav.leave(entry) },
            )
        }
        composable<ShareRoute> {
            val content = share ?: return@composable
            val viewModel = viewModel {
                ShareViewModel(
                    content,
                    graph.hub.servers,
                    graph.sessions.observe(),
                    graph.ephemerals.observe(),
                    graph.sessions::create,
                    graph::newEphemeral,
                    graph.shares,
                )
            }
            ShareScreen(
                viewModel = viewModel,
                onClose = onShareClosed,
                onServers = { nav.navigate(ServersRoute) },
                onOpened = { target ->
                    onShareHandled()
                    val destination: Any = when (target) {
                        is ShareTarget.Ephemeral -> EphemeralRoute(target.serverId, target.ephId)
                        is ShareTarget.Session -> ChatRoute(target.serverId, target.sessionId, target.title)
                        is ShareTarget.New -> return@ShareScreen
                    }
                    nav.openConversation(destination)
                },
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
                    sender = graph.outboxSender,
                    copy = graph.messages,
                    sync = graph.sync,
                    scheduleOutbox = graph.scheduleOutbox,
                    renameSession = graph.sessions::rename,
                    setUnread = graph.sessions::setUnread,
                    pendingUnreads = graph.sessions.observePendingUnreads(),
                    editor = graph.queueEditor,
                )
                ChatViewModel(
                    route.title,
                    source,
                    player = graph.audioPlayer,
                    saver = ContentFileSaver(resolver),
                    picked = ContentPickedFiles(context),
                    draft = graph.drafts.session(route.serverId, route.sessionId),
                    media = graph.mediaCache,
                    focus = route.focus,
                    readMark = graph.readMarks.session(route.serverId, route.sessionId),
                    artifacts = artifactStore(context),
                )
            }
            val autoPlay = viewModel {
                AutoPlayViewModel(
                    serverId = route.serverId,
                    sessionId = route.sessionId,
                    store = graph.autoPlay,
                    settings = combine(graph.deviceToolSettings.settings, graph.agentToolGrants.grants, PermissionState::of),
                    enableBackground = { graph.deviceToolSettings.update { it.copy(background = true) } },
                )
            }
            // "Ir al mensaje" from a library opened over this chat: it pops back here and says which message.
            val focusRequest by entry.savedStateHandle.getStateFlow<Long?>(FOCUS_MESSAGE, null).collectAsStateWithLifecycle()
            LaunchedEffect(focusRequest) {
                focusRequest?.let {
                    viewModel.focusOn(it)
                    entry.savedStateHandle[FOCUS_MESSAGE] = null
                }
            }
            LaunchedEffect(route) {
                graph.shares.take(ShareTarget.Session(route.serverId, route.sessionId, route.title))?.let { handoff ->
                    autoPlay.messageSent()
                    viewModel.sendShared(handoff.text, handoff.files)
                }
            }
            val cached by graph.sessions.observe().collectAsStateWithLifecycle(emptyList())
            val session = cached.firstOrNull { it.serverId == route.serverId && it.session.id == route.sessionId }?.session
            val view = servers.orEmpty().firstOrNull { it.server.id == route.serverId }
            val agentId = session?.agentId
            val agentName = view?.agents?.firstOrNull { it.id == agentId }?.name ?: agentId ?: stringResource(R.string.app_name)
            val untitled = stringResource(if (session?.isInbox == true) R.string.inbox_title else R.string.session_untitled)
            val listened by remember { graph.smsListening.observe() }.collectAsStateWithLifecycle(emptyList())
            MessageMenuHost {
                ChatScreen(
                    viewModel = viewModel,
                    sms = listened.firstOrNull { it.subscription.serverId == route.serverId && it.subscription.sessionId == route.sessionId },
                    onRenewSms = { graph.smsListening.renew(route.serverId, route.sessionId) },
                    agentName = agentName,
                    kindLabel = stringResource(if (session?.isInbox == true) R.string.chat_kind_inbox else R.string.chat_kind_persistent),
                    renamable = session?.isInbox == false,
                    untitled = untitled,
                    onOpenInstructions = {
                        nav.navigate(InstructionsRoute(route.serverId, route.sessionId, session?.title ?: untitled))
                    },
                    onBack = { nav.leave(entry) },
                    onDeleted = { nav.popBackStack(SessionsRoute, inclusive = false) },
                    onOpenLibrary = { nav.navigate(LibraryRoute(route.serverId, route.sessionId, session?.title)) },
                    autoPlay = autoPlay,
                    agent = agentId?.let { AgentKey(route.serverId, it) },
                    onOpenAgent = { agentId?.let { nav.navigate(AgentRoute(route.serverId, it)) } },
                )
            }
        }
        composable<LibraryRoute> { entry ->
            val route = entry.toRoute<LibraryRoute>()
            val viewModel = viewModel {
                LibraryViewModel(
                    serverId = route.serverId,
                    lockedSession = route.sessionId,
                    source = LiveLibrarySource(graph.servers, graph.manager, graph.live.updates),
                    servers = graph.hub.servers,
                    sessions = graph.sessions.observe(),
                    media = graph.mediaCache,
                    player = graph.audioPlayer,
                    saver = ContentFileSaver(resolver),
                    rememberServer = graph.viewSettings::setLibraryServer,
                    durations = graph.mediaDurations,
                )
            }
            LibraryScreen(
                viewModel,
                onBack = { nav.leave(entry) },
                lockedTitle = route.title,
                onGoToMessage = ::openMessage,
            )
        }
        composable<InstructionsRoute> { entry ->
            val route = entry.toRoute<InstructionsRoute>()
            val viewModel = viewModel {
                SessionInstructionsViewModel(
                    read = { graph.sessions.instructions(route.serverId, route.sessionId) },
                    save = { text -> graph.sessions.setInstructions(route.serverId, route.sessionId, text) },
                )
            }
            SessionInstructionsScreen(viewModel, sessionTitle = route.title, onLeave = { nav.leave(entry) })
        }
        composable<EphemeralRoute> { entry ->
            val route = entry.toRoute<EphemeralRoute>()
            val viewModel = viewModel {
                EphemeralChatViewModel(
                    LiveEphemeralSource(route.serverId, route.ephId, graph.servers, graph.manager, graph.ephemerals, graph.online),
                    picked = ContentPickedFiles(context),
                    draft = graph.drafts.ephemeral(route.serverId, route.ephId),
                )
            }
            LaunchedEffect(route) {
                graph.shares.take(ShareTarget.Ephemeral(route.serverId, route.ephId))?.let { handoff ->
                    viewModel.sendShared(handoff.text, handoff.files)
                }
            }
            val ephemerals by graph.ephemerals.observe().collectAsStateWithLifecycle(emptyList())
            val agentId = ephemerals.firstOrNull { it.serverId == route.serverId && it.ephId == route.ephId }?.agentId
            val view = servers.orEmpty().firstOrNull { it.server.id == route.serverId }
            val agentName = view?.agents?.firstOrNull { it.id == agentId }?.name ?: agentId ?: stringResource(R.string.app_name)
            MessageMenuHost {
                EphemeralChatScreen(
                    viewModel = viewModel,
                    agentName = agentName,
                    onBack = { nav.leave(entry) },
                    onClosed = { nav.popBackStack(SessionsRoute, inclusive = false) },
                )
            }
        }
    }
    }
    }
}

@Composable
fun Loading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}
