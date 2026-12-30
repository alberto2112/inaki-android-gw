package dev.inaki.desktop.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.net.NetworkInterface
import java.net.SocketException

/**
 * Tells when the open connections are probably dead though nothing said so: the computer slept, or
 * its network is another one (or none). Left alone they would look alive for up to a minute.
 *
 * Sleep is seen by comparing two clocks, as [ticking] stops while the computer sleeps. A timer that
 * fires late proves nothing: macOS holds back the timers of an app nobody is looking at.
 */
fun interruptions(
    clock: () -> Long = System::currentTimeMillis,
    ticking: () -> Long = { System.nanoTime() / 1_000_000 },
    network: () -> Set<String> = ::addresses,
): Flow<Unit> = flow {
    var asleep = clock() - ticking()
    var where = network()
    while (true) {
        delay(LOOK_EVERY_MS)
        val asleepNow = clock() - ticking()
        val whereNow = network()
        val interrupted = asleepNow - asleep > SLEPT_MS || whereNow != where
        asleep = asleepNow
        where = whereNow
        if (interrupted) emit(Unit)
    }
}.flowOn(Dispatchers.IO)

/** The addresses this computer has on its networks; none without one. */
private fun addresses(): Set<String> = try {
    NetworkInterface.networkInterfaces()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses() }
        .filter { !it.isLinkLocalAddress }
        .map { it.hostAddress }
        .toList().toSet()
} catch (_: SocketException) {
    // An interface that went away while it was being read.
    emptySet()
}

private const val LOOK_EVERY_MS = 3_000L

/** Shorter than this is a clock being set right, or a sleep no connection notices. */
private const val SLEPT_MS = 10_000L
