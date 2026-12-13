package dev.inaki.app.ui.chat

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.R
import dev.inaki.app.data.media.MediaPin
import dev.inaki.core.api.Attachment
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.assertEquals

/** S18 (RF-O2): photos and albums inline, a player for audio and video, a download card for files. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AttachmentsTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private val png: ByteArray = ByteArrayOutputStream().also {
        Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
    }.toByteArray()

    private val photo = Attachment("p1", "plato.jpg", "image/jpeg", 10)
    private val photo2 = Attachment("p2", "postre.jpg", "image/jpeg", 10)
    private val song = Attachment("a7", "receta.mp3", "audio/mpeg", 10)
    private val clip = Attachment("v2", "paso.mp4", "video/mp4", 10)
    private val pdf = Attachment("d3", "menu.pdf", "application/pdf", 2_048)

    private val fetched = mutableListOf<String>()
    private val played = mutableListOf<String>()
    private val saved = mutableListOf<Attachment>()

    private fun actions(bytes: ByteArray? = png) = AttachmentActions(
        file = { fetched += it.fileId; bytes?.let { data -> File.createTempFile("media", ".bin", context.cacheDir).apply { writeBytes(data) } } },
        pin = { MediaPin {} },
        playing = null,
        onAudio = { played += it.fileId },
        onSave = { saved += it },
    )

    /** Photos are decoded off the main thread, which the test clock does not wait for. */
    private fun shown(description: String) = compose.waitUntil(5_000) {
        compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun `a photo is shown inline`() {
        compose.setContent { Attachments(listOf(photo), actions()) }

        shown("plato.jpg")
        assertEquals(listOf("p1"), fetched)
    }

    @Test
    fun `several photos are shown together as an album`() {
        compose.setContent { Attachments(listOf(photo, photo2), actions()) }

        shown("plato.jpg")
        shown("postre.jpg")
    }

    @Test
    fun `a photo that cannot be fetched says so`() {
        compose.setContent { Attachments(listOf(photo), actions(bytes = null)) }

        compose.onNodeWithText(context.getString(R.string.chat_media_unavailable, "plato.jpg")).assertExists()
    }

    @Test
    fun `an audio file has a player`() {
        compose.setContent { Attachments(listOf(song), actions()) }

        compose.onNodeWithText("receta.mp3").assertExists()
        compose.onNodeWithContentDescription(context.getString(R.string.chat_media_play)).performClick()

        assertEquals(listOf("a7"), played)
    }

    @Test
    fun `a video has a player that is not fetched until played`() {
        compose.setContent { Attachments(listOf(clip), actions()) }

        compose.onNodeWithText("paso.mp4").assertExists()
        compose.onAllNodesWithContentDescription(context.getString(R.string.chat_media_play)).fetchSemanticsNodes().single()
        assertEquals(emptyList(), fetched)
    }

    @Test
    fun `any other file has a download card`() {
        compose.setContent { Attachments(listOf(pdf), actions()) }

        compose.onNodeWithText("menu.pdf").assertExists()
        compose.onNodeWithText(context.getString(R.string.chat_file_download)).performClick()

        assertEquals(listOf(pdf), saved)
        assertEquals(emptyList(), fetched)
    }

    /** Ephemeral chats: their files have no id to fetch, so they stay a name. */
    @Test
    fun `without actions or a file id an attachment is just its name`() {
        compose.setContent { Attachments(listOf(photo, Attachment("", "local.pdf", "application/pdf", 1)), null) }

        compose.onNodeWithText("plato.jpg").assertExists()
        compose.onNodeWithText("local.pdf").assertExists()
        compose.onNodeWithText(context.getString(R.string.chat_file_download)).assertDoesNotExist()
    }
}
