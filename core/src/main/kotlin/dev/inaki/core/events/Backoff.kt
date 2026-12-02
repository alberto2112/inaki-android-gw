package dev.inaki.core.events

import kotlin.math.pow
import kotlin.random.Random

/** Exponential reconnect delay with a cap and +/- [jitter] spread, so devices do not reconnect in lockstep. */
class Backoff(
    val initialMillis: Long = 1_000,
    val maxMillis: Long = 60_000,
    val factor: Double = 2.0,
    val jitter: Double = 0.2,
    private val random: Random = Random.Default,
) {
    /** Delay before reconnect number [attempt] (0 = first retry). */
    fun delayFor(attempt: Int): Long {
        val base = (initialMillis * factor.pow(attempt.coerceIn(0, 62))).coerceAtMost(maxMillis.toDouble())
        val spread = if (jitter > 0) 1 + jitter * (2 * random.nextDouble() - 1) else 1.0
        return (base * spread).toLong().coerceIn(0, maxMillis)
    }
}
