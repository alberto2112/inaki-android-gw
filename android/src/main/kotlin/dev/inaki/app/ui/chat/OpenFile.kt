package dev.inaki.app.ui.chat

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

/**
 * A cached file the chat screen is asked to open in the system's app (S9), or to [share] through
 * the system's share sheet. [pin] keeps it in the cache until the other app was started (the chat
 * closes it then).
 */
data class OpenRequest(
    val file: File,
    val name: String,
    val mime: String,
    val pin: AutoCloseable = AutoCloseable {},
    val share: Boolean = false,
)

/**
 * `ACTION_VIEW` for [request]: a FileProvider URI of the cached file, readable (not writable) by
 * the app that handles it. Only files of the media cache can be handed out. The screen starts it
 * and tells the person if no app can handle it.
 */
internal fun viewIntent(context: Context, request: OpenRequest): Intent {
    val uri = cachedFileUri(context, request.file)
    return Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, viewMimeType(request.mime, request.name))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

/**
 * `ACTION_SEND` for [request]: the cached file as its stream, readable (not writable) by the app
 * the person picks. The URI also goes in the clip data, which is how a chooser passes the grant on.
 * The screen wraps it in a chooser.
 */
internal fun shareIntent(context: Context, request: OpenRequest): Intent {
    val uri = cachedFileUri(context, request.file)
    return Intent(Intent.ACTION_SEND)
        .setType(viewMimeType(request.mime, request.name))
        .putExtra(Intent.EXTRA_STREAM, uri)
        .apply { clipData = ClipData.newRawUri(request.name, uri) }
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

/** A FileProvider URI of a file of the media cache; no other file can be handed out. */
private fun cachedFileUri(context: Context, file: File): Uri {
    val root = File(context.cacheDir, "media").canonicalFile
    require(file.canonicalFile.path.startsWith(root.path + File.separator)) { "Not a file of the media cache" }
    return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
}

/** The type to open a file as: the one the server declared, unless it is generic, then the one its name says. */
internal fun viewMimeType(declared: String, name: String): String {
    val specific = declared.trim().takeIf { it.isNotEmpty() && !it.equals("application/octet-stream", ignoreCase = true) }
    if (specific != null) return specific
    val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "*/*"
}
