package dev.inaki.app

import android.content.Context
import android.os.Build
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import dev.inaki.app.data.crypto.AesGcmCipher
import dev.inaki.app.data.crypto.DataStoreTokenVault
import dev.inaki.app.data.crypto.KeystoreKey
import dev.inaki.app.data.db.DatabaseKey
import dev.inaki.app.data.db.InakiDatabase
import dev.inaki.app.data.db.RoomEphemeralStore
import dev.inaki.app.data.db.RoomOutbox
import dev.inaki.app.data.db.RoomSmsSubscriptions
import dev.inaki.app.data.outbox.AttachmentVault
import dev.inaki.app.data.net.onlineFlow
import dev.inaki.app.data.db.RoomServerRepository
import dev.inaki.app.data.db.RoomMessageCache
import dev.inaki.app.data.db.RoomPendingRenames
import dev.inaki.app.data.db.RoomPendingUnreads
import dev.inaki.app.data.db.RoomSessionInstructions
import dev.inaki.app.data.db.RoomSessionStore
import dev.inaki.app.data.media.DataStoreMediaCacheSettings
import dev.inaki.app.data.media.MediaCache
import dev.inaki.app.data.media.MediaCacheSettings
import dev.inaki.app.data.media.MediaDurations
import dev.inaki.app.data.media.probeDuration
import dev.inaki.app.playback.AudioPlayer
import dev.inaki.app.playback.CascadePlayer
import dev.inaki.app.playback.ControllerAudioPlayer
import dev.inaki.app.playback.LiveCascadeSource
import dev.inaki.app.data.audio.AudioSettingsStore
import dev.inaki.app.data.audio.DataStoreAudioSettingsStore
import dev.inaki.app.ui.chat.AttachmentPicker
import dev.inaki.app.ui.chat.PickedGrants
import dev.inaki.app.ui.servers.ServerActions
import dev.inaki.app.ui.servers.ServerHub
import dev.inaki.core.ephemeral.Ephemeral
import dev.inaki.core.ephemeral.EphemeralIds
import dev.inaki.core.outbox.OutboxSender
import dev.inaki.core.outbox.QueueEditor
import dev.inaki.core.api.HttpErrors
import dev.inaki.app.data.outbox.outboxSender
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.servers.LiveEvents
import dev.inaki.core.servers.SessionSync
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.AgentAvatarStore
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.ServerResult
import dev.inaki.core.servers.ServerStatus
import dev.inaki.core.servers.SessionDirectory
import dev.inaki.core.tls.Fingerprint
import android.util.Log
import androidx.datastore.preferences.preferencesDataStoreFile
import dev.inaki.app.data.db.RoomJournalStore
import dev.inaki.app.data.devicetools.DataStoreDeviceToolSettingsStore
import dev.inaki.app.data.devicetools.AgentToolGrantStore
import dev.inaki.app.data.devicetools.DeviceToolSettingsStore
import dev.inaki.core.devicetools.AgentToolGrant
import dev.inaki.app.devicetools.AppPresence
import dev.inaki.app.devicetools.DeviceToolsRuntime
import dev.inaki.app.devicetools.InakiDeviceToolsApi
import dev.inaki.app.data.devicetools.android.AndroidPhotoTaker
import dev.inaki.app.devicetools.ConfirmationBroker
import dev.inaki.app.devicetools.DeviceToolsService
import dev.inaki.app.devicetools.ScreenshotService
import dev.inaki.app.devicetools.StreamHost
import dev.inaki.app.devicetools.DirectorySmsSessions
import dev.inaki.app.devicetools.SmsDeliveries
import dev.inaki.app.devicetools.SmsDeliveryWorker
import dev.inaki.app.devicetools.SmsReceiver
import dev.inaki.app.data.devicetools.android.AndroidContactsLookup
import dev.inaki.app.data.devicetools.android.AndroidDeviceLocator
import dev.inaki.app.data.devicetools.android.AndroidDeviceNotifier
import dev.inaki.app.data.devicetools.android.AndroidSmsSender
import dev.inaki.core.devicetools.DeviceTool
import dev.inaki.core.devicetools.DeviceToolDispatcher
import dev.inaki.core.devicetools.SmsListening
import dev.inaki.core.journal.Journal
import dev.inaki.core.servers.MessageCache
import java.io.File
import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import dev.inaki.app.ui.secret.SecretNotices
import dev.inaki.app.ui.share.ShareHandoffs
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Everything the screens use, built once per process off the main thread. */
class AppGraph private constructor(
    val servers: RoomServerRepository,
    val manager: ServerManager,
    val sessions: SessionDirectory,
    val hub: ServerHub,
    /** The servers' live event streams; run by [streams]. */
    val live: LiveEvents,
    val serverActions: ServerActions,
    /** Ephemeral sessions: only on this device (S9). */
    val ephemerals: RoomEphemeralStore,
    /** The device copy of each session's newest messages (offline history). */
    val messages: RoomMessageCache,
    /** Brings that copy up to date: the one way messages are asked for (chat-sync S1). */
    val sync: SessionSync,
    /** Messages written without network (S10), sent by [outboxSender] when it comes back. */
    val outbox: RoomOutbox,
    val outboxSender: OutboxSender,
    /** Edits the messages the agent has not read yet (message-queue). */
    val queueEditor: QueueEditor,
    /** Asks for the queue to be sent as soon as the network allows. */
    val scheduleOutbox: () -> Unit,
    /** Whether the device has a network now, and whenever that changes. */
    val online: kotlinx.coroutines.flow.Flow<Boolean>,
    /** The per-phone device tool settings: background mode (per-agent-device-tools S2). */
    val deviceToolSettings: DeviceToolSettingsStore,
    /** What each agent of each server was granted on this phone (per-agent-device-tools S1). */
    val agentToolGrants: AgentToolGrantStore,
    /** Servers too old for per-agent grants: they need an update (per-agent-device-tools S11). */
    val deviceToolsOutdated: kotlinx.coroutines.flow.StateFlow<Set<String>>,
    /** The device tools journal (S10). */
    val journal: Journal,
    /** The SMS subscriptions of the agents (listen-sms), and what puts their SMS in their sessions. */
    val smsListening: SmsListening,
    val smsDelivery: SmsDeliveries,
    /** Follows the event streams and the device tools runtime while [StreamPolicy] says so. */
    val streams: StreamHost,
    /** The confirmations waiting for the person (S9, capture-tools S4). */
    val confirmations: ConfirmationBroker,
    /** Unsent composer text per chat: only on this device. */
    val drafts: dev.inaki.app.data.db.RoomDraftStore,
    /** The newest message read in each session, on this device only (first-unread S1). */
    val readMarks: dev.inaki.app.data.db.RoomReadMarks,
    /** The folders of the sessions list, on this device only (session-folders S1). */
    val folders: dev.inaki.app.data.db.RoomSessionFolders,
    /** How screens are laid out (server-tabs S1). */
    val viewSettings: dev.inaki.app.data.view.ViewSettingsStore,
    /** How each agent looks on this device: photo or color (per-agent-device-tools S13). */
    val avatars: dev.inaki.app.data.db.RoomAgentAvatars,
    /** The server's avatar image of each agent, downloaded on refresh (agent-avatar S9). */
    val agentAvatarFiles: AgentAvatarStore,
    /** Media downloaded from the servers, kept on disk under a size limit (agent file delivery S5). */
    val mediaCache: MediaCache,
    /** How much the media cache may take. */
    val mediaSettings: MediaCacheSettings,
    /** The length of audio and video in the media cache, learned on the device (media-library S10). */
    val mediaDurations: MediaDurations,
    /** The one audio player: background playback with a media notification (S7, S8), and the cascade (audio-cascade). */
    val audioPlayer: AudioPlayer,
    /** How audio plays: the cascade switch (audio-cascade S1). */
    val audioSettings: AudioSettingsStore,
    /** Each session's auto-play switch and listening window, on this device only (audio-autoplay S1, S3). */
    val autoPlay: dev.inaki.app.data.db.RoomAutoPlay,
    /** The message notification sounds: the global one and each agent's own. */
    val notificationSounds: dev.inaki.app.data.notifications.NotificationSoundStore,
    /** The database key could not be unwrapped: the old data was dropped (diseño §13.2). */
    val dataWasLost: Boolean,
) {
    /** A share on its way from the picker to the chat that sends it (S12). */
    val shares = ShareHandoffs()

    /** Registration tokens on show until the person closes them; never stored. */
    val secretNotices = SecretNotices()

    /** A new ephemeral with [agentId] of [serverId], kept here until it is closed (S9). */
    suspend fun newEphemeral(serverId: String, agentId: String): Ephemeral {
        val now = System.currentTimeMillis()
        return Ephemeral(serverId, EphemeralIds.newId(), agentId, null, null, now, now).also { ephemerals.create(it) }
    }

    companion object {
        private const val CAMERA_SHOT_GRACE_MILLIS = 24L * 60 * 60 * 1000

        fun create(
            context: Context,
            scope: CoroutineScope,
            scheduleOutbox: () -> Unit,
            presence: AppPresence,
            confirmations: ConfirmationBroker,
        ): AppGraph {
            val cipher = AesGcmCipher { KeystoreKey.getOrCreate() }
            // Not backed up: the key it wraps lives in this device's Keystore only.
            val keyFile = context.noBackupFilesDir.resolve("inaki-db.key")
            val key = InakiDatabase.key(context, keyFile, cipher).load()
            val database = InakiDatabase.open(context, key)
            val tokens = PreferenceDataStoreFactory.create(scope = CoroutineScope(scope.coroutineContext + Dispatchers.IO)) {
                context.preferencesDataStoreFile("device-tokens")
            }
            val client = OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()
            val servers = RoomServerRepository(database)
            // Avatars live in filesDir, not cacheDir: the system may trim the cache at any time and an
            // avatar is a few KB the agent list wants even offline. The server refills it on refresh.
            val agentAvatars = AgentAvatarStore(File(context.filesDir, "agent-avatars"))
            val manager = ServerManager(servers, DataStoreTokenVault(tokens, cipher), client, agentAvatars) { UUID.randomUUID().toString() }
            val store = RoomSessionStore(database)
            val outbox = RoomOutbox(database, AttachmentVault(File(context.noBackupFilesDir, "outbox")))
            val messages = RoomMessageCache(database, confirm = outbox::confirm, delivered = outbox::delivered)
            val sync = SessionSync(messages) { id -> servers.get(id)?.let(manager::api) }
            val sessions = SessionDirectory(
                servers, manager, store, sync,
                RoomPendingRenames(database), RoomPendingUnreads(database), RoomSessionInstructions(database),
            )
            val hub = ServerHub(servers, sessions::refreshAndSync, scope, manager.versions())
            val live = LiveEvents(servers, store, messages, resync = { sessions.refreshAndSync(it) }, outbox = outbox, resend = scheduleOutbox) { server, lastEventId ->
                manager.events(server)?.updates(lastEventId)
            }
            // The stream knows first when a server drops, comes back, changes key or revokes us.
            scope.launch {
                live.updates.collect { update ->
                    SessionDirectory.statusOf(update.update)?.let { hub.observed(update.serverId, it) }
                }
            }
            val avatars = dev.inaki.app.data.db.RoomAgentAvatars(database)
            val actions = ManagerActions(servers, manager, hub, scope, deviceName = Build.MODEL.orEmpty())
            // Files left by a removed server or a run cut between sealing and saving. Any newer
            // than a minute before this start may belong to a message being queued right now
            // (file times can be coarse). A failed sweep only leaves them for the next start.
            val sweepBefore = System.currentTimeMillis() - 60_000
            scope.launch { runCatching { outbox.sweep(since = sweepBefore) } }
            // Camera shots and read grants picked and abandoned in an earlier run (sent ones are
            // let go as they go). A day's grace: a selection restored after the process died may
            // still hold one.
            val shotsBefore = System.currentTimeMillis() - CAMERA_SHOT_GRACE_MILLIS
            scope.launch(Dispatchers.IO) {
                runCatching { AttachmentPicker.clearCameraShots(context, before = shotsBefore) }
                runCatching { PickedGrants.sweep(context, before = shotsBefore) }
            }
            val deviceToolSettings = DataStoreDeviceToolSettingsStore.create(CoroutineScope(scope.coroutineContext + Dispatchers.IO)) {
                context.preferencesDataStoreFile("device-tools")
            }
            val notifier = AndroidDeviceNotifier(context)
            val smsListening = SmsListening(
                RoomSmsSubscriptions(database, outbox),
                DirectorySmsSessions(sessions) { serverId, sessionId ->
                    servers.get(serverId)?.let(manager::api)?.deleteSession(sessionId, consolidate = null)
                    store.remove(serverId, sessionId)
                },
                sameNumber = SmsReceiver::sameNumber,
                granted = { key -> SmsReceiver.allowed(context) && deviceToolSettings.grants.first()[key]?.isEnabled(DeviceTool.LISTEN_SMS) == true },
                clock = Instant::now,
            )
            val smsDelivery = SmsDeliveries(scope, smsListening, scheduleOutbox, Instant::now) { SmsDeliveryWorker.schedule(context, it) }
            // What was received right before the process died.
            smsDelivery.kick()
            // An agent that loses the tool, or a server that goes, stops listening (listen-sms S12).
            scope.launch { deviceToolSettings.grants.collect { runCatching { smsListening.endUngranted() } } }
            val sender = outboxSender(servers, manager, outbox, messages, sync) { message, error ->
                if (error.error == DirectorySmsSessions.SESSION_NOT_FOUND) {
                    smsListening.sessionGone(message.serverId, message.sessionId)?.let {
                        notifier.notify(context.getString(R.string.sms_listen_gone_title, it.label), context.getString(R.string.sms_listen_gone_text))
                    }
                }
            }
            val queueEditor = QueueEditor(outbox, sender, messages, scope, scheduleOutbox) { serverId, sessionId, ids ->
                servers.get(serverId)?.let(manager::api)?.withdraw(sessionId, ids) ?: HttpErrors.noToken()
            }
            // The server is back: what waited for it goes now, without WorkManager's next try. The
            // stream says so once its missed sessions are up to date: receive first, then send.
            scope.launch {
                live.updates.collect { update ->
                    if (update.update == StreamUpdate.Connected) launch { runCatching { sender.drain(update.serverId) } }
                }
            }
            val viewSettings = dev.inaki.app.data.view.DataStoreViewSettingsStore.create(CoroutineScope(scope.coroutineContext + Dispatchers.IO)) {
                context.preferencesDataStoreFile("view")
            }
            val mediaSettings = DataStoreMediaCacheSettings.create(CoroutineScope(scope.coroutineContext + Dispatchers.IO)) {
                context.preferencesDataStoreFile("media-cache")
            }
            // In the clear, by the person's choice: it is a cache of what the server already sent.
            val mediaCache = MediaCache(
                root = File(context.cacheDir, "media"),
                scope = CoroutineScope(scope.coroutineContext + Dispatchers.IO),
                limitBytes = mediaSettings.limit.map { it.bytes },
            )
            val notificationSounds = dev.inaki.app.data.notifications.DataStoreNotificationSoundStore.create(CoroutineScope(scope.coroutineContext + Dispatchers.IO)) {
                context.preferencesDataStoreFile("notification-sounds")
            }
            val audioSettings = DataStoreAudioSettingsStore.create(CoroutineScope(scope.coroutineContext + Dispatchers.IO)) {
                context.preferencesDataStoreFile("audio")
            }
            // The player and its cascade live on the main thread, for the life of the process.
            val main = CoroutineScope(scope.coroutineContext + Dispatchers.Main.immediate)
            val audioPlayer = CascadePlayer(
                player = ControllerAudioPlayer(context),
                source = LiveCascadeSource(servers, manager, mediaCache, live.updates),
                enabled = audioSettings.cascade.stateIn(main, SharingStarted.Eagerly, false),
                scope = main,
            )
            // The agent's audio replies that play by themselves (audio-autoplay S4), next to the player.
            val autoPlay = dev.inaki.app.data.db.RoomAutoPlay(database)
            val autoPlaySource = dev.inaki.app.playback.LiveAutoPlaySource(
                servers, manager, mediaCache, autoPlay,
                titles = { serverId, sessionId ->
                    sessions.observe().first().find { it.serverId == serverId && it.session.id == sessionId }?.session?.title
                },
                events = live.updates,
            )
            val audioRoute = dev.inaki.app.playback.AndroidAudioRoute(context)
            main.launch {
                dev.inaki.app.playback.AutoPlayer(
                    autoPlaySource,
                    audioPlayer,
                    mayPlay = { dev.inaki.app.playback.mayAutoPlay(audioSettings.discreetAutoPlay.first(), audioRoute) },
                    onError = { Log.w("AutoPlayer", "An arrival could not be auto-played", it) },
                ).run()
            }
            val journal = Journal(RoomJournalStore(database), Clock.systemUTC())
            val contacts = AndroidContactsLookup(context)
            val sms = AndroidSmsSender(context)
            val dispatcher = DeviceToolDispatcher(
                grant = { key -> deviceToolSettings.grants.first()[key] ?: AgentToolGrant() },
                notifier = notifier,
                locator = AndroidDeviceLocator(context),
                contacts = contacts,
                directory = contacts,
                smsSender = sms,
                smsParts = sms,
                photos = AndroidPhotoTaker(context, cameraAllowed = { presence.started.value || DeviceToolsService.holdsCamera }),
                screenshots = ScreenshotService,
                listening = smsListening,
                contactNames = contacts,
                smsReceivable = { SmsReceiver.allowed(context) },
                background = { deviceToolSettings.settings.first().background },
                confirmer = confirmations,
                clock = Instant::now,
            )
            val runtime = DeviceToolsRuntime(
                updates = live.updates,
                grants = deviceToolSettings.grants,
                // Paired servers only: an unpaired one lists nothing, and must not lose its grants for that.
                agents = hub.servers.filterNotNull().map { views ->
                    views.filter { it.server.pairing != null }.associate { view -> view.server.id to view.agents.map { it.id }.toSet() }
                },
                prune = { serverId, keep ->
                    deviceToolSettings.prune(serverId, keep)
                    notificationSounds.prune(serverId, keep)
                },
                apiFor = { id -> servers.get(id)?.let(manager::api)?.let(::InakiDeviceToolsApi) },
                serverName = { id -> servers.get(id)?.alias },
                dispatch = dispatcher::handle,
                journal = journal,
                clock = Instant::now,
                log = { message, cause -> Log.w("DeviceTools", message, cause) },
            )
            // The one place that decides whether the streams (and the runtime reading them) run.
            val streams = StreamHost(presence.started, deviceToolSettings.settings.map { it.background }) {
                coroutineScope {
                    // Subscribed before the streams start, so the first Connected is not missed.
                    launch(start = CoroutineStart.UNDISPATCHED) { runtime.run() }
                    live.run()
                }
            }
            return AppGraph(
                servers, manager, sessions, hub, live, actions, RoomEphemeralStore(database), messages, sync,
                outbox, sender, queueEditor, scheduleOutbox, onlineFlow(context.applicationContext),
                deviceToolSettings, deviceToolSettings, runtime.outdated, journal, smsListening, smsDelivery, streams, confirmations, dev.inaki.app.data.db.RoomDraftStore(database), dev.inaki.app.data.db.RoomReadMarks(database),
                dev.inaki.app.data.db.RoomSessionFolders(database),
                viewSettings,
                avatars,
                agentAvatars,
                mediaCache,
                mediaSettings,
                MediaDurations(mediaCache, ::probeDuration),
                audioPlayer,
                audioSettings,
                autoPlay,
                notificationSounds,
                (key as? DatabaseKey.Loaded.Created)?.previousLost == true,
            ).also { graph -> scope.launch { graph.secretNotices.follow(live.updates) } }
        }
    }
}

private class ManagerActions(
    private val servers: RoomServerRepository,
    private val manager: ServerManager,
    private val hub: ServerHub,
    private val scope: CoroutineScope,
    private val deviceName: String,
) : ServerActions {
    override suspend fun get(id: String): Server? = servers.get(id)

    override suspend fun add(alias: String, url: String, port: Int?) = manager.add(alias, url, port)

    override suspend fun edit(id: String, alias: String, url: String, port: Int?) = manager.edit(id, alias, url, port)

    override suspend fun pair(id: String, code: String, confirmed: Fingerprint?): ServerResult<Server> =
        manager.pair(id, code, deviceName, confirmed).also { result ->
            // Load its sessions in the background: the form is done once the pairing is.
            if (result is ServerResult.Ok) scope.launch { hub.paired(id) }
        }

    override suspend fun remove(id: String) = manager.remove(id)

    override suspend fun check(id: String): ServerStatus = hub.refresh(id)
}
