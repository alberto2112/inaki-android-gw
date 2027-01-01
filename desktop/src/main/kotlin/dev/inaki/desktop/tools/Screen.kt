package dev.inaki.desktop.tools

import dev.inaki.core.devicetools.CaptureResult
import dev.inaki.core.devicetools.DeviceToolErrors
import dev.inaki.core.devicetools.ScreenshotTaker
import dev.inaki.desktop.agents.shrunk
import dev.inaki.desktop.linux.LinuxScreen
import dev.inaki.desktop.mac.MacScreen
import java.io.File
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

/** The whole desktop of this computer, every monitor in one picture. */
interface Screen : ScreenshotTaker {
    /** Whether the system lets the app capture it, as far as it can be known without asking the person. */
    fun isAllowed(): Boolean

    /** Has the system ask the person, where it does so beforehand. */
    fun askToAllow()
}

/** The one of this computer; null on Windows, where nobody has made it. */
internal fun screen(os: String = System.getProperty("os.name")): Screen? = when (platformOf(os)) {
    "macos" -> MacScreen
    "linux" -> LinuxScreen()
    else -> null
}

/** The picture in [file] as it is sent: a JPEG, small enough to upload fast. */
internal fun screenshotIn(file: File): CaptureResult {
    val jpeg = runCatching {
        Image.makeFromEncoded(file.readBytes()).use { whole ->
            shrunk(whole, MAX_SIDE) { small -> small.encodeToData(EncodedImageFormat.JPEG, QUALITY)?.use { it.bytes } }
        }
    }.getOrNull()
    return if (jpeg == null) notTaken("The picture the system gave cannot be read.") else CaptureResult.Taken(jpeg)
}

internal fun notTaken(why: String) = CaptureResult.Failed(DeviceToolErrors.SCREENSHOT_FAILED, why)

/** Text is still readable, with two monitors side by side too. */
private const val MAX_SIDE = 3840
private const val QUALITY = 85
