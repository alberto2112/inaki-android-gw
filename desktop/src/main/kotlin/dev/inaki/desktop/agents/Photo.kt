package dev.inaki.desktop.agents

import dev.inaki.app.ui.agents.AvatarLimits
import java.io.File
import java.util.concurrent.TimeUnit
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface

/** The pictures a photo can be made from. */
internal val PICTURES = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif")

/**
 * The picture in [file] as a JPEG a server takes for an agent's photo; null when it cannot be read
 * or made to fit. Off the main thread.
 */
internal fun avatarPhoto(file: File): ByteArray? = runCatching {
    val picture = if (file.extension.lowercase() in setOf("heic", "heif")) file.fromHeic() else read(file)
    picture?.use(::jpeg)
}.getOrNull()

private fun read(file: File): Image? = if (file.length() > MAX_READ) null else Image.makeFromEncoded(file.readBytes())

/** JPEG has no transparency: what is seen through goes on white, not on black. */
private fun jpeg(picture: Image): ByteArray? {
    return shrunk(picture, AvatarLimits.MAX_SIDE) { small -> AvatarLimits.best { quality -> small.encodeToData(EncodedImageFormat.JPEG, quality)?.use { it.bytes } } }
}

/** Gives [use] the [picture] on white, no longer than [maxSide] in either side. */
internal fun <T> shrunk(picture: Image, maxSide: Int, use: (Image) -> T): T {
    val (width, height) = AvatarLimits.fit(picture.width, picture.height, maxSide)
    return Surface.makeRasterN32Premul(width, height).use { surface ->
        surface.canvas.clear(Color.WHITE)
        surface.canvas.drawImageRect(
            picture,
            Rect.makeWH(picture.width.toFloat(), picture.height.toFloat()),
            Rect.makeWH(width.toFloat(), height.toFloat()),
            FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR),
            paint = null,
            strict = true,
        )
        surface.makeImageSnapshot().use(use)
    }
}

/** What an iPhone takes, which only macOS reads here. */
private fun File.fromHeic(): Image? {
    if (!SIPS.canExecute()) return null
    val copy = File.createTempFile("photo", ".jpg")
    try {
        val converting = ProcessBuilder(SIPS.path, "-s", "format", "jpeg", absolutePath, "--out", copy.path)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        if (!converting.waitFor(30, TimeUnit.SECONDS)) {
            converting.destroyForcibly()
            return null
        }
        return if (converting.exitValue() == 0) read(copy) else null
    } finally {
        copy.delete()
    }
}

private val SIPS = File("/usr/bin/sips")

/** No photo is as large; it is read whole. */
private const val MAX_READ = 100L * 1024 * 1024
