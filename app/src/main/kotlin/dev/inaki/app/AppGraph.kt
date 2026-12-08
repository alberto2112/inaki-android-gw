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
import dev.inaki.app.data.outbox.AttachmentVault
import dev.inaki.app.data.net.onlineFlow
import dev.inaki.app.data.db.RoomServerRepository
import dev.inaki.app.data.db.RoomSessionStore
import dev.inaki.app.ui.chat.AttachmentPicker
import dev.inaki.app.ui.chat.PickedGrants
import dev.inaki.app.ui.servers.ServerActions
import dev.inaki.app.ui.servers.ServerHub
import dev.inaki.core.ephemeral.Ephemeral
import dev.inaki.core.ephemeral.EphemeralIds
import dev.inaki.core.outbox.OutboxSender
import dev.inaki.core.outbox.sendQueued
import dev.inaki.core.servers.LiveEvents
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.ServerResult
import dev.inaki.core.servers.ServerStatus
import dev.inaki.core.servers.SessionDirectory
import dev.inaki.core.tls.Fingerprint
import dev.inaki.core.api.HttpErrors
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import dev.inaki.app.ui.share.ShareHandoffs
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Everything the screens use, built once per process off the main thread. */
class AppGraph private constructor(
    val servers: RoomServerRepository,
    val manager: ServerManager,
    val sessions: SessionDirectory,
    val hub: ServerHub,
    /** The servers' live event streams; followed while the app is in the foreground. */
    val live: LiveEvents,
    val serverActions: ServerActions,
    /** Ephemeral sessions: only on this device (S9). */
    val ephemerals: RoomEphemeralStore,
    /** Messages written without network (S10), sent by [outboxSender] when it comes back. */
    val outbox: RoomOutbox,
    val outboxSender: OutboxSender,
    /** Asks for the queue to be sent as soon as the network allows. */
    val scheduleOutbox: () -> Unit,
    /** Whether the device has a network now, and whenever that changes. */
    val online: kotlinx.coroutines.flow.Flow<Boolean>,
    /** The database key could not be unwrapped: the old data was dropped (diseño §13.2). */
    val dataWasLost: Boolean,
) {
    /** A share on its way from the picker to the chat that sends it (S12). */
    val shares = ShareHandoffs()

    /** A new ephemeral with [agentId] of [serverId], kept here until it is closed (S9). */
    suspend fun newEphemeral(serverId: String, agentId: String): Ephemeral {
        val now = System.currentTimeMillis()
        return Ephemeral(serverId, EphemeralIds.newId(), agentId, null, null, now, now).also { ephemerals.create(it) }
    }

    companion object {
        private const val CAMERA_SHOT_GRACE_MILLIS = 24L * 60 * 60 * 1000

        fun create(context: Context, scope: CoroutineScope, scheduleOutbox: () -> Unit): AppGraph {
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
            val manager = ServerManager(servers, DataStoreTokenVault(tokens, cipher), client) { UUID.randomUUID().toString() }
            val store = RoomSessionStore(database)
            val sessions = SessionDirectory(servers, manager, store)
            val hub = ServerHub(servers, sessions::refresh, scope)
            val live = LiveEvents(servers, store, resync = { sessions.refresh(it) }) { server, lastEventId ->
                manager.events(server)?.updates(lastEventId)
            }
            // The stream knows first when a server drops, comes back, changes key or revokes us.
            scope.launch {
                live.updates.collect { update ->
                    SessionDirectory.statusOf(update.update)?.let { hub.observed(update.serverId, it) }
                }
            }
            val actions = ManagerActions(servers, manager, hub, scope, deviceName = Build.MODEL.orEmpty())
            val outbox = RoomOutbox(database, AttachmentVault(File(context.noBackupFilesDir, "outbox")))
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
            val sender = OutboxSender(outbox) { queued ->
                servers.get(queued.serverId)?.let(manager::api)?.sendQueued(outbox, queued) ?: HttpErrors.noToken()
            }
            return AppGraph(
                servers, manager, sessions, hub, live, actions, RoomEphemeralStore(database),
                outbox, sender, scheduleOutbox, onlineFlow(context.applicationContext),
                (key as? DatabaseKey.Loaded.Created)?.previousLost == true,
            )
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
