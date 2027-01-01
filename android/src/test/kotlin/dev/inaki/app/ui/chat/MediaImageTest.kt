package dev.inaki.app.ui.chat

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import coil3.decode.BitmapFactoryDecoder
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Size
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals

/** S6: Coil reads images from the media cache's files, with no disk cache of its own. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MediaImageTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val loader = MediaImageLoader.create(context) { add(BitmapFactoryDecoder.Factory()) }

    private fun png(): File = File.createTempFile("img", ".bin", context.cacheDir).also {
        it.outputStream().use { out -> Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, out) }
    }

    private fun load(image: MediaImage) = runBlocking {
        loader.execute(ImageRequest.Builder(context).data(image).size(Size.ORIGINAL).build())
    }

    @Test
    fun `an image is decoded from the file the cache gives`() {
        val result = load(MediaImage("srv/f1") { png() })

        // Its cause is the only thing that tells why a photo is not drawn.
        if (result is ErrorResult) throw AssertionError("not decoded", result.throwable)
        assertIs<SuccessResult>(result)
        assertEquals(4, result.image.width)
        assertEquals(3, result.image.height)
    }

    @Test
    fun `an image the cache cannot give is an error, not a crash`() {
        assertIs<ErrorResult>(load(MediaImage("srv/f2") { null }))
    }

    @Test
    fun `two models for the same server and file are the same image`() {
        assertEquals(MediaImage("srv/f1") { null }, MediaImage("srv/f1") { png() })
        assertNotEquals(MediaImage("srv/f1") { null }, MediaImage("other/f1") { null })
        assertEquals(MediaImage("srv/f1") { null }.hashCode(), MediaImage("srv/f1") { null }.hashCode())
    }

    @Test
    fun `the memory cache key tells servers apart`() {
        val keyer = MediaImageKeyer()
        val options = coil3.request.Options(context)

        assertNotEquals(keyer.key(MediaImage("a/f") { null }, options), keyer.key(MediaImage("b/f") { null }, options))
    }
}
