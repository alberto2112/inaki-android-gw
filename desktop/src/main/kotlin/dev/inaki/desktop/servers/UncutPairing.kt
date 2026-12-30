package dev.inaki.desktop.servers

import dev.inaki.app.ui.servers.ServerActions
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerResult
import dev.inaki.core.tls.Fingerprint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Pairs in [scope], not in the form that asked: a registration token works once, and closing the
 * window between the server taking it and this computer keeping the answer would lose it.
 */
class UncutPairing(private val actions: ServerActions, private val scope: CoroutineScope) : ServerActions by actions {
    private val running = ConcurrentHashMap.newKeySet<Deferred<*>>()

    override suspend fun pair(id: String, code: String, confirmed: Fingerprint?): ServerResult<Server> {
        val pairing = scope.async { actions.pair(id, code, confirmed) }
        running += pairing
        pairing.invokeOnCompletion { running -= pairing }
        return pairing.await()
    }

    /** Waits for the pairings on their way, not forever: a server may never answer. */
    suspend fun finish() {
        withTimeoutOrNull(WAIT_MILLIS) { running.toList().joinAll() }
    }

    private companion object {
        const val WAIT_MILLIS = 10_000L
    }
}
