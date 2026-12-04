package dev.inaki.app

import android.app.Application
import androidx.work.Configuration
import dev.inaki.app.data.outbox.OutboxHost
import dev.inaki.app.data.outbox.OutboxWorker
import dev.inaki.core.outbox.OutboxSender
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

class InakiApplication : Application(), OutboxHost, Configuration.Provider {
    /** Process-wide work that outlives a screen (background refresh after pairing). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Opening the encrypted database touches the Keystore and the disk: never on the main thread. */
    val graph: Deferred<AppGraph> = appScope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
        AppGraph.create(this@InakiApplication, appScope) { OutboxWorker.schedule(this@InakiApplication) }
    }

    override fun onCreate() {
        super.onCreate()
        // A queue left by a process Android killed is sent once the network allows.
        OutboxWorker.schedule(this)
    }

    /** WorkManager starts on demand, the first time something is scheduled. */
    override val workManagerConfiguration: Configuration = Configuration.Builder().build()

    override suspend fun outboxSender(): OutboxSender = graph.await().outboxSender
}
