package dev.inaki.app.ui.agents

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** What is sent as an avatar fits the server's 2 MiB cap and 1024 px bound (agent-avatar S10). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE) // a real decoder and encoder, so ImageDecoder and JPEG are the real thing
class AvatarUploadTest {
    @Test fun `a big image shrinks to a long side of 1024 keeping its proportions`() {
        assertEquals(1024 to 768, AvatarUpload.fit(4000, 3000))
        assertEquals(768 to 1024, AvatarUpload.fit(3000, 4000))
        assertEquals(1024 to 1024, AvatarUpload.fit(5000, 5000))
    }

    @Test fun `a small image is never enlarged`() {
        assertEquals(300 to 200, AvatarUpload.fit(300, 200))
        assertEquals(1024 to 1024, AvatarUpload.fit(1024, 1024))
    }

    @Test fun `the sample size is the largest power of two that keeps the target`() {
        assertEquals(1, AvatarUpload.sampleSize(1000, 800, 1024))
        assertEquals(4, AvatarUpload.sampleSize(4000, 3000, 1000))
        assertEquals(1, AvatarUpload.sampleSize(4000, 3000, 3000))
        assertEquals(1, AvatarUpload.sampleSize(100, 100, 0))
    }

    @Test fun `encoding gives a JPEG under the cap`() {
        val bitmap = Bitmap.createBitmap(1024, 768, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val bytes = assertNotNull(AvatarUpload.encode(bitmap))
        assertTrue(bytes.size <= AvatarUpload.MAX_BYTES)
        assertEquals(0xFF.toByte(), bytes[0]) // JPEG SOI
        assertEquals(0xD8.toByte(), bytes[1])
    }

    @Test fun `a picked image is decoded, shrunk and re-encoded under the cap`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val source = File(context.cacheDir, "pick.png")
        val big = Bitmap.createBitmap(3000, 2000, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        source.outputStream().use { big.compress(Bitmap.CompressFormat.PNG, 100, it) }

        val bytes = assertNotNull(AvatarUpload.prepare(context, source.toUri()))

        assertTrue(bytes.size <= AvatarUpload.MAX_BYTES)
        val out = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertEquals(1024, maxOf(out.width, out.height))
        assertEquals(683, minOf(out.width, out.height)) // 2000 * 1024 / 3000, rounded
    }

    @Test fun `something that is not an image gives null`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val source = File(context.cacheDir, "pick.txt").apply { writeText("not an image") }
        assertEquals(null, AvatarUpload.prepare(context, source.toUri()))
    }
}
