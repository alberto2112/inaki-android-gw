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
