package dev.inaki.app.ui.chat

import android.content.Context
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.R
import dev.inaki.app.ui.share.SharedFile
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** S17 (RF-I3, RF-I4, RF-I5): photos and files picked in the composer go with the draft as caption. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ComposerAttachmentsTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val send = context.getString(R.string.chat_send)
    private val hold = context.getString(R.string.chat_record)
    private val attach = context.getString(R.string.chat_attach)

    private val photo = SharedFile("content://media/1", "IMG_2041.jpg", "image/jpeg", 1_000)
    private val pdf = SharedFile("content://docs/2", "receta.pdf", "application/pdf", 2_000)
    private val huge = SharedFile("content://docs/3", "video.mp4", "video/mp4", 60L * 1024 * 1024)

    private var sent = 0
    private val detached = mutableListOf<SharedFile>()
    private val asked = mutableListOf<AttachSource>()

    private fun show(draft: String = "", attachments: List<SharedFile>) = compose.setContent {
        Composer(
            draft = draft,
            working = false,
            onDraft = {},
            onSend = { sent++ },
            onStop = {},
            onVoice = {},
            attachments = attachments,
            onAttach = { asked += it },
            onDetach = { detached += it },
        )
    }

    @Test
    fun `picked files can be sent without text, instead of recording`() {
        show(attachments = listOf(photo))

        compose.onNodeWithContentDescription(hold).assertDoesNotExist()
        compose.onNodeWithContentDescription(send).performClick()

        assertEquals(1, sent)
    }

    @Test
    fun `each picked file is shown and can be taken out`() {
        show(draft = "para la cena", attachments = listOf(photo, pdf))

        compose.onNodeWithText("IMG_2041.jpg").assertExists()
        compose.onNodeWithContentDescription(context.getString(R.string.chat_attach_remove, "receta.pdf")).performClick()

        assertEquals(listOf(pdf), detached)
    }

    /** RF-I8: a file over the 50 MB limit says so and the message cannot be sent. */
    @Test
    fun `a file over the limit says so and holds the send`() {
        show(attachments = listOf(photo, huge))

        compose.onNodeWithText(context.getString(R.string.share_too_large, "video.mp4")).assertExists()
        compose.onNodeWithContentDescription(send).assertIsNotEnabled()
    }

    @Test
    fun `the attach menu offers photos, the camera and files`() {
        show(attachments = emptyList())

        compose.onNodeWithContentDescription(attach).performClick()
        compose.onNodeWithText(context.getString(R.string.chat_attach_photos)).assertExists()
        compose.onNodeWithText(context.getString(R.string.chat_attach_camera)).assertExists()
        compose.onNodeWithText(context.getString(R.string.chat_attach_files)).performClick()

        assertEquals(listOf(AttachSource.FILES), asked)
    }
}
