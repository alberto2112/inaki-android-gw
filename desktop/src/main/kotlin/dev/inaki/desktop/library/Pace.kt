package dev.inaki.desktop.library

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Lets [many] requests of a kind go to each server in any [windowMs], and has the rest wait in the
 * order they came. A server takes some 60 in a minute, whatever they are: a window full of pictures
 * would leave none for the messages.
 */
internal class Pace(
    private val many: Int = 30,
    private val windowMs: Long = 60_000,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private class Line {
        val turn = Mutex()
        val gone = ArrayDeque<Long>()
    }

    private val lines = ConcurrentHashMap<String, Line>()

    /** Returns when another one may go to [server]. Whoever stops waiting takes no place. */
    suspend fun turn(server: String) {
        val line = lines.getOrPut(server, ::Line)
        line.turn.withLock {
            if (line.gone.size == many) {
                delay(line.gone.first() + windowMs - now())
                line.gone.removeFirst()
            }
            line.gone += now()
        }
    }
}
