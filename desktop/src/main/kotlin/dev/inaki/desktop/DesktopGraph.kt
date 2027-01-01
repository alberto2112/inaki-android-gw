package dev.inaki.desktop

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.inaki.app.data.audio.DataStoreAudioSettingsStore
import dev.inaki.app.data.crypto.AesGcmCipher
import dev.inaki.app.data.crypto.DataStoreTokenVault
import dev.inaki.app.data.db.RoomAgentAvatars
import dev.inaki.app.data.db.RoomAutoPlay
import dev.inaki.app.data.db.RoomDraftStore
import dev.inaki.app.data.db.RoomEphemeralStore
import dev.inaki.app.data.db.RoomJournalStore
import dev.inaki.app.data.db.RoomMessageCache
import dev.inaki.app.data.db.RoomOutbox
import dev.inaki.app.data.db.RoomPendingRenames
import dev.inaki.app.data.db.RoomPendingUnreads
import dev.inaki.app.data.db.RoomReadMarks
import dev.inaki.app.data.db.RoomServerRepository
import dev.inaki.app.data.db.RoomFolderCopies
import dev.inaki.app.data.db.RoomSessionFolders
import dev.inaki.app.data.db.RoomSessionInstructions
import dev.inaki.app.data.db.RoomSessionStore
import dev.inaki.app.data.device.DeviceName
import dev.inaki.app.data.devicetools.DataStoreDeviceToolSettingsStore
import dev.inaki.app.data.folders.SessionFolderStore
import dev.inaki.app.data.media.DataStoreMediaCacheSettings
import dev.inaki.app.data.media.MediaCache
import dev.inaki.app.data.outbox.AttachmentVault
import dev.inaki.app.data.outbox.outboxSender
import dev.inaki.app.data.view.DataStoreViewSettingsStore
import dev.inaki.app.notifications.MessageNotifications
import dev.inaki.app.playback.AutoPlayer
import dev.inaki.app.playback.CascadePlayer
import dev.inaki.app.playback.LiveAutoPlaySource
import dev.inaki.app.playback.LiveCascadeSource
import dev.inaki.app.ui.chat.ChatViewModel
import dev.inaki.app.ui.chat.EphemeralChatViewModel
import dev.inaki.app.ui.chat.LiveChatSource
import dev.inaki.app.ui.chat.LiveEphemeralSource
import dev.inaki.app.ui.instructions.SessionInstructionsViewModel
import dev.inaki.app.ui.servers.LiveOwnDevices
import dev.inaki.app.ui.servers.ManagerActions
import dev.inaki.app.ui.servers.OwnDevicesSource
import dev.inaki.app.ui.servers.ServerActions
import dev.inaki.app.ui.servers.ServerHub
import dev.inaki.core.api.HttpErrors
import dev.inaki.core.api.Me
import dev.inaki.core.api.Message
import dev.inaki.core.artifacts.ArtifactStore
import dev.inaki.core.devicetools.CommandRunner
import dev.inaki.core.ephemeral.Ephemeral
import dev.inaki.core.ephemeral.EphemeralIds
import dev.inaki.core.ephemeral.EphemeralStore
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.journal.Journal
import dev.inaki.core.outbox.OutboxSender
import dev.inaki.core.outbox.QueueEditor
import dev.inaki.core.servers.AgentAvatarStore
import dev.inaki.core.servers.FolderSync
import dev.inaki.core.servers.LiveEvents
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.ServerStatus
import dev.inaki.core.servers.SessionDirectory
import dev.inaki.core.servers.SessionSync
import dev.inaki.desktop.agents.Agents
import dev.inaki.desktop.audio.Audio
import dev.inaki.desktop.audio.MediaCenter
import dev.inaki.desktop.audio.MediaKeys
import dev.inaki.desktop.audio.NoMediaCenter
import dev.inaki.desktop.audio.QueuePlayer
import dev.inaki.desktop.audio.Quiet
import dev.inaki.desktop.audio.Sound
import dev.inaki.desktop.audio.SystemSound
import dev.inaki.desktop.chat.Resending
import dev.inaki.desktop.files.DesktopFileSaver
import dev.inaki.desktop.files.DesktopPickedFiles
import dev.inaki.desktop.library.Libraries
import dev.inaki.desktop.net.WaitForTurn
import dev.inaki.desktop.net.interruptions
import dev.inaki.desktop.notices.NoNotices
import dev.inaki.desktop.notices.Notices
import dev.inaki.desktop.notices.kindNames
import dev.inaki.desktop.notices.label
import dev.inaki.desktop.resources.Res
import dev.inaki.desktop.resources.chat_voice_note
import dev.inaki.desktop.secrets.MasterKey
import dev.inaki.desktop.secrets.SecretStore
import dev.inaki.desktop.servers.UncutPairing
import dev.inaki.desktop.sessions.ListWidth
import dev.inaki.desktop.settings.Settings
import dev.inaki.desktop.tools.ComputerTools
import dev.inaki.desktop.tools.Screen
import dev.inaki.desktop.tools.computerTools
import dev.inaki.desktop.tools.introduceComputer
import dev.inaki.desktop.voice.Microphone
import dev.inaki.desktop.voice.SystemMicrophone
import dev.inaki.desktop.voice.VoiceNote
import java.io.File
import java.time.Clock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import org.jetbrains.compose.resources.getString

