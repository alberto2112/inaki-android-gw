package dev.inaki.app.notifications

import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.servers.LiveUpdate
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.stateIn

/** One agent message to show while the app is out of sight. */
data class IncomingMessage(
    val serverId: String,
    val sessionId: String,
    val messageId: Long?,
    val title: String?,
    /** The agent of the session, which picks the sound; null when the session is not known yet. */
    val agentId: String?,
    /** Already truncated to [MessageNotifications.PREVIEW_CHARS]. */
    val text: String,
)

/** What the session list knows about a session. */
data class SessionLabel(val title: String?, val agentId: String?)

/** Where a received message shows up while the app is not on screen. */
interface MessageNotificationSurface {
    fun show(message: IncomingMessage)

    /** Removes every notification of that session. */
    fun clear(serverId: String, sessionId: String)
}

/**
 * One notification per agent message received while the app is not on screen. A session
 * read (unread back to 0, here or on another device) or deleted takes its notifications away.
 * Only works while the streams run, so out of sight only in background mode.
 */
class MessageNotifications(
    private val updates: Flow<LiveUpdate>,
    private val onScreen: Flow<Boolean>,
    private val sessionOf: suspend (serverId: String, sessionId: String) -> SessionLabel?,
    private val surface: MessageNotificationSurface,
    /** How a preview names a file's kind; English by default, the app's language in the app. */
    private val kindLabel: (AttachmentKind) -> String = { it.name.lowercase() },
) {
    suspend fun run() = coroutineScope {
        val visible = onScreen.stateIn(this)
        updates.collect { live ->
            when (val event = (live.update as? StreamUpdate.Event)?.event) {
                is ServerEvent.MessageCreated -> {
                    val message = event.message
                    if (visible.value || message.role != AGENT_ROLE) return@collect
                    val text = messagePreview(message, kindLabel)
                    if (text.isEmpty()) return@collect
                    val session = sessionOf(live.serverId, event.sessionId)
                    surface.show(IncomingMessage(live.serverId, event.sessionId, message.id, session?.title, session?.agentId, text))
                }
                is ServerEvent.UnreadChanged -> if (event.unread == 0) surface.clear(live.serverId, event.sessionId)
                is ServerEvent.SessionDeleted -> surface.clear(live.serverId, event.sessionId)
                else -> Unit
            }
        }
    }

    companion object {
        const val PREVIEW_CHARS = 200
        private const val AGENT_ROLE = "assistant"
        private val MARKUP = Regex("""(^|\s)#{1,6}\s|\*\*|__|`+""")
        private val SPACES = Regex("""\s+""")

        /** Markdown markers dropped, whitespace on one line, cut at [PREVIEW_CHARS]. */
        fun preview(content: String): String {
            val flat = content.replace(MARKUP, " ").replace(SPACES, " ").trim()
            return if (flat.length <= PREVIEW_CHARS) flat else flat.take(PREVIEW_CHARS).trimEnd() + "…"
        }
    }
}
