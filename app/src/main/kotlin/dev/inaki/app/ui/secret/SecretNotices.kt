package dev.inaki.app.ui.secret

import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.servers.LiveUpdate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** The [text] of a registration token. Its own class, so two equal texts are still two notices. */
class SecretNotice(val text: String)

/**
 * The registration tokens the servers sent (`secret.notice`), until the person closes each one.
 * Only in memory: no server repeats them and this device never stores them.
 */
class SecretNotices {
    private val mutable = MutableStateFlow<List<SecretNotice>>(emptyList())
    val pending: StateFlow<List<SecretNotice>> = mutable.asStateFlow()

    suspend fun follow(updates: Flow<LiveUpdate>) = updates.collect { live ->
        val event = (live.update as? StreamUpdate.Event)?.event
        if (event is ServerEvent.SecretNotice) mutable.update { it + SecretNotice(event.text) }
    }

    fun close(notice: SecretNotice) = mutable.update { it - notice }
}
