package dev.inaki.desktop

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.inaki.app.data.crypto.AesGcmCipher
import dev.inaki.app.data.crypto.DataStoreTokenVault
import dev.inaki.app.data.db.RoomMessageCache
import dev.inaki.app.data.db.RoomOutbox
import dev.inaki.app.data.db.RoomPendingRenames
import dev.inaki.app.data.db.RoomPendingUnreads
import dev.inaki.app.data.db.RoomServerRepository
import dev.inaki.app.data.db.RoomSessionInstructions
import dev.inaki.app.data.db.RoomSessionStore
import dev.inaki.app.data.outbox.AttachmentVault
import dev.inaki.app.ui.servers.ManagerActions
import dev.inaki.app.ui.servers.ServerActions
import dev.inaki.app.ui.servers.ServerHub
import dev.inaki.core.servers.AgentAvatarStore
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.SessionDirectory
import dev.inaki.core.servers.SessionSync
import dev.inaki.desktop.secrets.MasterKey
import dev.inaki.desktop.secrets.SecretStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.plus
import okhttp3.OkHttpClient
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Everything the screens use, built once per process off the main thread. */
class DesktopGraph private constructor(
    val hub: ServerHub,
    val serverActions: ServerActions,
    private val scope: CoroutineScope,
    private val database: DesktopDatabase,
) {
    /** Stops the work going on and closes the database. */
    suspend fun close() {
        scope.coroutineContext.job.cancelAndJoin()
        database.close()
    }

    companion object {
        /**
         * Opens what is kept in [directory]. The key comes first: when [secrets] refuses it, this
         * throws `SecretStoreException` with nothing opened, so it can be tried again.
         */
        fun create(directory: File, secrets: SecretStore, deviceName: String, client: OkHttpClient = httpClient()): DesktopGraph {
            val key = MasterKey(secrets).apply { get() }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val database = DesktopDatabase.open(directory.resolve("inaki.db"))
            val tokens = PreferenceDataStoreFactory.create(scope = scope + Dispatchers.IO) {
                directory.resolve("device-tokens.preferences_pb")
            }
            val servers = RoomServerRepository(database)
            val vault = DataStoreTokenVault(tokens, AesGcmCipher(key::get))
            val avatars = AgentAvatarStore(directory.resolve("agent-avatars"))
            val manager = ServerManager(servers, vault, client, avatars) { UUID.randomUUID().toString() }
            val outbox = RoomOutbox(database, AttachmentVault(directory.resolve("outbox")))
            val messages = RoomMessageCache(database, confirm = outbox::confirm, delivered = outbox::delivered)
            val sync = SessionSync(messages) { id -> servers.get(id)?.let(manager::api) }
            val sessions = SessionDirectory(
                servers, manager, RoomSessionStore(database), sync,
                RoomPendingRenames(database), RoomPendingUnreads(database), RoomSessionInstructions(database),
            )
            val hub = ServerHub(servers, sessions::refreshAndSync, scope, manager.versions())
            return DesktopGraph(hub, ManagerActions(servers, manager, hub, scope, deviceName), scope, database)
        }

        private fun httpClient() = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
