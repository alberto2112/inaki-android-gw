package dev.inaki.desktop.chat

import coil3.ImageLoader
import coil3.decode.Decoder
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import java.io.IOException

/**
 * Refuses the pictures that would take too much memory: whatever the size they are shown at, they
 * are first decoded whole. The rest go on to the next decoder.
 */
internal class TooLarge : Decoder.Factory {
    override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
        val pixels = try {
            Data.makeFromBytes(result.source.file().toFile().readBytes()).use { data ->
                Codec.makeFromData(data).use { it.width.toLong() * it.height }
            }
        } catch (_: IllegalArgumentException) {
            // Not a picture: the next decoder says so.
            return null
        }
        return if (pixels <= MAX_PIXELS) null else Decoder { throw IOException("A picture of $pixels pixels") }
    }
}

/** Half a gigabyte once decoded. The largest photos of a phone are smaller, but for a few. */
private const val MAX_PIXELS = 128_000_000L
