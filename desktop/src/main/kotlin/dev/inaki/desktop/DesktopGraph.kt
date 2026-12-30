package dev.inaki.desktop

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.inaki.app.data.crypto.AesGcmCipher
import dev.inaki.app.data.crypto.DataStoreTokenVault
import dev.inaki.app.data.db.RoomDraftStore
import dev.inaki.app.data.db.RoomMessageCache
import dev.inaki.app.data.db.RoomOutbox
import dev.inaki.app.data.db.RoomPendingRenames
import dev.inaki.app.data.db.RoomPendingUnreads
import dev.inaki.app.data.db.RoomReadMarks
import dev.inaki.app.data.db.RoomServerRepository
import dev.inaki.app.data.db.RoomSessionInstructions
import dev.inaki.app.data.db.RoomSessionStore
import dev.inaki.app.data.outbox.AttachmentVault
import dev.inaki.app.data.outbox.outboxSender
import dev.inaki.app.ui.chat.ChatViewModel
import dev.inaki.app.ui.chat.LiveChatSource
import dev.inaki.app.ui.servers.ManagerActions
import dev.inaki.app.ui.servers.ServerActions
import dev.inaki.app.ui.servers.ServerHub
import dev.inaki.core.api.HttpErrors
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.outbox.OutboxSender
import dev.inaki.core.outbox.QueueEditor
import dev.inaki.core.servers.AgentAvatarStore
import dev.inaki.core.servers.LiveEvents
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.SessionDirectory
import dev.inaki.core.servers.SessionSync
import dev.inaki.desktop.chat.Resending
import dev.inaki.desktop.secrets.MasterKey
import dev.inaki.desktop.secrets.SecretStore
import dev.inaki.desktop.servers.UncutPairing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Everything the screens use, built once per process off the main thread. */
class DesktopGraph private constructor(
    val hub: ServerHub,
    val sessions: SessionDirectory,
    /** The servers' live event streams: someone has to run them while the app is open. */
    val live: LiveEvents,
    private val pairing: UncutPairing,
    private val newChat: (serverId: String, sessionId: String, title: String?) -> ChatViewModel,
    private val sender: OutboxSender,
    private val scope: CoroutineScope,
    private val database: DesktopDatabase,
) {
    val serverActions: ServerActions get() = pairing

    /** The conversation of a session. Whoever asks for it clears it. */
    fun chat(serverId: String, sessionId: String, title: String?): ChatViewModel = newChat(serverId, sessionId, title)

    /** Lets a pairing and the messages on their way end, stops the rest and closes the database. */
    suspend fun close() {
        pairing.finish()
        // One cut here would stay in the queue and go again the next time, though the server has it.
        withTimeoutOrNull(LAST_SEND_MS) { sender.sending.first { it.isEmpty() } }
        // A send that cannot be cut must not hold the window's end either.
        withTimeoutOrNull(LAST_SEND_MS) { scope.coroutineContext.job.cancelAndJoin() }
        database.close()
    }

    companion object {
        /**
         * Opens what is kept in [directory]. The key comes first: when [secrets] refuses it, this
         * throws `SecretStoreException` with nothing opened. It also throws when the database cannot
         * be read. Either way it can be tried again.
         */
        fun create(directory: File, secrets: SecretStore, deviceName: String, client: OkHttpClient = httpClient()): DesktopGraph {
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
            val outbox = RoomOutbox(database, AttachmentVault(directory.resolve("outbox")))
            val messages = RoomMessageCache(database, confirm = outbox::confirm, delivered = outbox::delivered)
            val sync = SessionSync(messages) { id -> servers.get(id)?.let(manager::api) }
            val store = RoomSessionStore(database)
            val sessions = SessionDirectory(
                servers, manager, store, sync,
                RoomPendingRenames(database), RoomPendingUnreads(database), RoomSessionInstructions(database),
            )
            val hub = ServerHub(servers, sessions::refreshAndSync, scope, manager.versions())
            val sender = outboxSender(servers, manager, outbox, messages, sync)
            val resending = Resending(scope) { sender.drain() }
            val editor = QueueEditor(outbox, sender, messages, scope, resending::ask) { serverId, sessionId, ids ->
                servers.get(serverId)?.let(manager::api)?.withdraw(sessionId, ids) ?: HttpErrors.noToken()
            }
            val live = LiveEvents(servers, store, messages, resync = { sessions.refreshAndSync(it) }, outbox = outbox, resend = resending::ask) { server, lastEventId ->
                manager.events(server)?.updates(lastEventId)
            }
            // The stream knows first when a server drops, comes back, changes key or revokes us.
            scope.launch {
                live.updates.collect { update ->
                    SessionDirectory.statusOf(update.update)?.let { hub.observed(update.serverId, it) }
                    // The server is back, its sessions up to date: what waited for it goes now.
                    if (update.update == StreamUpdate.Connected) launch { runCatching { sender.drain(update.serverId) } }
                }
            }
            val drafts = RoomDraftStore(database)
            val readMarks = RoomReadMarks(database)
            val chat = { serverId: String, sessionId: String, title: String? ->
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
                ChatViewModel(title, source, draft = drafts.session(serverId, sessionId), readMark = readMarks.session(serverId, sessionId))
            }
            val pairing = UncutPairing(ManagerActions(servers, manager, hub, scope, deviceName), scope)
            return DesktopGraph(hub, sessions, live, pairing, chat, sender, scope, database)
        }

        /** How long closing waits for a message on its way. */
        private const val LAST_SEND_MS = 5_000L

        private fun httpClient() = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