/** Everything the screens use, built once per process off the main thread. */
class DesktopGraph private constructor(
    val hub: ServerHub,
    val sessions: SessionDirectory,
    /** The folders of the sessions list, the same on every device of the person. */
    val folders: SessionFolderStore,
    /** The conversations that are only on this computer. */
    val ephemerals: EphemeralStore,
    /** What each session has that its server does not. */
    val unsent: StateFlow<Map<Pair<String, String>, Unsent>>,
    private val live: LiveEvents,
    /** The open connections are probably dead. */
    private val interrupted: Flow<Unit>,
    private val client: OkHttpClient,
    private val pairing: UncutPairing,
    /** The person's devices on a server. */
    val devicesOn: (serverId: String) -> OwnDevicesSource,
    val audio: Audio,
    val libraries: Libraries,
    val agents: Agents,
    val settings: Settings,
    /** Null where the agents can do nothing on this computer. */
    val tools: ComputerTools?,
    val listWidth: ListWidth,
    /** The last message of each session, and of each ephemeral. */
    val lastMessages: Flow<Map<Pair<String, String>, Message>>,
    val lastEphemeralMessages: Flow<Map<Pair<String, String>, Message>>,
    private val microphone: Microphone,
    private val newChat: (serverId: String, sessionId: String, title: String?, message: Long?) -> ChatViewModel,
    private val newEphemeralChat: (serverId: String, ephId: String) -> EphemeralChatViewModel,
    private val sender: OutboxSender,
    private val unfinished: Unfinished,
    private val scope: CoroutineScope,
    /** On the main thread, for what sounds. */
    private val main: CoroutineScope,
    private val database: DesktopDatabase,
) {
    val serverActions: ServerActions get() = pairing

    private val asked = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /**
     * Follows the servers until cancelled. Every connection is opened again when the open ones are
     * probably dead or someone asks for it, instead of finding out by waiting.
     */
    suspend fun follow() = merge(interrupted, asked).onStart { emit(Unit) }.collectLatest {
        // The ones kept for the next request died with the rest.
        withContext(Dispatchers.IO) { client.connectionPool.evictAll() }
        live.run()
    }

    /** Tries every server now, whatever is left of the wait for the next try. */
    fun reconnect() {
        asked.tryEmit(Unit)
    }

    /** The conversation of a session, opened on [message] if there is one. Whoever asks for it clears it. */
    fun chat(serverId: String, sessionId: String, title: String?, message: Long? = null): ChatViewModel = newChat(serverId, sessionId, title, message)

    /** A new ephemeral with [agentId]: its server hears of it with its first turn. */
    suspend fun newEphemeral(serverId: String, agentId: String): Ephemeral {
        val now = System.currentTimeMillis()
        return Ephemeral(serverId, EphemeralIds.newId(), agentId, title = null, state = null, createdAt = now, updatedAt = now).also { ephemerals.create(it) }
    }

    /** The conversation of an ephemeral. Whoever asks for it clears it, and with it the turn it runs. */
    fun ephemeralChat(serverId: String, ephId: String): EphemeralChatViewModel = newEphemeralChat(serverId, ephId)

    /** The instructions of a session, kept though the app closes as they are saved. Whoever asks for it clears it. */
    fun instructions(serverId: String, sessionId: String) = SessionInstructionsViewModel(
        read = { sessions.instructions(serverId, sessionId) },
        save = { text -> unfinished.run { sessions.setInstructions(serverId, sessionId, text) } },
    )

    /** What a conversation records. It is kept by whoever asks for it. */
    fun voiceNote() = VoiceNote(microphone, audio.quiet, main)

    /** Lets a pairing and the messages on their way end, stops the rest and closes the database. */
    suspend fun close() {
        // Nothing plays without a window. Not waited for: the main thread is the one that closes.
        main.cancel()
        audio.queue.stop()
        pairing.finish()
        withTimeoutOrNull(LAST_SEND_MS) {
            // A message whose files are still being copied is in no queue yet: cut here it would be lost.
            unfinished.end()
            // One cut here would stay in the queue and go again the next time, though the server has it.
            sender.sending.first { it.isEmpty() }
        }
        // A send that cannot be cut must not hold the window's end either.
        withTimeoutOrNull(LAST_SEND_MS) { scope.coroutineContext.job.cancelAndJoin() }
        database.close()
    }

    companion object {
        /**
         * Opens what is kept in [directory]; what can be downloaded again goes to [cache]. The key comes first: when [secrets] refuses it, this
         * throws `SecretStoreException` with nothing opened. It also throws when the database cannot
         * be read. Either way it can be tried again.
         *
         * What arrives while the app is not [inSight] stays unread, and goes to the [notices].
         */
        fun create(
            directory: File,
            cache: File,
            secrets: SecretStore,
            deviceName: String,
            client: OkHttpClient = httpClient(),
            interrupted: Flow<Unit> = interruptions(),
            sounds: (File) -> Sound = ::SystemSound,
            microphone: Microphone = SystemMicrophone,
            inSight: StateFlow<Boolean> = MutableStateFlow(true),
            notices: Notices = NoNotices,
            mediaCenter: MediaCenter = NoMediaCenter,
            /** Runs what the agents ask for; null where they cannot. */
            runner: CommandRunner? = null,
            /** What they may see of this computer; it goes with [runner]. */
            screen: Screen? = null,
        ): DesktopGraph {
            val key = MasterKey(secrets).apply { get() }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val database = DesktopDatabase.open(directory.resolve("inaki.db"))
            val tokens = PreferenceDataStoreFactory.create(scope = scope + Dispatchers.IO) {
                directory.resolve("device-tokens.preferences_pb")
            }
            val servers = RoomServerRepository(database)
            // The database opens with its first query: made here, where a failure can be told.
            runBlocking {
                try {
                    servers.all()
                } catch (error: Throwable) {
                    scope.coroutineContext.job.cancelAndJoin()
                    database.close()
                    throw error
                }
            }
            val vault = DataStoreTokenVault(tokens, AesGcmCipher(key::get))
            val avatars = AgentAvatarStore(directory.resolve("agent-avatars"))
            val manager = ServerManager(servers, vault, client, avatars) { UUID.randomUUID().toString() }
            val unfinished = Unfinished(scope)
            val kept = RoomOutbox(database, AttachmentVault(directory.resolve("outbox")))
            val outbox = OrderedOutbox(kept)
            val messages = RoomMessageCache(database, confirm = outbox::confirm, delivered = outbox::delivered)
            val sync = SessionSync(messages) { id -> servers.get(id)?.let(manager::api) }
            val store = RoomSessionStore(database)
            val folderSync = FolderSync(servers, manager, RoomFolderCopies(database), scope)
            val sessions = SessionDirectory(
                servers, manager, store, sync,
                RoomPendingRenames(database), RoomPendingUnreads(database), RoomSessionInstructions(database), folderSync,
            )
            // The servers whose last refresh failed: nothing else would ask them again once they are back.
            val stale = ConcurrentHashMap.newKeySet<String>()
            val refresh: suspend (String) -> ServerStatus = { id ->
                sessions.refreshAndSync(id).also { if (it == ServerStatus.ONLINE) stale -= id else stale += id }
            }
            val hub = ServerHub(servers, refresh, scope, manager.versions(), manager.having(Me.DEVICE_REMOVAL))
            val sender = outboxSender(servers, manager, outbox, messages, sync)
            // Copies of files whose message is gone. One a moment old may belong to a message being kept now.
            val sweepBefore = System.currentTimeMillis() - 60_000
            scope.launch { runCatching { kept.sweep(since = sweepBefore) } }
            val resending = Resending(scope) { sender.drain() }
            val editor = QueueEditor(outbox, sender, messages, scope, resending::ask) { serverId, sessionId, ids ->
                servers.get(serverId)?.let(manager::api)?.withdraw(sessionId, ids) ?: HttpErrors.noToken()
            }
            val live = LiveEvents(servers, store, messages, resync = { refresh(it) }, outbox = outbox, resend = resending::ask, folders = folderSync::ask) { server, lastEventId ->
                manager.events(server)?.updates(lastEventId)
            }
            // The stream knows first when a server drops, comes back, changes key or revokes us.
            scope.launch {
                live.updates.collect { update ->
                    SessionDirectory.statusOf(update.update)?.let { hub.observed(update.serverId, it) }
                    // The server is back: what waited for it goes now.
                    if (update.update == StreamUpdate.Connected) {
                        launch { runCatching { sender.drain(update.serverId) } }
                        if (stale.remove(update.serverId)) launch { hub.refresh(update.serverId) }
                    }
                }
            }
            val storage = DataStoreMediaCacheSettings.create(scope + Dispatchers.IO) { directory.resolve("media.preferences_pb") }
            // In the clear, like the messages: a cache of what the server already sent.
            val media = MediaCache(cache.resolve("media"), scope + Dispatchers.IO, limitBytes = storage.limit.map { it.bytes })
            val artifacts = ArtifactStore(cache.resolve("artifacts"))
            val drafts = RoomDraftStore(database)
            val audioSettings = DataStoreAudioSettingsStore.create(scope + Dispatchers.IO) { directory.resolve("audio.preferences_pb") }
            // What sounds lives on the main thread, for as long as the app is open.
            val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            val queue = QueuePlayer(sounds, main)
            main.launch { MediaKeys(queue, mediaCenter).run(getString(Res.string.chat_voice_note)) }
            val player = CascadePlayer(
                queue,
                LiveCascadeSource(servers, manager, media, live.updates),
                enabled = audioSettings.cascade.stateIn(main, SharingStarted.Eagerly, false),
                scope = main,
            )
            val autoPlay = RoomAutoPlay(database)
            val arrivals = LiveAutoPlaySource(
                servers, manager, media, autoPlay,
                titles = { serverId, sessionId ->
                    sessions.observe().first().find { it.serverId == serverId && it.session.id == sessionId }?.session?.title
                },
                events = live.updates,
            )
            main.launch { AutoPlayer(arrivals, player).run() }
            val readMarks = RoomReadMarks(database)
            val chat = { serverId: String, sessionId: String, title: String?, message: Long? ->
                val source = LiveChatSource(
                    serverId, sessionId, servers, manager,
                    cached = sessions.observe(),
                    updates = live.updates,
                    outbox = outbox,
                    sender = sender,
                    copy = messages,
                    sync = sync,
                    scheduleOutbox = resending::ask,
                    renameSession = sessions::rename,
                    setUnread = sessions::setUnread,
                    pendingUnreads = sessions.observePendingUnreads(),
                    editor = editor,
                )
                ChatViewModel(
                    title,
                    FinishedSending(source, unfinished),
                    player = player,
                    saver = DesktopFileSaver(),
                    picked = DesktopPickedFiles(),
                    draft = drafts.session(serverId, sessionId),
                    media = media,
                    focus = message,
                    readMark = FinishedReadMark(readMarks.session(serverId, sessionId), unfinished),
                    artifacts = artifacts,
                    inSight = inSight,
                )
            }
            val ephemerals = RoomEphemeralStore(database)
            val ephemeralChat = { serverId: String, ephId: String ->
                // Nothing tells that this computer has a network: that its server answers, does.
                val online = hub.servers.map { all -> all.orEmpty().none { it.server.id == serverId && it.status == ServerStatus.OFFLINE } }.distinctUntilChanged()
                EphemeralChatViewModel(
                    FinishedEphemeral(LiveEphemeralSource(serverId, ephId, servers, manager, ephemerals, online), unfinished),
                    picked = DesktopPickedFiles(),
                    draft = drafts.ephemeral(serverId, ephId),
                    keepsUnsettled = true,
                )
            }
            scope.launch {
                val kinds = kindNames()
                MessageNotifications(
                    live.updates,
                    inSight,
                    sessionOf = { serverId, sessionId ->
                        sessions.observe().first().find { it.serverId == serverId && it.session.id == sessionId }?.label()
                    },
                    surface = notices,
                    kindLabel = kinds::getValue,
                ).run()
            }
            scope.launch {
                hub.servers.first { servers -> servers.orEmpty().any { it.server.pairing != null } }
                notices.begin()
            }
            scope.launch { hub.servers.filterNotNull().map { all -> all.map { it.server.id }.toSet() }.distinctUntilChanged().collect(notices::keepOnly) }
            main.launch { sessions.observe().map { all -> all.sumOf { it.session.unread } }.distinctUntilChanged().collect(notices::unread) }
            val view = PreferenceDataStoreFactory.create(scope = scope + Dispatchers.IO) { directory.resolve("view.preferences_pb") }
            val viewSettings = DataStoreViewSettingsStore(view)
            val libraries = Libraries(servers, manager, live.updates, hub, sessions, media, player, artifacts, viewSettings)
            val agents = Agents(servers, manager, hub, sessions, RoomAgentAvatars(database), avatars, unfinished)
            val name = DeviceName.create(scope + Dispatchers.IO, own = deviceName) { directory.resolve("device.preferences_pb") }
            val settings = Settings(viewSettings, audioSettings, storage, media, name, scope)
            val toolJournal = Journal(RoomJournalStore(database), Clock.systemUTC())
            val offers = runner != null && screen != null
            if (!offers) introduceComputer(name.name, servers, manager, live.updates, toolJournal, scope)
            val tools = if (runner == null || screen == null) null else {
                val grants = DataStoreDeviceToolSettingsStore.create(scope + Dispatchers.IO) { directory.resolve("device-tools.preferences_pb") }
                computerTools(runner, screen, name.name, grants, servers, manager, hub, live.updates, toolJournal, inSight, notices, scope)
            }
            val pairing = UncutPairing(ManagerActions(servers, manager, hub, scope) { name.name.first() }, scope)
            val unsent = unsent(kept, sender).stateIn(scope, SharingStarted.Eagerly, emptyMap())
            return DesktopGraph(hub, sessions, RoomSessionFolders(database, folderSync::ask), ephemerals, unsent, live, interrupted, client, pairing, { LiveOwnDevices(it, servers, manager) }, Audio(player, queue, audioSettings, autoPlay, Quiet(player, main)), libraries, agents, settings, tools, ListWidth(view, scope), messages.observeLast(), ephemerals.observeLast(), microphone, chat, ephemeralChat, sender, unfinished, scope, main, database)
        }

        /** How long closing waits for a message on its way. */
        private const val LAST_SEND_MS = 5_000L

        private fun httpClient() = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(WaitForTurn())
            // The ones that wait for their turn must not keep a message from being tried.
            .dispatcher(Dispatcher().apply { maxRequestsPerHost = maxRequests })
            .build()
    }
}
