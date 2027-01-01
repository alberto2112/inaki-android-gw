package dev.inaki.app.ui.chat

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import coil3.decode.BitmapFactoryDecoder
import dev.inaki.app.R
import dev.inaki.app.data.media.MediaPin
import dev.inaki.app.playback.AudioProgress
import dev.inaki.core.api.Attachment
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlinx.coroutines.CompletableDeferred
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

    private val shared = mutableListOf<String>()
    private val opened = mutableListOf<String>()
    private val openedFiles = mutableListOf<Attachment>()
    private var opening: String? = null
    private val pins = mutableListOf<String>()
    private val loader = MediaImageLoader.create(context) { add(BitmapFactoryDecoder.Factory()) }

    private fun stored(bytes: ByteArray?) =
        bytes?.let { data -> File.createTempFile("media", ".bin", context.cacheDir).apply { writeBytes(data) } }

    private fun actions(
        bytes: ByteArray? = png,
        gate: CompletableDeferred<Unit>? = null,
        playing: VoicePlayback? = null,
        audio: AudioControls? = null,
    ) = AttachmentActions(
        file = { fetched += it.fileId; stored(bytes) },
        pin = { file -> pins += file.fileId; MediaPin {} },
        playing = playing,
        onAudio = { played += it.fileId },
        onSave = { saved += it },
        image = { file -> MediaImage(file.fileId) { fetched += file.fileId; gate?.await(); stored(bytes) } },
        imageLoader = loader,
        onOpenImage = { opened += it.fileId },
        onOpen = { openedFiles += it },
        opening = opening,
        onShare = { shared += it.fileId },
        audio = audio,
    )

    /** Photos are decoded off the main thread, which the test clock does not wait for. */
    private fun shown(description: String) = compose.waitUntil(5_000) {
        compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun `a photo is shown inline`() {
        compose.setContent { Attachments(listOf(photo), actions()) }

        shown("plato.jpg")
        // It has its name since it starts to load, which another thread asks for.
        compose.waitUntil(5_000) { fetched.isNotEmpty() }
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

        // The photo is asked for out of the thread of the test.
        val said = hasText(context.getString(R.string.chat_media_unavailable, "plato.jpg"))
        compose.waitUntil(10_000) { compose.onAllNodes(said).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `an audio file has a player`() {
        compose.setContent { Attachments(listOf(song), actions()) }

        compose.onNodeWithText("receta.mp3").assertExists()
        compose.onNodeWithContentDescription(context.getString(R.string.chat_media_play)).performClick()

        assertEquals(listOf("a7"), played)
        compose.onNodeWithContentDescription(context.getString(R.string.chat_media_seek)).assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(R.string.chat_media_stop)).assertDoesNotExist()
    }

    @Test
    fun `a playing audio file shows where it is, pauses and stops`() {
        var stopped = 0
        val controls = AudioControls(progress = { AudioProgress(12_000, 42_000) }, onSeek = {}, onStop = { stopped++ })
        compose.setContent { Attachments(listOf(song), actions(playing = VoicePlayback("file:a7", loading = false), audio = controls)) }

        compose.onNodeWithText("0:12 / 0:42").assertExists()
        compose.onNodeWithContentDescription(context.getString(R.string.chat_media_seek)).assertExists()
        compose.onNodeWithContentDescription(context.getString(R.string.chat_media_pause)).performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.chat_media_stop)).performClick()

        assertEquals(listOf("a7"), played, "the round button pauses through the same toggle")
        assertEquals(1, stopped)
    }

    @Test
    fun `a paused audio file keeps its slider and offers to play`() {
        val controls = AudioControls(progress = { AudioProgress(27_000, 42_000) }, onSeek = {}, onStop = {})
        compose.setContent {
            Attachments(listOf(song), actions(playing = VoicePlayback("file:a7", loading = false, paused = true), audio = controls))
        }

        compose.onNodeWithText("0:27 / 0:42").assertExists()
        compose.onNodeWithContentDescription(context.getString(R.string.chat_media_seek)).assertExists()
        compose.onNodeWithContentDescription(context.getString(R.string.chat_media_play)).assertExists()
    }

    @Test
    fun `a video has a player that is not fetched until played`() {
        compose.setContent { Attachments(listOf(clip), actions()) }

        compose.onNodeWithText("paso.mp4").assertExists()
        compose.onAllNodesWithContentDescription(context.getString(R.string.chat_media_play)).fetchSemanticsNodes().single()
        assertEquals(emptyList(), fetched)
    }

    @Test
    fun `a file opens in the system's app from its card`() {
        compose.setContent { Attachments(listOf(pdf), actions()) }

        compose.onNodeWithText(context.getString(R.string.chat_file_open)).performClick()

        assertEquals(listOf(pdf), openedFiles)
        assertEquals(emptyList(), saved, "opening does not save")
    }

    @Test
    fun `a file being fetched to open shows progress instead of the open button`() {
        opening = "d3"
        compose.setContent { Attachments(listOf(pdf), actions()) }

        compose.onNodeWithText(context.getString(R.string.chat_file_open)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.chat_file_download)).assertExists()
    }

    @Test
    fun `a video holds its file while it plays`() {
        compose.setContent { Attachments(listOf(clip), actions()) }
        assertEquals(emptyList(), pins)

        compose.onNodeWithContentDescription(context.getString(R.string.chat_media_play)).performClick()
        compose.waitForIdle()

        assertEquals(listOf("v2"), pins)
    }

    @Test
    fun `any other file has a download card`() {
        compose.setContent { Attachments(listOf(pdf), actions()) }

        compose.onNodeWithText("menu.pdf").assertExists()
        compose.onNodeWithText(context.getString(R.string.chat_file_download)).performClick()

        assertEquals(listOf(pdf), saved)
        assertEquals(emptyList(), fetched)
    }

    // --- Captions, details and share ------------------------------------------------------

    @Test
    fun `a file shows the first line of its caption and hides the rest until expanded`() {
        compose.setContent { Attachments(listOf(pdf), actions(), caption = "El menú de hoy\nLa tabla 3 tiene los totales") }

        compose.onNodeWithText("El menú de hoy").assertExists()
        compose.onNodeWithText("La tabla 3 tiene los totales").assertDoesNotExist()
        compose.onNodeWithText("application/pdf").assertDoesNotExist()

        compose.onNodeWithContentDescription(context.getString(R.string.chat_file_details_show)).performClick()

        compose.onNodeWithText("La tabla 3 tiene los totales").assertExists()
        compose.onNodeWithText("application/pdf").assertExists()
        compose.onNodeWithContentDescription(context.getString(R.string.chat_file_details_hide)).performClick()
        compose.onNodeWithText("La tabla 3 tiene los totales").assertDoesNotExist()
    }

    @Test
    fun `a file without caption shows what its card does not, its type`() {
        compose.setContent { Attachments(listOf(pdf), actions()) }

        compose.onNodeWithText("application/pdf").assertExists()
    }

    @Test
    fun `an audio file without caption shows its size, its length once on the card`() {
        val note = song.copy(size = 38_000, durationMs = 42_000)
        compose.setContent { Attachments(listOf(note), actions()) }

        compose.onNodeWithText("38 kB").assertExists()
        compose.onNodeWithText("0:42").assertExists()
        compose.onNodeWithText("38 kB · 0:42").assertDoesNotExist()
    }

    @Test
    fun `an audio of unknown length shows its kind on the card`() {
        compose.setContent { Attachments(listOf(song.copy(durationMs = null)), actions()) }

        compose.onNodeWithText("MP3").assertExists()
    }

    @Test
    fun `a file card shows its kind and size`() {
        compose.setContent { Attachments(listOf(pdf.copy(size = 2_048)), actions()) }

        compose.onNodeWithText("PDF · 2.0 kB").assertExists()
    }

    @Test
    fun `a file's kind is its extension, else its mime subtype`() {
        assertEquals("OGG", typeLabel(song.copy(name = "nota.ogg", mime = "audio/ogg")))
        assertEquals("WEBM", typeLabel(song.copy(name = "sin-extension", mime = "video/webm")))
        assertEquals(null, typeLabel(song.copy(name = "sin-extension", mime = "")))
    }

    @Test
    fun `the share button shares that file`() {
        compose.setContent { Attachments(listOf(song), actions()) }

        compose.onNodeWithContentDescription(context.getString(R.string.chat_file_share)).performClick()

        assertEquals(listOf("a7"), shared)
    }

    @Test
    fun `the details strip is as wide as the photo above it`() {
        // Square, so capped by half the viewport's height: narrower than the usual media width.
        val square = photo.copy(width = 1200, height = 1200)
        compose.setContent { Attachments(listOf(square), actions()) }

        val image = compose.onNodeWithTag("image:p1").fetchSemanticsNode().size.width
        val strip = compose.onNodeWithTag("details:p1").fetchSemanticsNode().size.width
        assertEquals(image, strip)
    }

    @Test
    fun `the details strip takes the width of what is shown above it`() {
        compose.setContent {
            WithDetails({ Box(Modifier.size(300.dp, 10.dp)) }) { Box(Modifier.fillMaxWidth().height(10.dp).testTag("under")) }
        }

        assertEquals(with(compose.density) { 300.dp.roundToPx() }, compose.onNodeWithTag("under").fetchSemanticsNode().size.width)
    }

    @Test
    fun `the details strip keeps room for its buttons under something narrow`() {
        compose.setContent {
            WithDetails({ Box(Modifier.size(40.dp, 10.dp)) }) { Box(Modifier.fillMaxWidth().height(10.dp).testTag("under")) }
        }

        assertEquals(with(compose.density) { 200.dp.roundToPx() }, compose.onNodeWithTag("under").fetchSemanticsNode().size.width)
    }

    @Test
    fun `durations read as minutes and seconds, with hours when there are`() {
        assertEquals("0:42", formatDuration(42_000))
        assertEquals("12:05", formatDuration(725_000))
        assertEquals("1:02:05", formatDuration(3_725_000))
    }

    /** Ephemeral chats: their files have no id to fetch, so they stay a name. */
    @Test
    fun `without actions or a file id an attachment is just its name`() {
        compose.setContent { Attachments(listOf(photo, Attachment("", "local.pdf", "application/pdf", 1)), null) }

        compose.onNodeWithText("plato.jpg").assertExists()
        compose.onNodeWithText("local.pdf").assertExists()
        compose.onNodeWithText(context.getString(R.string.chat_file_download)).assertDoesNotExist()
    }

    // --- S6: images ----------------------------------------------------------------------

    @Test
    fun `tapping a photo asks to open the viewer at it`() {
        compose.setContent { Attachments(listOf(photo, photo2), actions()) }
        shown("postre.jpg")

        compose.onNodeWithContentDescription("postre.jpg").performClick()

        assertEquals(listOf("p2"), opened)
    }

    @Test
    fun `the space of a photo is reserved from the server's size before it loads`() {
        val gate = CompletableDeferred<Unit>()
        val sized = Attachment("p1", "plato.jpg", "image/jpeg", 10, width = 400, height = 300)
        compose.setContent { Attachments(listOf(sized), actions(gate = gate)) }

        // Not loaded yet, and already 260 x 195.
        compose.onNodeWithTag("image:p1").assertWidthIsEqualTo(260.dp).assertHeightIsEqualTo(195.dp)
        gate.complete(Unit)
        shown("plato.jpg")
        compose.onNodeWithTag("image:p1").assertWidthIsEqualTo(260.dp).assertHeightIsEqualTo(195.dp)
    }

    @Test
    fun `a tall photo is never taller than half the viewport`() {
        val tall = Attachment("p1", "alto.jpg", "image/jpeg", 10, width = 100, height = 1000)
        compose.setContent { Attachments(listOf(tall), actions(gate = CompletableDeferred())) }
        val cap = (context.resources.configuration.screenHeightDp / 2).dp

        compose.onNodeWithTag("image:p1").assertHeightIsEqualTo(cap)
    }

    @Test
    fun `a photo without a size takes the one it has once loaded, within the cap`() {
        val bitmap = ByteArrayOutputStream().also {
            Bitmap.createBitmap(10, 400, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        compose.setContent { Attachments(listOf(photo), actions(bytes = bitmap)) }
        val cap = (context.resources.configuration.screenHeightDp / 2).dp

        // 120 dp square until the photo is decoded, then its own shape.
        compose.waitUntil(5_000) {
            compose.onNodeWithTag("image:p1").fetchSemanticsNode().size.height != with(androidx.compose.ui.unit.Density(context)) { 120.dp.roundToPx() }
        }
        compose.onNodeWithTag("image:p1").assertHeightIsEqualTo(cap)
    }

    @Test
    fun `a photo without a size is decoded for the room it can take, not for its placeholder`() {
        val asked = mutableListOf<coil3.size.Size>()
        val sizing = MediaImageLoader.create(context) {
            add(BitmapFactoryDecoder.Factory())
            add(coil3.intercept.Interceptor { chain -> asked += chain.size; chain.proceed() })
        }
        compose.setContent {
            Attachments(listOf(photo), AttachmentActions(
                file = { stored(png) }, pin = { MediaPin {} }, playing = null, onAudio = {}, onSave = {},
                image = { file -> MediaImage(file.fileId) { stored(png) } }, imageLoader = sizing,
                onOpenImage = {}, onOpen = {}, opening = null,
            ))
        }
        shown("plato.jpg")
        val density = androidx.compose.ui.unit.Density(context)
        val width = with(density) { 260.dp.roundToPx() }
        val height = with(density) { (context.resources.configuration.screenHeightDp / 2).dp.roundToPx() }

        // Not the 120 dp square shown while the shape is unknown: that would be blown up, pixelated.
        assertEquals(coil3.size.Size(width, height), asked.last())
    }

    @Test
    fun `an album tile is decoded for its own square`() {
        val asked = mutableListOf<coil3.size.Size>()
        val sizing = MediaImageLoader.create(context) {
            add(BitmapFactoryDecoder.Factory())
            add(coil3.intercept.Interceptor { chain -> asked += chain.size; chain.proceed() })
        }
        compose.setContent {
            Attachments(listOf(photo, photo2), AttachmentActions(
                file = { stored(png) }, pin = { MediaPin {} }, playing = null, onAudio = {}, onSave = {},
                image = { file -> MediaImage(file.fileId) { stored(png) } }, imageLoader = sizing,
                onOpenImage = {}, onOpen = {}, opening = null,
            ))
        }
        shown("plato.jpg")
        val side = with(androidx.compose.ui.unit.Density(context)) { 128.dp.roundToPx() }

        assertEquals(coil3.size.Size(side, side), asked.first())
    }

    @Test
    fun `album tiles stay squares`() {
        compose.setContent { Attachments(listOf(photo, photo2), actions()) }

        compose.onNodeWithTag("image:p1").assertWidthIsEqualTo(128.dp).assertHeightIsEqualTo(128.dp)
        compose.onNodeWithTag("image:p2").assertWidthIsEqualTo(128.dp).assertHeightIsEqualTo(128.dp)
    }
}
