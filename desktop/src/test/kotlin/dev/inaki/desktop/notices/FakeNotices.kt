package dev.inaki.desktop.notices

import dev.inaki.app.notifications.IncomingMessage
import java.util.concurrent.CopyOnWriteArrayList

internal class FakeNotices : Notices {
    /** The ones the system would be showing. */
    val shown = CopyOnWriteArrayList<IncomingMessage>()

    @Volatile
    var begun = 0

    /** The number on the icon. */
    @Volatile
    var count = 0

    /** The questions the system would be showing, by id: what each says. */
    val questions = java.util.concurrent.ConcurrentHashMap<Long, String>()

    override fun ask(id: Long, title: String, text: String) {
        questions[id] = "$title: $text"
    }

    override fun withdraw(id: Long) {
        questions -= id
    }

    override fun begin() {
        begun++
    }

    override fun unread(count: Int) {
        this.count = count
    }

    override fun keepOnly(serverIds: Set<String>) {
        shown.removeIf { it.serverId !in serverIds }
    }

    override fun show(message: IncomingMessage) {
        shown += message
    }

    override fun clear(serverId: String, sessionId: String) {
        shown.removeIf { it.serverId == serverId && it.sessionId == sessionId }
    }
}
