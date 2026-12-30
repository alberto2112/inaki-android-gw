package dev.inaki.app.ui.artifact

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import dev.inaki.app.R
import dev.inaki.app.data.media.MediaPin
import dev.inaki.app.ui.chat.AttachmentActions
import dev.inaki.app.ui.chat.Attachments
import dev.inaki.app.ui.chat.MediaImage
import dev.inaki.core.api.Attachment
import dev.inaki.core.artifacts.ArtifactFormat
import dev.inaki.core.artifacts.ArtifactProblem
import dev.inaki.core.artifacts.ArtifactResult
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** artifacts-iart: an artifact in a bubble is its page, with a full-screen button; a bad package says so. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ArtifactAttachmentTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val chart = Attachment("a1", "grafico.iart", ArtifactFormat.MIME, 2_048)

    private fun actions(
        artifact: (suspend (Attachment) -> ArtifactResult?)?,
        versions: Map<String, ArtifactVersion> = emptyMap(),
        onGoTo: (Long) -> Unit = {},
    ) = AttachmentActions(
        file = { null },
        pin = { MediaPin {} },
        playing = null,
        onAudio = {},
        onSave = {},
        image = { MediaImage(it.fileId) { null } },
        imageLoader = ImageLoader(context),
        onOpenImage = {},
        onOpen = {},
        opening = null,
        artifact = artifact,
        artifactVersions = versions,
        onGoToMessage = onGoTo,
    )

    private val page = File(context.cacheDir, "artifacts/test").apply {
        mkdirs()
        File(this, "index.html").writeText("<h1>hola</h1>")
    }

    @Test
    fun `an artifact is shown as its page, with a button to open it full screen`() {
        compose.setContent { Attachments(listOf(chart), actions({ ArtifactResult.Ready(page) })) }

        compose.onNodeWithTag("artifact:a1").assertExists()
        compose.onNodeWithContentDescription(context.getString(R.string.artifact_fullscreen)).assertIsEnabled()
        compose.onNodeWithText(context.getString(R.string.chat_file_open)).assertDoesNotExist()
    }

    @Test
    fun `a package that cannot be shown says so, and cannot go full screen`() {
        compose.setContent { Attachments(listOf(chart), actions({ ArtifactResult.Invalid(ArtifactProblem.NO_INDEX) })) }

        compose.onNodeWithText(context.getString(R.string.artifact_invalid)).assertExists()
        compose.onNodeWithContentDescription(context.getString(R.string.artifact_fullscreen)).assertIsNotEnabled()
    }

    @Test
    fun `a page that is shown can be reloaded, and keeps showing`() {
        compose.setContent { Attachments(listOf(chart), actions({ ArtifactResult.Ready(page) })) }

        compose.onNodeWithContentDescription(context.getString(R.string.artifact_reload)).assertIsEnabled().performClick()

        compose.onNodeWithTag("artifact:a1").assertExists()
        compose.onNodeWithContentDescription(context.getString(R.string.artifact_reload)).assertIsEnabled()
    }

    @Test
    fun `a package that cannot be shown cannot be reloaded`() {
        compose.setContent { Attachments(listOf(chart), actions({ ArtifactResult.Invalid(ArtifactProblem.NO_INDEX) })) }

        compose.onNodeWithContentDescription(context.getString(R.string.artifact_reload)).assertIsNotEnabled()
    }

    @Test
    fun `a replaced version is a stub that leads to the newest and unfolds into its page`() {
        var wentTo: Long? = null
        val replaced = mapOf("a1" to ArtifactVersion(number = 1, latestNumber = 3, latestId = 42))
        compose.setContent {
            Attachments(listOf(chart), actions({ ArtifactResult.Ready(page) }, replaced) { wentTo = it })
        }

        compose.onNodeWithTag("artifact-stub:a1").assertExists()
        compose.onNodeWithText(context.getString(R.string.artifact_replaced_by, 3)).assertExists()
        compose.onNodeWithTag("artifact:a1").assertDoesNotExist()

        compose.onNodeWithText(context.getString(R.string.artifact_go_to, 3)).performClick()
        assertEquals(42L, wentTo)

        compose.onNodeWithContentDescription(context.getString(R.string.artifact_show_version)).performClick()
        compose.onNodeWithTag("artifact:a1").assertExists()
    }

    @Test
    fun `a replaced version with unknown numbers says so plainly`() {
        val replaced = mapOf("a1" to ArtifactVersion(number = null, latestNumber = null, latestId = 42))
        compose.setContent { Attachments(listOf(chart), actions({ ArtifactResult.Ready(page) }, replaced)) }

        compose.onNodeWithText(context.getString(R.string.artifact_replaced)).assertExists()
        compose.onNodeWithText(context.getString(R.string.artifact_go_to_latest)).assertExists()
    }

    @Test
    fun `without the artifact hook it is a file card, as before`() {
        compose.setContent { Attachments(listOf(chart), actions(null)) }

        compose.onNodeWithTag("artifact:a1").assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.chat_file_open)).assertExists()
    }
}
