package dev.inaki.app.data.share

import androidx.core.net.toUri
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat
import dev.inaki.app.ui.share.SharedContent
import dev.inaki.app.ui.share.SharedFile
import dev.inaki.core.api.Upload
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import java.io.IOException

/** What a `SEND` / `SEND_MULTIPLE` intent carries (RF-I6); null for any other intent. */
fun sharedContent(intent: Intent, resolver: ContentResolver): SharedContent? {
    val uris = when (intent.action) {
        Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        Intent.ACTION_SEND_MULTIPLE ->
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else -> return null
    }
    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
    val files = uris.mapIndexed { index, uri -> describe(uri, index, resolver, intent.type) }
    return SharedContent(text, files)
}

/** A content URI as a file to send: its name, type and size as its provider tells them. */
fun describe(uri: Uri, index: Int, resolver: ContentResolver, intentType: String? = null): SharedFile {
    var name: String? = null
    var size: Long? = null
    runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                name = cursor.getString(0)
                size = if (cursor.isNull(1)) null else cursor.getLong(1)
            }
        }
    }
    val mime = resolver.getType(uri) ?: intentType?.takeUnless { it.endsWith("/*") } ?: OCTET_STREAM
    return SharedFile(uri.toString(), name ?: uri.lastPathSegment ?: "file-${index + 1}", mime, size)
}

/**
 * Reads a shared file from its content URI while it is uploaded: nothing is copied to the
 * device. The size is left unknown, since a provider's reported size is not always exact.
 */
fun SharedFile.upload(resolver: ContentResolver): Upload {
    val uri = ref.toUri()
    val type = mime.toMediaTypeOrNull()
    return Upload(
        name,
        mime,
        object : RequestBody() {
            override fun contentType() = type

            override fun writeTo(sink: BufferedSink) {
                // A provider may refuse with an unchecked exception (a grant that is gone). On
                // OkHttp's thread that would crash the app: it is an I/O failure of this upload.
                val stream = try {
                    resolver.openInputStream(uri)
                } catch (refused: SecurityException) {
                    throw IOException("Cannot read $name", refused)
                } catch (refused: IllegalArgumentException) {
                    throw IOException("Cannot read $name", refused)
                } ?: throw IOException("Cannot read $name")
                stream.source().use { sink.writeAll(it) }
            }
        },
    )
}

private const val OCTET_STREAM = "application/octet-stream"
