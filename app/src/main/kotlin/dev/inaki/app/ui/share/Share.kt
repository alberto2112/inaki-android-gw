package dev.inaki.app.ui.share

/** One file another app shared (RF-I6); [ref] is how the app reads it back (a content URI). */
data class SharedFile(val ref: String, val name: String, val mime: String, val size: Long?)

/** What another app shared: text (a link, a note), files, or both. */
data class SharedContent(val text: String?, val files: List<SharedFile>) {
    val isEmpty: Boolean get() = text.isNullOrBlank() && files.isEmpty()
}

/** Where a share goes. */
sealed interface ShareTarget {
    data class Session(val serverId: String, val sessionId: String, val title: String?) : ShareTarget

    data class Ephemeral(val serverId: String, val ephId: String) : ShareTarget

    /** A session still to be created, once the person sends. */
    data class New(val serverId: String, val agentId: String, val ephemeral: Boolean) : ShareTarget
}

/** A share on its way to the chat that will send it. */
data class Handoff(val target: ShareTarget, val text: String, val files: List<SharedFile>)

/** Passes one share from the picker to the chat it opens. */
class ShareHandoffs {
    private var pending: Handoff? = null

    @Synchronized
    fun put(handoff: Handoff) {
        pending = handoff
    }

    /** The share for [target], once; null if there is none for it. */
    @Synchronized
    fun take(target: ShareTarget): Handoff? = pending?.takeIf { it.target == target }?.also { pending = null }
}
