package dev.inaki.app.devicetools

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest

/** The one place that decides whether the servers' event streams are followed (S11). */
object StreamPolicy {
    /** With the app visible always; out of sight only when the user asked for background mode. */
    fun follow(visible: Boolean, background: Boolean): Boolean = visible || background
}

/** Runs [streams] exactly while [StreamPolicy] says to, restarting it each time that turns on. */
class StreamHost(
    private val visible: Flow<Boolean>,
    private val background: Flow<Boolean>,
    private val streams: suspend () -> Unit,
) {
    suspend fun run() {
        combine(visible, background, StreamPolicy::follow).distinctUntilChanged().collectLatest { follow ->
            if (follow) streams()
        }
    }
}
