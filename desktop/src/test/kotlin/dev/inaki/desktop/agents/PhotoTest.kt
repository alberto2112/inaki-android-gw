package dev.inaki.desktop.agents

import dev.inaki.app.ui.agents.AvatarLimits
import dev.inaki.desktop.mac.onMac
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder

/** What is made of a picture to be an agent's photo. */
class PhotoTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** Its left half red and the other blue. */
    private fun halves(width: Int, height: Int) = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB).apply {
        createGraphics().run {
            color = Color.RED
            fillRect(0, 0, width / 2, height)
            color = Color.BLUE
            fillRect(width / 2, 0, width - width / 2, height)
            dispose()
        }
    }

    private fun written(name: String, picture: BufferedImage) = folder.newFile(name).also { ImageIO.write(picture, it.extension, it) }

    private fun photoOf(file: File): BufferedImage {
        val bytes = assertNotNull(avatarPhoto(file))
        assertTrue(bytes.size <= AvatarLimits.MAX_BYTES)
        assertEquals(0xFF.toByte() to 0xD8.toByte(), bytes[0] to bytes[1], "not a JPEG")
        return ImageIO.read(ByteArrayInputStream(bytes))
    }

    private fun BufferedImage.at(x: Double, y: Double) = Color(getRGB((width * x).toInt(), (height * y).toInt()))
    private fun Color.isRed() = red > 200 && blue < 60
    private fun Color.isBlue() = blue > 200 && red < 60

    @Test
    fun `a large picture is shrunk with its proportions, and a small one is not enlarged`() {
        val large = photoOf(written("large.png", halves(3000, 2000)))
        assertEquals(1024 to 683, large.width to large.height)
        assertTrue(large.at(0.25, 0.5).isRed() && large.at(0.75, 0.5).isBlue())
        val small = photoOf(written("small.png", halves(300, 200)))
        assertEquals(300 to 200, small.width to small.height)
    }

    @Test
    fun `what is seen through goes on white`() {
        val photo = photoOf(written("clear.png", BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB)))
        assertTrue(photo.at(0.5, 0.5).run { minOf(red, green, blue) > 250 })
    }

    @Test
    fun `a photo taken with the camera turned is put straight`() {
        val plain = ByteArrayOutputStream().also { ImageIO.write(halves(400, 200), "jpg", it) }.toByteArray()
        // EXIF: little endian, one entry, orientation (0x0112) 6: to be turned a quarter clockwise.
        val tiff = byteArrayOf(0x49, 0x49, 42, 0, 8, 0, 0, 0, 1, 0, 0x12, 1, 3, 0, 1, 0, 0, 0, 6, 0, 0, 0, 0, 0, 0, 0)
        val exif = "Exif".toByteArray() + byteArrayOf(0, 0) + tiff
        val size = exif.size + 2
        val turned = plain.copyOfRange(0, 2) + byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (size shr 8).toByte(), size.toByte()) + exif + plain.drop(2)
        val photo = photoOf(folder.newFile("turned.jpg").apply { writeBytes(turned) })
        assertEquals(200 to 400, photo.width to photo.height)
        assertTrue(photo.at(0.5, 0.25).isRed() && photo.at(0.5, 0.75).isBlue())
    }

    @Test
    fun `what an iPhone takes is read on a Mac`() {
        assumeTrue(onMac)
        val heic = folder.root.resolve("phone.heic")
        val made = ProcessBuilder("/usr/bin/sips", "-s", "format", "heic", written("phone.png", halves(400, 200)).path, "--out", heic.path)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start().waitFor()
        assumeTrue("this Mac does not write HEIC", made == 0 && heic.exists())
        val photo = photoOf(heic)
        assertEquals(400 to 200, photo.width to photo.height)
        assertTrue(photo.at(0.25, 0.5).isRed())
    }

    @Test
    fun `what is not a picture gives none`() {
        assertNull(avatarPhoto(folder.newFile("notes.png").apply { writeText("not a picture") }))
        assertNull(avatarPhoto(folder.newFile("notes.heic").apply { writeText("not a picture") }))
        assertNull(avatarPhoto(folder.root.resolve("gone.png")))
    }
}
