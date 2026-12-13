package dev.inaki.app.ui.chat

import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

/**
 * A cached file the chat screen is asked to open in the system's app (S9). [pin] keeps it in the
 * cache until the viewer was started (the chat closes it then).
 */
data class OpenRequest(val file: File, val name: String, val mime: String, val pin: AutoCloseable = AutoCloseable {})

/**
 * `ACTION_VIEW` for [request]: a FileProvider URI of the cached file, readable (not writable) by
 * the app that handles it. Only files of the media cache can be handed out. The screen starts it
 * and tells the person if no app can handle it.
 */
internal fun viewIntent(context: Context, request: OpenRequest): Intent {
    val root = File(context.cacheDir, "media").canonicalFile
    require(request.file.canonicalFile.path.startsWith(root.path + File.separator)) { "Not a file of the media cache" }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", request.file)
    return Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, viewMimeType(request.mime, request.name))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

/** The type to open a file as: the one the server declared, unless it is generic, then the one its name says. */
internal fun viewMimeType(declared: String, name: String): String {
    val specific = declared.trim().takeIf { it.isNotEmpty() && !it.equals("application/octet-stream", ignoreCase = true) }
    if (specific != null) return specific
    val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "*/*"
}
