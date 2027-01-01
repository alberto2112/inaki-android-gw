package dev.inaki.desktop.notices

import dev.inaki.app.notifications.IncomingMessage
import dev.inaki.desktop.mac.Dock
import dev.nucleusframework.notification.AuthorizationOption
import dev.nucleusframework.notification.DeliveredNotification
import dev.nucleusframework.notification.NotificationAction
import dev.nucleusframework.notification.NotificationCenter
import dev.nucleusframework.notification.NotificationCenterDelegate
import dev.nucleusframework.notification.NotificationContent
import dev.nucleusframework.notification.NotificationRequest
import dev.nucleusframework.notification.NotificationResponse
import dev.nucleusframework.notification.NotificationSound
import dev.nucleusframework.notification.PresentationOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * The notifications of macOS and the number on the Dock. Only for the packaged app: the system tells
 * apps apart by their bundle. Made before the app starts, or the click that opened it would be lost.
 */
internal class MacNotices(
    /** A notification of that session (its server and its id) was clicked, or one of no session. From any thread. */
    private val onOpen: (session: Pair<String, String>?) -> Unit,
) : Notices {
    /** The ones shown of each session, by the name the system knows them. */
    private val shown = ConcurrentHashMap<String, Set<String>>()
    private val nameless = AtomicLong()

    init {
        NotificationCenter.setDelegate(
            object : NotificationCenterDelegate {
                // With the window closed the app may still be the active one, and the system would keep quiet.
                override fun willPresent(notification: DeliveredNotification) =
                    setOf(PresentationOption.BANNER, PresentationOption.LIST, PresentationOption.SOUND)

                override fun didReceive(response: NotificationResponse) {
                    if (response.actionIdentifier != NotificationAction.DEFAULT_ACTION_IDENTIFIER) return
                    val thread = response.notification.threadIdentifier
                    if (thread == QUESTIONS) onOpen(null) else sessionOf(thread)?.let(onOpen)
                }
            },
        )
    }

    override fun begin() {
        // Those of an earlier run: what was read since is not known here, and the list tells the rest.
        NotificationCenter.removeAllDeliveredNotifications()
        NotificationCenter.requestAuthorization(setOf(AuthorizationOption.ALERT, AuthorizationOption.SOUND, AuthorizationOption.BADGE)) { _, _ -> }
    }

    override fun show(message: IncomingMessage) {
        val thread = threadOf(message.serverId, message.sessionId)
        val id = "$thread/${message.messageId ?: "new-${nameless.incrementAndGet()}"}"
        shown.merge(thread, setOf(id), Set<String>::plus)
        NotificationCenter.add(
            NotificationRequest(
                id,
                NotificationContent(
                    title = message.title.orEmpty(),
                    body = message.text,
                    sound = NotificationSound.Default,
                    threadIdentifier = thread,
                ),
            ),
        )
    }

    override fun clear(serverId: String, sessionId: String) {
        shown.remove(threadOf(serverId, sessionId))?.let { NotificationCenter.removeDeliveredNotifications(it.toList()) }
    }

    override fun keepOnly(serverIds: Set<String>) {
        shown.keys.mapNotNull(::sessionOf).filter { it.first !in serverIds }.forEach { clear(it.first, it.second) }
    }

    override fun unread(count: Int) = Dock.badge(count)

    override fun ask(id: Long, title: String, text: String) = NotificationCenter.add(
        NotificationRequest("$QUESTIONS-$id", NotificationContent(title = title, body = text, sound = NotificationSound.Default, threadIdentifier = QUESTIONS)),
    )

    override fun withdraw(id: Long) {
        // One just asked for may not be shown yet.
        NotificationCenter.removePendingNotifications(listOf("$QUESTIONS-$id"))
        NotificationCenter.removeDeliveredNotifications(listOf("$QUESTIONS-$id"))
    }

    internal companion object {
        /** The thread of the questions: the one of a session has a slash. */
        private const val QUESTIONS = "questions"

        /** The id of a server is ours and has no slash. */
        fun threadOf(serverId: String, sessionId: String) = "$serverId/$sessionId"

        fun sessionOf(thread: String): Pair<String, String>? =
            if ('/' in thread) thread.substringBefore('/') to thread.substringAfter('/') else null
    }
}
