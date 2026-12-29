package dev.inaki.app.ui.chat

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** S9: other documents open in the system's default app, through a FileProvider URI of the cached file. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OpenFileTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    /** FileProvider keeps its roots in a static cache, but Robolectric gives every test its own cache directory. */
    @Before
    fun forgetProviderRoots() {
        val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (cache.get(null) as MutableMap<*, *>).clear()
    }

    private fun cached(name: String) = File(context.cacheDir, "media/srv/d3/$name").apply {
        parentFile!!.mkdirs()
        writeText("x")
    }

    @Test
    fun `the intent views the cached file with read access for the other app`() {
        val intent = viewIntent(context, OpenRequest(cached("menu.pdf"), "menu.pdf", "application/pdf"))

        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("application/pdf", intent.type)
        assertEquals("content", intent.data!!.scheme)
        assertEquals("${context.packageName}.files", intent.data!!.authority)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        // Read only: the other app must not write to the cache.
        assertEquals(0, intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }

    @Test
    fun `the uri keeps the file name so the other app sees a real file`() {
        val intent = viewIntent(context, OpenRequest(cached("menu.pdf"), "menu.pdf", "application/pdf"))

        assertTrue(intent.data!!.lastPathSegment == "menu.pdf", intent.data.toString())
    }

    @Test
    fun `only files of the media cache can be handed out`() {
        val outside = File(context.cacheDir, "camera/shot.jpg").apply { parentFile!!.mkdirs(); writeText("x") }

        assertFailsWith<IllegalArgumentException> { viewIntent(context, OpenRequest(outside, "shot.jpg", "image/jpeg")) }
    }

    @Test
    fun `a generic type is refined from the file name`() {
        assertEquals("application/pdf", viewMimeType("application/octet-stream", "menu.pdf"))
        assertEquals("application/pdf", viewMimeType("", "menu.PDF"))
    }

    @Test
    fun `a specific declared type wins over the name`() {
        assertEquals("text/csv", viewMimeType("text/csv", "data.txt"))
    }

    @Test
    fun `an unknown file is offered to any app`() {
        assertEquals("*/*", viewMimeType("application/octet-stream", "mystery"))
        assertEquals("*/*", viewMimeType("", "mystery.zzzz"))
    }

    @Test
    fun `the share intent sends the cached file with read access for the other app`() {
        val intent = shareIntent(context, OpenRequest(cached("menu.pdf"), "menu.pdf", "application/pdf", share = true))

        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("application/pdf", intent.type)
        @Suppress("DEPRECATION")
        val stream = intent.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM)!!
        assertEquals("content", stream.scheme)
        assertEquals("${context.packageName}.files", stream.authority)
        assertEquals("menu.pdf", stream.lastPathSegment)
        // The chooser passes the grant on only through the clip data.
        assertEquals(stream, intent.clipData!!.getItemAt(0).uri)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(0, intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }

    @Test
    fun `only files of the media cache can be shared`() {
        val outside = File(context.cacheDir, "camera/shot.jpg").apply { parentFile!!.mkdirs(); writeText("x") }

        assertFailsWith<IllegalArgumentException> { shareIntent(context, OpenRequest(outside, "shot.jpg", "image/jpeg", share = true)) }
    }
}
