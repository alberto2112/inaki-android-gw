package dev.inaki.desktop.linux

import dev.inaki.core.devicetools.CaptureResult
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlinx.coroutines.runBlocking
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.bin.EmbeddedDBusDaemon
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import org.jetbrains.skia.Image
import org.junit.Assume.assumeFalse

/** With a bus of its own and a portal that answers as the ones of the desktops do. */
class LinuxScreenTest {
    private val folder = Files.createTempDirectory("portal").toFile()
    private val address = "unix:path=${folder.resolve("bus")}"
    private val bus by lazy { EmbeddedDBusDaemon("$address,listen=true") }
    private val opened = mutableListOf<DBusConnection>()

    @BeforeTest
    fun start() {
        assumeFalse("It has no such sockets", System.getProperty("os.name").startsWith("Windows"))
        bus.startInBackgroundAndWait(10_000)
    }

    @AfterTest
    fun stop() {
        opened.forEach { it.close() }
        bus.close()
        folder.deleteRecursively()
    }

    private fun connect() = DBusConnectionBuilder.forAddress(address).withShared(false).build()

    private class Portal(private val bus: DBusConnection, private val answer: UInt32, private val results: Map<String, Variant<*>>) : PortalScreenshot {
        var asked: Map<String, Variant<*>> = emptyMap()

        override fun Screenshot(parentWindow: String, options: Map<String, Variant<*>>): DBusPath {
            asked = options
            val caller = DBusConnection.getCallInfo().source.drop(1).replace('.', '_')
            val request = "${ScreenshotPortal.PATH}/request/$caller/${options.getValue("handle_token").value}"
            bus.sendMessage(PortalRequest.Response(request, answer, results))
            return DBusPath(request)
        }

        override fun getObjectPath() = ScreenshotPortal.PATH
        override fun isRemote() = false
    }

    private fun portal(answer: Int, results: Map<String, Variant<*>> = emptyMap()): Portal {
        val connection = connect().also(opened::add)
        return Portal(connection, UInt32(answer.toLong()), results).also {
            connection.requestBusName(ScreenshotPortal.NAME)
            connection.exportObject(ScreenshotPortal.PATH, it)
        }
    }

    private fun take() = runBlocking { LinuxScreen(onWayland = true, ScreenshotPortal(::connect)) { error("not asked") }.take(false) }

    private fun picture(name: String) = folder.resolve(name).also { ImageIO.write(BufferedImage(64, 32, BufferedImage.TYPE_INT_RGB), "png", it) }

    private fun sizeOf(result: CaptureResult) = Image.makeFromEncoded(assertIs<CaptureResult.Taken>(result).jpeg).use { it.width to it.height }

    @Test
    fun `the desktop gives the picture, and its file does not stay`() {
        val file = picture("Screenshot 1 ñ.png")
        val portal = portal(0, mapOf("uri" to Variant(file.toURI().toASCIIString().replace("file:/", "file:///"))))

        assertEquals(64 to 32, sizeOf(take()))
        assertEquals(false, portal.asked.getValue("interactive").value)
        assertFalse(file.exists())
    }

    @Test
    fun `refused, it is a permission that is missing`() {
        portal(2)

        assertEquals(CaptureResult.PermissionDenied, take())
    }

    @Test
    fun `a desktop without a portal is told`() {
        assertEquals("screenshot_failed", assertIs<CaptureResult.Failed>(take()).error)
    }

    @Test
    fun `under X11 nobody is asked`() {
        val screen = LinuxScreen(onWayland = false, ScreenshotPortal { error("asked") }) { BufferedImage(8000, 2000, BufferedImage.TYPE_INT_RGB) }

        // Made smaller to be sent.
        assertEquals(3840 to 960, sizeOf(runBlocking { screen.take(false) }))
    }
}
