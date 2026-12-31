package dev.inaki.desktop.notices

import dev.inaki.app.notifications.IncomingMessage
import dev.inaki.desktop.linux.LinuxDesktop
import dev.inaki.desktop.resources.Res
import dev.inaki.desktop.resources.file_open
import dev.nucleusframework.notification.linux.LinuxNotificationCenter
import dev.nucleusframework.notification.linux.LinuxNotificationListener
import dev.nucleusframework.notification.linux.Notification
import dev.nucleusframework.notification.linux.NotificationAction
import dev.nucleusframework.notification.linux.NotificationHints
import dev.nucleusframework.notification.linux.NotificationSound
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** What the desktop does with a notice: [LinuxNotificationCenter], or one for the tests. */
internal interface NoticeBoard {
    /** Whether it reads marks in the text, as in a page: then the ones of a message are not to be. */
    val readsMarks: Boolean

    /** The number it gives it, or 0 when it was not shown. */
    fun show(title: String, text: String): Int
    fun close(id: Int)

    /** Tells the number of each one clicked. From any thread. */
    fun listen(onClick: (Int) -> Unit)
}

/**
 * The notices of a Linux desktop, and the number on the launcher. No desktop asks the person before.
 *
 * All that is asked of the desktop goes through [turns], one thing after another: it may take long to
 * answer, or have nobody to show notices, and the messages that arrive do not wait for it.
 */
internal class LinuxNotices(
    private val board: NoticeBoard = FreedesktopBoard,
    private val badge: (Int) -> Unit = LinuxDesktop::badge,
    private val turns: Executor = Executors.newSingleThreadExecutor { Thread(it, "notices").apply { isDaemon = true } },
    /** A notice of that session (its server and its id) was clicked. From any thread. */
    private val onOpen: (session: Pair<String, String>) -> Unit,
) : Notices {
    /** Whose each one is, until its session is read: some desktops say it was closed before saying it was clicked. */
    private val shown = mutableMapOf<Int, Pair<String, String>>()

    // Its turn comes after the notice it is about is kept.
    override fun begin() = inTurn { board.listen { id -> inTurn { shown[id]?.let(onOpen) } } }

    override fun show(message: IncomingMessage) = inTurn {
        // Asked each time: whoever shows them may start after the app.
        val text = if (board.readsMarks) message.text.withoutMarks() else message.text
        val id = board.show(message.title.orEmpty(), text)
        if (id != 0) shown[id] = message.serverId to message.sessionId
    }

    override fun clear(serverId: String, sessionId: String) = close { it == serverId to sessionId }

    override fun keepOnly(serverIds: Set<String>) = close { it.first !in serverIds }

    override fun unread(count: Int) = badge(count)

    private fun close(which: (Pair<String, String>) -> Boolean) = inTurn {
        val gone = shown.filterValues(which).keys.toList()
        shown -= gone.toSet()
        gone.forEach(board::close)
    }

    /** A notice that fails is only one that is not seen: the ones after still have their turn. */
    private fun inTurn(what: () -> Unit) = turns.execute { runCatching(what).onFailure { it.printStackTrace() } }
}

/** This text for who reads marks in it, to be seen as it is. */
internal fun String.withoutMarks() = replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

private object FreedesktopBoard : NoticeBoard {
    private val open by lazy { runBlocking { getString(Res.string.file_open) } }

    override val readsMarks get() = "body-markup" in LinuxNotificationCenter.getCapabilities()

    override fun show(title: String, text: String) = LinuxNotificationCenter.notify(
        Notification(
            appName = "Iñaki",
            summary = title,
            body = text,
            // The click on the notice itself. Some desktops, such as XFCE, show it as a button too.
            actions = listOf(NotificationAction(NotificationAction.DEFAULT_KEY, open)),
            hints = NotificationHints(
                category = "im.received",
                desktopEntry = LinuxDesktop.entry,
                soundName = NotificationSound.Notification.MESSAGE_NEW_INSTANT,
            ),
        ),
    )

    override fun close(id: Int) = LinuxNotificationCenter.closeNotification(id)

    override fun listen(onClick: (Int) -> Unit) = LinuxNotificationCenter.addListener(
        object : LinuxNotificationListener {
            override fun onActionInvoked(notificationId: Int, actionKey: String) = onClick(notificationId)
        },
    )
}
