package dev.inaki.app.ui.chat

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.core.app.ApplicationProvider
import coil3.decode.BitmapFactoryDecoder
import dev.inaki.app.R
import dev.inaki.app.data.media.MediaPin
import dev.inaki.core.api.Attachment
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** S6: the session's images full screen, swiped through in order. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImageViewerTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val one = Attachment("p1", "uno.jpg", "image/jpeg", 1)
    private val two = Attachment("p2", "dos.jpg", "image/jpeg", 1)
    private val three = Attachment("p3", "tres.jpg", "image/jpeg", 1)

    private val png: File = File.createTempFile("img", ".bin", context.cacheDir).also {
        it.outputStream().use { out -> Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, out) }
    }
    private val pinned = mutableListOf<String>()
    private val released = mutableListOf<String>()

    private val actions = AttachmentActions(
        file = { png },
        pin = { file ->
            pinned += file.fileId
            MediaPin { released += file.fileId }
        },
        playing = null,
        onAudio = {},
        onSave = {},
        image = { MediaImage(it.fileId) { png } },
        imageLoader = MediaImageLoader.create(context) { add(BitmapFactoryDecoder.Factory()) },
        onOpenImage = {},
        onOpen = {},
        opening = null,
    )

    @Test
    fun `it opens at the image that was tapped`() {
        compose.setContent { ImageViewer(listOf(one, two, three), start = 1, actions = actions, onClose = {}) }

        compose.onNodeWithText("dos.jpg").assertExists()
        compose.onNodeWithText("2 / 3").assertExists()
    }

    @Test
    fun `swiping goes to the next image in order`() {
        compose.setContent { ImageViewer(listOf(one, two, three), start = 1, actions = actions, onClose = {}) }

        compose.onNodeWithContentDescription("dos.jpg").performTouchInput { swipeLeft() }
        compose.waitForIdle()

        compose.onNodeWithText("3 / 3").assertExists()
        compose.onNodeWithText("tres.jpg").assertExists()
    }

    @Test
    fun `the close button closes it`() {
        var closed = 0
        compose.setContent { ImageViewer(listOf(one), start = 0, actions = actions, onClose = { closed++ }) }

        compose.onNodeWithContentDescription(context.getString(R.string.chat_image_close)).performClick()

        assertEquals(1, closed)
    }

    @Test
    fun `the images on screen are in use while it is open`() {
        compose.setContent { ImageViewer(listOf(one, two, three), start = 0, actions = actions, onClose = {}) }
        compose.waitForIdle()

        assertTrue("p1" in pinned)
        assertTrue(released.isEmpty(), "nothing is released while open")
    }

    @Test
    fun `a start past the end opens at the last image`() {
        compose.setContent { ImageViewer(listOf(one, two), start = 9, actions = actions, onClose = {}) }

        compose.onNodeWithText("2 / 2").assertExists()
    }
}
