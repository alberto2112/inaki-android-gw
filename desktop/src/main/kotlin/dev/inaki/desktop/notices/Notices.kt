package dev.inaki.desktop.notices

import dev.inaki.app.notifications.AttachmentKind
import dev.inaki.app.notifications.IncomingMessage
import dev.inaki.app.notifications.MessageNotificationSurface
import dev.inaki.app.notifications.SessionLabel
import dev.inaki.core.servers.CachedSession
import dev.inaki.desktop.resources.Res
import dev.inaki.desktop.resources.inbox_title
import dev.inaki.desktop.resources.kind_artifact
import dev.inaki.desktop.resources.kind_audio
import dev.inaki.desktop.resources.kind_document
import dev.inaki.desktop.resources.kind_photo
import dev.inaki.desktop.resources.kind_video
import dev.inaki.desktop.resources.session_untitled
import org.jetbrains.compose.resources.getString

/** What the system shows of the app outside its window. */
interface Notices : MessageNotificationSurface {
    /** From now on there may be something to show: the system asks the person, the first time. */
    fun begin()

    /** How many messages nobody has read, in every session. On the main thread. */
    fun unread(count: Int)

    /** These are the servers there are: what any other said is taken away. */
    fun keepOnly(serverIds: Set<String>)

    /** An agent waits for an answer that is given in the window, until [withdraw]. Only where commands are run: the Mac. */
    fun ask(id: Long, title: String, text: String) = Unit

    fun withdraw(id: Long) = Unit
}

/** For where there is nowhere to show them. */
object NoNotices : Notices {
    override fun begin() = Unit
    override fun unread(count: Int) = Unit
    override fun keepOnly(serverIds: Set<String>) = Unit
    override fun show(message: IncomingMessage) = Unit
    override fun clear(serverId: String, sessionId: String) = Unit
}

/** The words for each kind of file in the person's language. */
internal suspend fun kindNames(): Map<AttachmentKind, String> = AttachmentKind.entries.associateWith {
    getString(it.label())
}

internal fun AttachmentKind.label() = when (this) {
    AttachmentKind.AUDIO -> Res.string.kind_audio
    AttachmentKind.PHOTO -> Res.string.kind_photo
    AttachmentKind.VIDEO -> Res.string.kind_video
    AttachmentKind.DOCUMENT -> Res.string.kind_document
    AttachmentKind.ARTIFACT -> Res.string.kind_artifact
}

/** The session under the name the list gives it. */
internal suspend fun CachedSession.label() = SessionLabel(
    session.title?.takeIf { it.isNotBlank() } ?: getString(if (session.isInbox) Res.string.inbox_title else Res.string.session_untitled),
    session.agentId,
)
