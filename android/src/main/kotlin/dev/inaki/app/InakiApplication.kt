package dev.inaki.app

import android.app.Application
import android.os.SystemClock
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.work.Configuration
import dev.inaki.app.data.lock.AppLock
import dev.inaki.app.devicetools.AndroidConfirmationSurface
import dev.inaki.app.devicetools.AppPresence
import dev.inaki.app.devicetools.ConfirmationBroker
import dev.inaki.app.devicetools.ConfirmationNotificationSync
import dev.inaki.app.notifications.AndroidMessageNotificationSurface
import dev.inaki.app.notifications.MessageNotifications
import dev.inaki.app.notifications.SessionLabel
import dev.inaki.app.notifications.labelRes
import dev.inaki.app.data.lock.LockSettingsStore
import dev.inaki.app.data.outbox.OutboxHost
import dev.inaki.app.data.outbox.OutboxWorker
import dev.inaki.core.outbox.OutboxSender
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class InakiApplication : Application(), OutboxHost, Configuration.Provider {
    /** Process-wide work that outlives a screen (background refresh after pairing). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Opening the encrypted database touches the Keystore and the disk: never on the main thread. */
    val graph: Deferred<AppGraph> = appScope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
        AppGraph.create(this@InakiApplication, appScope, { OutboxWorker.schedule(this@InakiApplication, appScope) }, presence, confirmations)
    }

    /** Confirmations waiting for the person (S9); here so a notification action reaches it without the graph. */
    val confirmations = ConfirmationBroker()

    /** The app lock (S13): read apart from the database, so it is known long before that opens. */
    val lockSettings by lazy {
        LockSettingsStore.create(CoroutineScope(appScope.coroutineContext + Dispatchers.IO)) {
            preferencesDataStoreFile("settings")
        }
    }
    val lock = AppLock(SystemClock::elapsedRealtime)

    /** Whether the activity is visible; the streams and the confirmation surface follow it. */
    val presence = AppPresence(lock.locked)

    private val streamsStarted = AtomicBoolean(false)

    /**
     * Starts following the streams and the device tools runtime, once per process. They belong to
     * the process, not to an activity, so background mode works with none on screen: called by the
     * activity and by the background service, the two ways a process starts that need them.
     */
    fun startStreams() {
        if (!streamsStarted.compareAndSet(false, true)) return
        appScope.launch { graph.await().streams.run() }
        // Agent messages received while the app is out of sight (only while the streams run).
        appScope.launch {
            val graph = graph.await()
            val sounds = graph.notificationSounds.sounds.stateIn(this)
            val surface = AndroidMessageNotificationSurface(this@InakiApplication, sounds::value)
            launch { sounds.collect(surface::syncChannels) }
            MessageNotifications(
                graph.live.updates,
                presence.onScreen,
                sessionOf = { serverId, sessionId ->
                    graph.sessions.observe().first().find { it.serverId == serverId && it.session.id == sessionId }
                        ?.let { SessionLabel(it.session.title, it.session.agentId) }
                },
                surface = surface,
                kindLabel = { getString(it.labelRes) },
            ).run()
        }
    }

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            lockSettings.settings.collect(lock::configure)
        }
        // Confirmation notifications live with the process, not with an activity.
        appScope.launch {
            ConfirmationNotificationSync(confirmations.pending, presence.onScreen, AndroidConfirmationSurface(this@InakiApplication)).run()
        }
        // A queue left by a process Android killed is sent once the network allows, without
        // waiting out the backoff of earlier tries.
        OutboxWorker.schedule(this, appScope)
    }

    /** WorkManager starts on demand, the first time something is scheduled. */
    override val workManagerConfiguration: Configuration = Configuration.Builder().build()

    override suspend fun outboxSender(): OutboxSender = graph.await().outboxSender
}
