package dev.inaki.desktop.mac

import com.sun.jna.NativeLibrary
import com.sun.jna.Structure
import com.sun.jna.ptr.IntByReference
import dev.inaki.core.devicetools.CaptureResult
import dev.inaki.desktop.tools.Screen
import dev.inaki.desktop.tools.notTaken
import dev.inaki.desktop.tools.screenshotIn
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

/** With the tool of macOS, which counts as the app for the permission to record the screen. */
internal object MacScreen : Screen {
    private val graphics by lazy { NativeLibrary.getInstance("CoreGraphics") }

    // A bool is one byte: what comes with it means nothing.
    override fun isAllowed() = graphics.getFunction("CGPreflightScreenCaptureAccess").invokeInt(emptyArray()) and 0xFF != 0

    /** Only the first time: after that the person has to go to the settings. */
    override fun askToAllow() {
        graphics.getFunction("CGRequestScreenCaptureAccess").invokeInt(emptyArray())
    }

    override suspend fun take(confirmed: Boolean): CaptureResult {
        // Without it there would be a picture all the same, of the wallpaper alone.
        if (!isAllowed()) return CaptureResult.PermissionDenied
        return runInterruptible(Dispatchers.IO) { capture() }
    }

    private fun capture(): CaptureResult {
        val area = desktop(displays()) ?: return notTaken("No screen is on.")
        val file = File.createTempFile("screen", ".png")
        try {
            val taking = ProcessBuilder(TOOL, "-x", "-t", "png", "-R", area, file.path)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            try {
                if (!taking.waitFor(WAIT_SECONDS, TimeUnit.SECONDS)) return notTaken("macOS did not answer in time.")
            } finally {
                taking.destroyForcibly()
            }
            return if (taking.exitValue() == 0 && file.length() > 0) screenshotIn(file) else notTaken("macOS did not give the picture.")
        } catch (_: IOException) {
            return notTaken("The tool of macOS could not be started.")
        } finally {
            file.delete()
        }
    }

    private fun displays(): List<Bounds> {
        val ids = IntArray(MOST)
        val count = IntByReference()
        if (graphics.getFunction("CGGetActiveDisplayList").invokeInt(arrayOf(MOST, ids, count)) != 0) return emptyList()
        val bounds = graphics.getFunction("CGDisplayBounds")
        return ids.take(count.value).map { bounds.invoke(Rect::class.java, arrayOf(it)) as Rect }.map { Bounds(it.x, it.y, it.width, it.height) }
    }

    internal data class Bounds(val x: Double, val y: Double, val width: Double, val height: Double)

    /** What holds all of [displays], as the tool takes it; null without any. */
    internal fun desktop(displays: List<Bounds>): String? {
        if (displays.isEmpty()) return null
        val left = floor(displays.minOf { it.x }).toInt()
        val top = floor(displays.minOf { it.y }).toInt()
        val right = ceil(displays.maxOf { it.x + it.width }).toInt()
        val bottom = ceil(displays.maxOf { it.y + it.height }).toInt()
        return "$left,$top,${right - left},${bottom - top}"
    }

    /** A `CGRect`. */
    @Structure.FieldOrder("x", "y", "width", "height")
    class Rect : Structure(), Structure.ByValue {
        @JvmField var x = 0.0
        @JvmField var y = 0.0
        @JvmField var width = 0.0
        @JvmField var height = 0.0
    }

    private const val TOOL = "/usr/sbin/screencapture"
    private const val WAIT_SECONDS = 20L
    private const val MOST = 32
}
