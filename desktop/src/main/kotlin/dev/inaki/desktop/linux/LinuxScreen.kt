package dev.inaki.desktop.linux

import dev.inaki.core.devicetools.CaptureResult
import dev.inaki.desktop.tools.Screen
import dev.inaki.desktop.tools.notTaken
import dev.inaki.desktop.tools.screenshotIn
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Robot
import java.awt.image.BufferedImage
import java.io.File
import java.net.URI
import java.util.concurrent.TimeoutException
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder

/** Under Wayland only the desktop can capture the screen, and it is asked to; under X11 any app can. */
internal class LinuxScreen(
    private val onWayland: Boolean = !System.getenv("WAYLAND_DISPLAY").isNullOrEmpty(),
    private val portal: ScreenshotPortal = ScreenshotPortal { DBusConnectionBuilder.forSessionBus().withShared(false).build() },
    private val x11: () -> BufferedImage = ::everyMonitor,
) : Screen {
    /** The desktop says it when it is asked for the first picture. */
    override fun isAllowed() = true

    override fun askToAllow() = Unit

    override suspend fun take(confirmed: Boolean): CaptureResult = runInterruptible(Dispatchers.IO) {
        try {
            if (onWayland) fromPortal() else fromX11()
        } catch (stopped: InterruptedException) {
            throw stopped
        } catch (_: TimeoutException) {
            notTaken("The desktop did not answer in time: it may be asking the user for permission.")
        } catch (error: Exception) {
            notTaken("The desktop of this computer does not take screenshots for apps (${error::class.java.simpleName}).")
        } catch (error: LinkageError) {
            notTaken("This computer lacks a library to capture the screen (${error::class.java.simpleName}).")
        }
    }

    private fun fromPortal(): CaptureResult {
        val file = File(URI(portal.take(WAIT_SECONDS) ?: return CaptureResult.PermissionDenied))
        return try {
            screenshotIn(file)
        } finally {
            // Made for this, in some desktops among the pictures of the person.
            file.delete()
        }
    }

    private fun fromX11(): CaptureResult {
        val file = File.createTempFile("screen", ".png")
        return try {
            ImageIO.write(x11(), "png", file)
            screenshotIn(file)
        } finally {
            file.delete()
        }
    }

    private companion object {
        /** The person may have to answer, and the one who asked waits for two minutes. */
        const val WAIT_SECONDS = 60L
    }
}

private fun everyMonitor(): BufferedImage {
    val monitors = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { it.defaultConfiguration.bounds }
    return Robot().createScreenCapture(monitors.reduce(Rectangle::union))
}
