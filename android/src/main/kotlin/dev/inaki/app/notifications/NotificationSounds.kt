package dev.inaki.app.notifications

import dev.inaki.core.devicetools.AgentKey
import java.security.MessageDigest

/** What a message notification sounds like. */
sealed interface NotificationSound {
    /** The phone's default notification sound: the original `messages` channel. */
    data object SystemDefault : NotificationSound

    data object Silent : NotificationSound

    /** A tone picked from the system's notification tones. */
    data class Tone(val uri: String) : NotificationSound

    fun encode(): String = when (this) {
        SystemDefault -> DEFAULT
        Silent -> SILENT
        is Tone -> TONE + uri
    }

    companion object {
        private const val DEFAULT = "default"
        private const val SILENT = "silent"
        private const val TONE = "tone:"

        /**
         * What the system tone picker returned: no tone is silence, its "Default" entry
         * ([systemDefault]) is the system default, anything else that very tone.
         */
        fun fromPicked(picked: String?, systemDefault: String): NotificationSound = when (picked) {
            null -> Silent
            systemDefault -> SystemDefault
            else -> Tone(picked)
        }

        /** Null when [raw] is not a sound this app wrote. */
        fun decode(raw: String): NotificationSound? = when {
            raw == DEFAULT -> SystemDefault
            raw == SILENT -> Silent
            raw.startsWith(TONE) && raw.length > TONE.length -> Tone(raw.removePrefix(TONE))
            else -> null
        }
    }
}

/**
 * The global sound and the agents that have their own. Android fixes a channel's sound when the
 * channel is created, so each sound is a channel of its own and a notification picks the channel.
 */
data class NotificationSounds(
    val global: NotificationSound = NotificationSound.SystemDefault,
    val agents: Map<AgentKey, NotificationSound> = emptyMap(),
) {
    fun soundFor(serverId: String, agentId: String?): NotificationSound =
        agentId?.let { agents[AgentKey(serverId, it)] } ?: global

    val channelsInUse: Set<String> get() = (agents.values + global).mapTo(mutableSetOf(), ::channelIdFor)

    companion object {
        const val DEFAULT_CHANNEL = "messages"
        const val CHANNEL_PREFIX = "messages_"

        fun channelIdFor(sound: NotificationSound): String = when (sound) {
            NotificationSound.SystemDefault -> DEFAULT_CHANNEL
            NotificationSound.Silent -> CHANNEL_PREFIX + "silent"
            is NotificationSound.Tone -> CHANNEL_PREFIX + "tone_" + shortHash(sound.uri)
        }

        private fun shortHash(text: String): String =
            MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
    }
}
