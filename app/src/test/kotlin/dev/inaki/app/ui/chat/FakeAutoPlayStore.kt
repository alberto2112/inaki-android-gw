package dev.inaki.app.ui.chat

import dev.inaki.app.playback.AutoPlayStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** Auto-play switches in memory, by "server/session". */
class FakeAutoPlayStore(initial: Map<String, Long> = emptyMap()) : AutoPlayStore {
    val opened = MutableStateFlow(initial)

    override fun opened(serverId: String, sessionId: String): Flow<Long?> = opened.map { it["$serverId/$sessionId"] }

    override suspend fun turnOn(serverId: String, sessionId: String, at: Long) {
        opened.value = opened.value + ("$serverId/$sessionId" to at)
    }

    override suspend fun turnOff(serverId: String, sessionId: String) {
        opened.value = opened.value - "$serverId/$sessionId"
    }

    override suspend fun reopen(serverId: String, sessionId: String, at: Long) {
        val key = "$serverId/$sessionId"
        if (key in opened.value) opened.value = opened.value + (key to at)
    }
}
