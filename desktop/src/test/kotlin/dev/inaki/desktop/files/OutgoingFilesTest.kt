package dev.inaki.desktop.files

import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.awt.Color
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BaseMultiResolutionImage
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OutgoingFilesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val picture = BufferedImage(6, 4, BufferedImage.TYPE_INT_ARGB).apply { setRGB(0, 0, Color.RED.rgb) }

    private fun copied(vararg what: Pair<DataFlavor, Any>) = Clipboard("test").apply {
        setContents(
            object : Transferable {
                override fun getTransferDataFlavors() = what.map { it.first }.toTypedArray()
                override fun isDataFlavorSupported(flavor: DataFlavor) = what.any { it.first == flavor }
                override fun getTransferData(flavor: DataFlavor) = what.firstOrNull { it.first == flavor }?.second ?: throw UnsupportedFlavorException(flavor)
            },
            null,
        )
    }

    @Test
    fun `copied files come before their names and their icon`() {
        val file = folder.newFile("a.txt")
        val clipboard = copied(DataFlavor.stringFlavor to "a.txt", DataFlavor.imageFlavor to picture, DataFlavor.javaFileListFlavor to listOf(file))
        assertEquals(listOf(file), assertNotNull(copiedFiles(clipboard))())
    }

    @Test
    fun `what has text is pasted as text, though it has a picture too`() {
        assertNull(copiedFiles(copied(DataFlavor.stringFlavor to "a cell", DataFlavor.imageFlavor to picture)))
        assertNull(copiedFiles(Clipboard("empty")))
    }

    @Test
    fun `a copied picture is a file until it is let go`() {
        val file = assertNotNull(copiedFiles(copied(DataFlavor.imageFlavor to picture)))().single()
        val read = ImageIO.read(file)
        assertEquals(6 to 4, read.width to read.height)
        assertEquals(Color.RED.rgb, read.getRGB(0, 0))
        assertEquals("image/png", file.toSend().mime)
        letGo(file.toSend())
        assertFalse(file.parentFile.exists())
    }

    @Test
    fun `the largest of its sizes is the one that is sent`() {
        val sizes = BaseMultiResolutionImage(picture, BufferedImage(12, 8, BufferedImage.TYPE_INT_ARGB))
        assertEquals(12, ImageIO.read(pastedPicture(sizes)).width)
    }

    @Test
    fun `a copy that is not there any more is told`() {
        val clipboard = Clipboard("test")
        val here = copied(DataFlavor.imageFlavor to picture).getContents(null)
        clipboard.setContents(here, null)
        val read = assertNotNull(copiedFiles(clipboard))
        clipboard.setContents(java.awt.datatransfer.StringSelection("other"), null)
        assertFailsWith<IOException> { read() }
    }

    @Test
    fun `a file of the person's is never deleted`() {
        val file = folder.newFile("a.txt")
        DesktopPickedFiles().release(listOf(file.toSend()))
        assertTrue(file.exists())
        // Not even with a name like ours in a folder that is not.
        val alike = folder.newFolder("inaki-pasted-1").resolve("a.txt").apply { writeText("mine") }
        DesktopPickedFiles().release(listOf(alike.toSend()))
        assertTrue(alike.exists())
    }

    @Test
    fun `letting go of a pasted picture deletes nothing else`() {
        val theirs = folder.newFolder("photos")
        val mine = theirs.resolve("a.png").apply { writeText("mine") }
        val link = File(System.getProperty("java.io.tmpdir"), "inaki-pasted-link-${System.nanoTime()}").toPath()
        Files.createSymbolicLink(link, theirs.toPath())
        try {
            letGo(link.resolve("a.png").toFile().toSend())
            assertTrue(mine.exists())
        } finally {
            Files.delete(link)
        }
        val pasted = pastedPicture(picture)
        val other = pasted.resolveSibling("other.txt").apply { writeText("not ours") }
        letGo(pasted.toSend())
        assertFalse(pasted.exists())
        assertTrue(other.exists())
        other.parentFile.deleteRecursively()
    }

    @Test
    fun `a file without a known kind is sent as such`() {
        assertEquals("application/octet-stream", folder.newFile("a.strange").toSend().mime)
        assertEquals("application/pdf", folder.newFile("a.pdf").toSend().mime)
    }
}
