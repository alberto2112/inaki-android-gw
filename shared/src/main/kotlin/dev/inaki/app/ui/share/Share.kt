package dev.inaki.app.ui.share

import java.net.URI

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

/** A shared link in two parts, so the site is read at a glance. */
data class SharedLink(val site: String, val rest: String)

/** [text] as a link when it is a web address and nothing else. */
fun sharedLink(text: String): SharedLink? {
    val uri = runCatching { URI(text.trim()) }.getOrNull() ?: return null
    if (uri.scheme?.lowercase() !in setOf("http", "https")) return null
    val site = uri.host?.removePrefix("www.") ?: return null
    val rest = listOfNotNull(uri.rawPath?.takeUnless { it == "/" }, uri.rawQuery?.let { "?$it" }, uri.rawFragment?.let { "#$it" })
    return SharedLink(site, rest.joinToString(""))
}
