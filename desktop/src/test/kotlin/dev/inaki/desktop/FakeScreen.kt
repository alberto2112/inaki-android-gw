package dev.inaki.desktop

import dev.inaki.core.devicetools.CaptureResult
import dev.inaki.desktop.tools.Screen
import java.util.concurrent.atomic.AtomicInteger
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface

/** Stands for the screen of this computer and for what its system says of it. */
class FakeScreen : Screen {
    val jpeg: ByteArray = Surface.makeRasterN32Premul(40, 20).use { it.makeImageSnapshot().use { picture -> picture.encodeToData(EncodedImageFormat.JPEG, 90)!!.bytes } }
    val taken = AtomicInteger()
    val asked = AtomicInteger()

    @Volatile
    var allowed = true

    override fun isAllowed() = allowed

    override fun askToAllow() {
        asked.incrementAndGet()
    }

    override suspend fun take(confirmed: Boolean): CaptureResult {
        if (!allowed) return CaptureResult.PermissionDenied
        taken.incrementAndGet()
        return CaptureResult.Taken(jpeg)
    }
}
