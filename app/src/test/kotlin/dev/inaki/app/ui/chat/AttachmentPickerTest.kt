package dev.inaki.app.ui.chat

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.ui.share.SharedFile
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** S17: a photo taken from the composer is written where the camera app can reach it, and does not stay. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AttachmentPickerTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dir = File(context.cacheDir, AttachmentPicker.CAMERA_DIR).apply { mkdirs() }

    @Test
    fun `the camera gets a content uri for a file in the app's cache`() {
        val shot = File(dir, "IMG_1.jpg")

        val uri = FileProvider.getUriForFile(context, context.packageName + AttachmentPicker.AUTHORITY_SUFFIX, shot)

        assertEquals("content", uri.scheme)
        assertTrue(uri.toString().endsWith("/IMG_1.jpg"), uri.toString())
    }

    /** R3-001: a shot newer than the cutoff may belong to a selection restored after process death. */
    @Test
    fun `only photos older than the cutoff are cleared at start-up`() {
        val old = File(dir, "IMG_1.jpg").apply { writeBytes(byteArrayOf(1)); setLastModified(1_000) }
        val recent = File(dir, "IMG_2.jpg").apply { writeBytes(byteArrayOf(2)); setLastModified(5_000) }

        AttachmentPicker.clearCameraShots(context, before = 2_000)

        assertFalse(old.exists())
        assertTrue(recent.exists())
    }

    /** What the provider hands the camera (see the first test); built by hand, since Robolectric's
     *  temp dir sits behind a symlink the provider refuses once the file exists. */
    private fun shotUri(name: String) = "content://${context.packageName}${AttachmentPicker.AUTHORITY_SUFFIX}/camera/$name"

    private fun picker(vararg files: SharedFile) = AttachmentPicker(mutableStateOf(files.toList()), {}, context)

    /** R1-001: a camera shot taken out of the composer does not stay on the device. */
    @Test
    fun `a camera shot taken out of the composer is deleted`() {
        val file = File(dir, "IMG_3.jpg").apply { writeBytes(byteArrayOf(3)) }
        val shot = SharedFile(shotUri("IMG_3.jpg"), "IMG_3.jpg", "image/jpeg", 1)
        val picker = picker(shot)

        picker.remove(shot)

        assertEquals(emptyList(), picker.files)
        assertFalse(file.exists())
    }

    /** R1-001: letting go of picked files deletes the camera shots only, never another app's file. */
    @Test
    fun `releasing files deletes only the camera shots`() {
        val file = File(dir, "IMG_4.jpg").apply { writeBytes(byteArrayOf(4)) }
        val shot = SharedFile(shotUri("IMG_4.jpg"), "IMG_4.jpg", "image/jpeg", 1)
        val gallery = SharedFile("content://media/external/images/7", "IMG_7.jpg", "image/jpeg", 1)
        val outside = SharedFile("content://${context.packageName}${AttachmentPicker.AUTHORITY_SUFFIX}/camera/..%2Fsecret", "x", "image/jpeg", 1)
        val kept = File(context.cacheDir, "secret").apply { writeBytes(byteArrayOf(5)) }

        ContentPickedFiles(context).release(listOf(shot, gallery, outside))

        assertFalse(file.exists())
        assertTrue(kept.exists())
    }

    /** R3-003: taking the files empties the composer; a refused send puts them back, without repeats. */
    @Test
    fun `taken files can be put back`() {
        val photo = SharedFile("content://media/1", "IMG_1.jpg", "image/jpeg", 1)
        val pdf = SharedFile("content://docs/2", "receta.pdf", "application/pdf", 2)
        val picker = picker(photo)

        val taken = picker.take()
        assertEquals(listOf(photo), taken)
        assertEquals(emptyList(), picker.files)

        picker.restore(listOf(pdf))
        picker.restore(taken + pdf)
        assertEquals(listOf(photo, pdf), picker.files)
    }

    /** R3-003: picked files go out with the draft as caption, leave the composer and clear the draft. */
    @Test
    fun `sending with files sends them with the draft as caption`() {
        val photo = SharedFile("content://media/1", "IMG_1.jpg", "image/jpeg", 1)
        val picker = picker(photo)
        val sent = mutableListOf<Pair<String, List<SharedFile>>>()
        var texts = 0
        var draft = "para la cena"

        picker.send(draft, { texts++ }, { text, files -> sent += text to files }, { draft = it })

        assertEquals(listOf("para la cena" to listOf(photo)), sent)
        assertEquals(0, texts)
        assertEquals("", draft)
        assertEquals(emptyList(), picker.files)
    }

    @Test
    fun `sending without files sends the draft as a message`() {
        val picker = picker()
        var texts = 0
        var draft = "hola"

        picker.send(draft, { texts++ }, { _, _ -> error("no files") }, { draft = it })

        assertEquals(1, texts)
        assertEquals("hola", draft)
    }
}
