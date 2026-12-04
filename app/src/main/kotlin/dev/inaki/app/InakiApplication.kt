package dev.inaki.app

import android.app.Application
import android.os.SystemClock
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.work.Configuration
import dev.inaki.app.data.lock.AppLock
import dev.inaki.app.data.lock.LockSettingsStore
import dev.inaki.app.data.outbox.OutboxHost
import dev.inaki.app.data.outbox.OutboxWorker
import dev.inaki.core.outbox.OutboxSender
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

class InakiApplication : Application(), OutboxHost, Configuration.Provider {
    /** Process-wide work that outlives a screen (background refresh after pairing). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Opening the encrypted database touches the Keystore and the disk: never on the main thread. */
    val graph: Deferred<AppGraph> = appScope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
        AppGraph.create(this@InakiApplication, appScope) { OutboxWorker.schedule(this@InakiApplication) }
    }

    /** The app lock (S13): read apart from the database, so it is known long before that opens. */
    val lockSettings by lazy {
        LockSettingsStore(
            PreferenceDataStoreFactory.create(scope = CoroutineScope(appScope.coroutineContext + Dispatchers.IO)) {
                preferencesDataStoreFile("settings")
            },
        )
    }
    val lock = AppLock(SystemClock::elapsedRealtime)

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            lockSettings.settings.collect(lock::configure)
        }
        // A queue left by a process Android killed is sent once the network allows.
        OutboxWorker.schedule(this)
    }

    /** WorkManager starts on demand, the first time something is scheduled. */
    override val workManagerConfiguration: Configuration = Configuration.Builder().build()

    override suspend fun outboxSender(): OutboxSender = graph.await().outboxSender
}
