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
}
