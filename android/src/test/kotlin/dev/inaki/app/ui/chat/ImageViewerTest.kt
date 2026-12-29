package dev.inaki.app.ui.chat

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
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

    // Older history (S6): the viewer covers the session's images, not only the loaded ones.

    @Test
    fun `reaching the oldest loaded image asks for older history`() {
        var asked = 0
        compose.setContent {
            ImageViewer(listOf(one, two), start = 0, actions = actions, onClose = {}, olderCursor = 7L, onLoadOlder = { asked++ })
        }
        compose.waitForIdle()

        assertEquals(1, asked)
    }

    @Test
    fun `it asks only once the oldest image is reached`() {
        var asked = 0
        compose.setContent {
            ImageViewer(listOf(one, two, three), start = 2, actions = actions, onClose = {}, olderCursor = 7L, onLoadOlder = { asked++ })
        }
        compose.waitForIdle()
        assertEquals(0, asked)

        compose.onNodeWithContentDescription("tres.jpg").performTouchInput { swipeRight() }
        compose.waitForIdle()
        assertEquals(0, asked, "the middle image is not the oldest")
        compose.onNodeWithContentDescription("dos.jpg").performTouchInput { swipeRight() }
        compose.waitForIdle()

        assertEquals(1, asked)
    }

    @Test
    fun `it does not ask when there is no older history`() {
        var asked = 0
        compose.setContent {
            ImageViewer(listOf(one), start = 0, actions = actions, onClose = {}, olderCursor = null, onLoadOlder = { asked++ })
        }
        compose.waitForIdle()

        assertEquals(0, asked)
    }

    @Test
    fun `it does not ask while a page is already coming`() {
        var asked = 0
        compose.setContent {
            ImageViewer(listOf(one), start = 0, actions = actions, onClose = {}, olderCursor = 7L, loadingOlder = true, onLoadOlder = { asked++ })
        }
        compose.waitForIdle()

        assertEquals(0, asked)
    }

    @Test
    fun `older images are put in front and the viewer stays on the same image`() {
        var images by mutableStateOf(listOf(one, two))
        var cursor by mutableStateOf<Long?>(7L)
        compose.setContent { ImageViewer(images, start = 1, actions = actions, onClose = {}, olderCursor = cursor, onLoadOlder = {}) }
        compose.onNodeWithText("dos.jpg").assertExists()

        val older = Attachment("p0", "cero.jpg", "image/jpeg", 1)
        images = listOf(older) + images
        cursor = 3L
        compose.waitForIdle()

        compose.onNodeWithText("dos.jpg").assertExists()
        compose.onNodeWithText("3 / 3").assertExists()
    }

    @Test
    fun `a page without images keeps asking while there is more history, and a failed page does not loop`() {
        var asked = 0
        var cursor by mutableStateOf<Long?>(7L)
        compose.setContent {
            ImageViewer(listOf(one), start = 0, actions = actions, onClose = {}, olderCursor = cursor, onLoadOlder = { asked++ })
        }
        compose.waitForIdle()
        assertEquals(1, asked)

        // The page came in with no image: the cursor moved, the viewer is still at the oldest one.
        cursor = 3L
        compose.waitForIdle()
        assertEquals(2, asked)

        // Nothing changed (a failed page, a recomposition): no new request.
        compose.waitForIdle()
        assertEquals(2, asked)
    }

    // --- media-library S8: the library pages its filtered list with its own cursor, and says who sent each file ---

    @Test
    fun `the library's cursor is any opaque value, asked once at the oldest file`() {
        var asked = 0
        compose.setContent {
            ImageViewer(listOf(one, two), start = 0, actions = actions, onClose = {}, olderCursor = "opaque-1", onLoadOlder = { asked++ })
        }
        compose.waitForIdle()

        assertEquals(1, asked)
    }

    @Test
    fun `without library info the viewer has no message button and no save`() {
        compose.setContent { ImageViewer(listOf(one), start = 0, actions = actions, onClose = {}) }

        compose.onNodeWithText(context.getString(R.string.library_go_to_message)).assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(R.string.library_save_device)).assertDoesNotExist()
    }

    @Test
    fun `with library info it shows who sent the file, where and when, and goes to its message`() {
        val went = mutableListOf<String>()
        compose.setContent {
            ImageViewer(
                listOf(one, two), start = 1, actions = actions, onClose = {},
                origin = { ViewerOrigin("Sent by Iñaki", "Lisboa · 15 Dec", initial = "I", canGoToMessage = it == two) },
                onGoToMessage = { went += it.fileId },
            )
        }

        compose.onNodeWithText("Sent by Iñaki").assertExists()
        compose.onNodeWithText("Lisboa · 15 Dec").assertExists()
        compose.onNodeWithText(context.getString(R.string.library_go_to_message)).assertIsEnabled().performClick()

        assertEquals(listOf("p2"), went)
    }

    @Test
    fun `a file with no message cannot go to it`() {
        compose.setContent {
            ImageViewer(
                listOf(one), start = 0, actions = actions, onClose = {},
                origin = { ViewerOrigin("Sent by you", "Lisboa", initial = "T", canGoToMessage = false) },
            )
        }

        compose.onNodeWithText(context.getString(R.string.library_go_to_message)).assertIsNotEnabled()
    }

    @Test
    fun `the library's viewer saves the file on screen`() {
        val saved = mutableListOf<String>()
        compose.setContent {
            ImageViewer(
                listOf(one, two), start = 1, actions = actions, onClose = {},
                origin = { ViewerOrigin(null, "Lisboa", initial = "I", canGoToMessage = true) },
                onSave = { saved += it.fileId },
            )
        }

        compose.onNodeWithContentDescription(context.getString(R.string.library_save_device)).performClick()

        assertEquals(listOf("p2"), saved)
    }

    @Test
    fun `swiping to another file shows that file's sender`() {
        compose.setContent {
            ImageViewer(
                listOf(one, two), start = 0, actions = actions, onClose = {},
                origin = { ViewerOrigin("Sent by " + it.name, "Lisboa", initial = "I", canGoToMessage = true) },
            )
        }
        compose.onNodeWithText("Sent by uno.jpg").assertExists()

        compose.onNodeWithContentDescription("uno.jpg").performTouchInput { swipeLeft() }
        compose.waitForIdle()

        compose.onNodeWithText("Sent by dos.jpg").assertExists()
    }
}
