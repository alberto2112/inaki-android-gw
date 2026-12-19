package dev.inaki.app.ui.artifact

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.inaki.app.R
import dev.inaki.app.ui.chat.Loaded
import dev.inaki.app.ui.theme.InakiTheme
import dev.inaki.core.artifacts.ArtifactFormat
import dev.inaki.core.artifacts.ArtifactProblem
import dev.inaki.core.artifacts.ArtifactResult
import java.io.File

/**
 * A chat's artifact full screen (artifacts-iart): its own screen over the chat rather than a dialog
 * inside the chat list, so the list's inline page is never taken apart mid-frame and the viewer
 * outlives its message scrolling away. Not exported: only the app opens it, with a folder of its
 * own artifacts cache.
 */
class ArtifactViewerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val title = intent.getStringExtra(EXTRA_TITLE) ?: getString(R.string.artifact_viewer_label)
        val root = intent.getStringExtra(EXTRA_ROOT)?.let(::File)
        val result = when {
            root == null || !isArtifactFolder(File(cacheDir, ARTIFACTS), root) -> ArtifactResult.Invalid(ArtifactProblem.UNREADABLE)
            else -> ArtifactResult.Ready(root)
        }
        setContent {
            InakiTheme { ArtifactScreen(title, Loaded.Ready(result), onClose = ::finish) }
        }
    }

    companion object {
        private const val EXTRA_ROOT = "dev.inaki.app.artifact.ROOT"
        private const val EXTRA_TITLE = "dev.inaki.app.artifact.TITLE"
        private const val ARTIFACTS = "artifacts"

        fun intent(context: Context, root: File, title: String): Intent =
            Intent(context, ArtifactViewerActivity::class.java)
                .putExtra(EXTRA_ROOT, root.path)
                .putExtra(EXTRA_TITLE, title)
    }
}

/** An unpacked artifact: a folder right under [store] with `index.html` in it. */
internal fun isArtifactFolder(store: File, root: File): Boolean {
    val folder = root.canonicalFile
    return folder.parentFile == store.canonicalFile && File(folder, ArtifactFormat.INDEX).isFile
}
