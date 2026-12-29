package dev.inaki.app.playback

import kotlinx.coroutines.flow.Flow

/**
 * Each persistent session's auto-play switch (audio-autoplay S1) and its listening window (S3),
 * kept on the device only: while it is on, the agent's audio replies in that session play by
 * themselves.
 */
interface AutoPlayStore {
    /** When the session's listening window last opened, in epoch millis; null while its auto-play is off. */
    fun opened(serverId: String, sessionId: String): Flow<Long?>

    /** Turns the session's auto-play on, its window opening [at]. */
    suspend fun turnOn(serverId: String, sessionId: String, at: Long)

    /** Turns the session's auto-play off. */
    suspend fun turnOff(serverId: String, sessionId: String)

    /** The person sent a message in the session: its window opens again [at], if its auto-play is on (S3). */
    suspend fun reopen(serverId: String, sessionId: String, at: Long)
}

/** The listening window (S3): auto-play only up to 7 minutes after the person's last message. */
const val LISTENING_WINDOW_MS = 7 * 60_000L
private const val MINUTE_MS = 60_000L

/** Whole minutes left of a listening window opened at [opened], at [now]; 0 once it ran out. */
fun listeningMinutesLeft(opened: Long, now: Long): Int {
    val left = opened + LISTENING_WINDOW_MS - now
    return if (left <= 0) 0 else ((left + MINUTE_MS - 1) / MINUTE_MS).toInt()
}

/** Milliseconds from [now] until [listeningMinutesLeft] next goes down; null once the window ran out. */
fun untilNextListeningMinute(opened: Long, now: Long): Long? {
    val left = opened + LISTENING_WINDOW_MS - now
    if (left <= 0) return null
    return left - (listeningMinutesLeft(opened, now) - 1) * MINUTE_MS
}
