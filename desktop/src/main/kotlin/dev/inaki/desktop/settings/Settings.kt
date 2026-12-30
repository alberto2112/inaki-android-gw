package dev.inaki.desktop.settings

import dev.inaki.app.data.audio.AudioSettingsStore
import dev.inaki.app.data.media.MediaCache
import dev.inaki.app.data.media.MediaCacheLimit
import dev.inaki.app.data.media.MediaCacheSettings
import dev.inaki.app.data.view.SessionGrouping
import dev.inaki.app.data.view.ViewSettingsStore
import dev.inaki.core.devicetools.AgentKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** What the person chooses of the app, on this computer only. A change is kept though its screen is left. */
class Settings internal constructor(
    private val view: ViewSettingsStore,
    private val audio: AudioSettingsStore,
    private val storage: MediaCacheSettings,
    private val media: MediaCache,
    private val scope: CoroutineScope,
) {
    val grouping: Flow<SessionGrouping> get() = view.sessionGrouping
    val lastMessage: Flow<Boolean> get() = view.lastMessagePreview
    val cascade: Flow<Boolean> get() = audio.cascade
    val cacheLimit: Flow<MediaCacheLimit> get() = storage.limit

    /** What the downloaded files take now, in bytes. */
    val cacheUsage: StateFlow<Long> get() = media.usage

    val serverOrder: Flow<List<String>> get() = view.serverOrder
    val agentOrder: Flow<List<AgentKey>> get() = view.agentOrder

    fun setGrouping(grouping: SessionGrouping) = change { view.setSessionGrouping(grouping) }
    fun setLastMessage(on: Boolean) = change { view.setLastMessagePreview(on) }
    fun setCascade(on: Boolean) = change { audio.setCascade(on) }
    fun setCacheLimit(limit: MediaCacheLimit) = change { storage.setLimit(limit) }

    /** Deletes what can be downloaded again, but for what is in use. */
    fun clearCache() = change { media.clear() }

    suspend fun setServerOrder(ids: List<String>) = view.setServerOrder(ids)
    suspend fun setAgentOrder(agents: List<AgentKey>) = view.setAgentOrder(agents)

    private fun change(what: suspend () -> Unit) {
        scope.launch { what() }
    }
}
