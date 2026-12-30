package dev.inaki.app.ui.chat

import dev.inaki.core.api.Attachment
import java.util.Locale

/** A file's kind for people: its extension (`OGG`, `PDF`), else its mime subtype; null when neither says. */
fun typeLabel(file: Attachment): String? {
    val ext = file.name.substringAfterLast('.', "").takeIf { it.length in 1..5 && it.all(Char::isLetterOrDigit) }
    val sub = file.mime.substringAfter('/', "").substringBefore(';').takeIf { it.isNotBlank() && it.length <= 8 }
    return (ext ?: sub)?.uppercase(Locale.ROOT)
}

/** "2,3 MB" in the device's locale. */
fun readableSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024))
    bytes >= 1024 -> String.format(Locale.getDefault(), "%d KB", bytes / 1024)
    else -> "$bytes B"
}

/** Width over height as the server told it, so the space can be reserved before the image loads. */
val Attachment.aspectRatio: Float?
    get() {
        val w = width ?: return null
        val h = height ?: return null
        return if (w > 0 && h > 0) w.toFloat() / h else null
    }
