package dev.inaki.app

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

class InakiApplication : Application() {
    /** Process-wide work that outlives a screen (background refresh after pairing). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Opening the encrypted database touches the Keystore and the disk: never on the main thread. */
    val graph: Deferred<AppGraph> = appScope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
        AppGraph.create(this@InakiApplication, appScope)
    }
}
