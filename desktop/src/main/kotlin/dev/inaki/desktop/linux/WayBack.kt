package dev.inaki.desktop.linux

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Whether a window that is closed can be brought back: from the tray, if the desktop has one. It is
 * asked each time, as one may be added or taken away, and never from the thread that draws. A
 * desktop that does not answer is taken to be as it was the last time it did.
 */
internal class WayBack(private val asking: CoroutineDispatcher = Dispatchers.IO, private val ask: () -> Boolean? = LinuxDesktop::hasTray) {
    @Volatile
    private var last = false

    suspend fun isThere(): Boolean = withContext(asking) { ask()?.also { last = it } ?: last }
}
