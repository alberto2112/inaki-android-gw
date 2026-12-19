package dev.inaki.app.ui.artifact

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import dev.inaki.app.R
import dev.inaki.app.ui.chat.Loaded
import dev.inaki.app.ui.theme.InakiTheme
import dev.inaki.core.artifacts.ArtifactResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * An `.iart` opened from another app (artifacts-iart): a file manager, or a document received on
 * Telegram. Full screen, with no server and no session: the file is unpacked on the device and
 * shown only if it is an artifact (`index.html` at its root), whatever mime it came with.
 */
class ArtifactActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val uri = intent?.data?.takeIf(::isOpenableArtifactUri)
        val title = uri?.let(::displayName) ?: getString(R.string.artifact_viewer_label)
        setContent {
            InakiTheme {
                val state by produceState<Loaded<ArtifactResult>>(Loaded.Loading, uri) {
                    value = uri?.let { read(it) }?.let { Loaded.Ready(it) } ?: Loaded.Failed
                }
                ArtifactScreen(title, state, onClose = ::finish)
            }
        }
    }

    /** Only after [isOpenableArtifactUri]: the stream is opened with the app's own permissions. */
    private suspend fun read(uri: Uri): ArtifactResult? = withContext(Dispatchers.IO) {
        if (!isOpenableArtifactUri(uri)) return@withContext null
        runCatching { contentResolver.openInputStream(uri)?.use(artifactStore(this@ArtifactActivity)::open) }.getOrNull()
    }

    /** The name the other app gives the file, or the last part of its path. */
    private fun displayName(uri: Uri): String? =
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment
}

/**
 * Whether another app's URI may be opened: `content://` only. This activity is exported and reads
 * with the app's own permissions, so a `file://` URI (or any other scheme) could make it read the
 * app's private files on that app's behalf.
 */
internal fun isOpenableArtifactUri(uri: Uri): Boolean = uri.scheme.equals("content", ignoreCase = true)
