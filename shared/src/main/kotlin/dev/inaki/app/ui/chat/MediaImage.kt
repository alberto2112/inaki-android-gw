package dev.inaki.app.ui.chat

import java.io.File

/**
 * An attachment image as Coil's model (S6): [load] gets its file from the media cache, downloading
 * it once if needed. Two models with the same [key] (server and file id) are the same image.
 */
class MediaImage(val key: String, val load: suspend () -> File?) {
    override fun equals(other: Any?) = other is MediaImage && other.key == key

    override fun hashCode() = key.hashCode()
}
