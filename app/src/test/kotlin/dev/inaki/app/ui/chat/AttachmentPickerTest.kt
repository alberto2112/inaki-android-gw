package dev.inaki.app.ui.chat

import android.content.Context
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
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

    @Test
    fun `photos taken in an earlier run are cleared`() {
        File(dir, "IMG_1.jpg").writeBytes(byteArrayOf(1))
        File(dir, "IMG_2.jpg").writeBytes(byteArrayOf(2))

        AttachmentPicker.clearCameraShots(context)

        assertEquals(emptyList(), dir.listFiles()!!.toList())
    }
}
