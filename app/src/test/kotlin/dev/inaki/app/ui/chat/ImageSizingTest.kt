package dev.inaki.app.ui.chat

import androidx.compose.ui.unit.dp
import dev.inaki.core.api.Attachment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** S6: an inline image never passes half the viewport's height, and the server's size reserves its space. */
class ImageSizingTest {
    @Test
    fun `a landscape image fills the width`() {
        val box = fitImage(aspect = 4f / 3f, maxWidth = 260.dp, maxHeight = 400.dp)

        assertEquals(260.dp, box.width)
        assertEquals(195.dp, box.height)
    }

    @Test
    fun `a tall image is capped at the height and narrowed to keep its shape`() {
        val box = fitImage(aspect = 0.1f, maxWidth = 260.dp, maxHeight = 300.dp)

        assertEquals(300.dp, box.height)
        assertEquals(30.dp, box.width)
    }

    @Test
    fun `an image exactly at the cap is not shrunk`() {
        val box = fitImage(aspect = 1f, maxWidth = 260.dp, maxHeight = 260.dp)

        assertEquals(ImageBox(260.dp, 260.dp), box)
    }

    @Test
    fun `a nonsense aspect falls back to a square`() {
        assertEquals(ImageBox(100.dp, 100.dp), fitImage(0f, 100.dp, 500.dp))
        assertEquals(ImageBox(100.dp, 100.dp), fitImage(Float.NaN, 100.dp, 500.dp))
    }

    @Test
    fun `the aspect comes from the width and height the server sent`() {
        assertEquals(2f, Attachment("f", "a.jpg", "image/jpeg", 1, width = 800, height = 400).aspectRatio)
    }

    @Test
    fun `without both dimensions, or with zero, the aspect is unknown`() {
        assertNull(Attachment("f", "a.jpg", "image/jpeg", 1).aspectRatio)
        assertNull(Attachment("f", "a.jpg", "image/jpeg", 1, width = 800).aspectRatio)
        assertNull(Attachment("f", "a.jpg", "image/jpeg", 1, width = 0, height = 400).aspectRatio)
    }
}
