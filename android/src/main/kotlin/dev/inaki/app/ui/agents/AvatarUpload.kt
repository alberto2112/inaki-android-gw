package dev.inaki.app.ui.agents

import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.ByteArrayOutputStream
import kotlin.math.max

/**
 * Prepares a picked image for `PUT /v1/agents/{id}/avatar` (agent-avatar S10). The server refuses
 * bodies over 2 MiB and a phone photo is 5-15 MB, so the image is scaled and re-encoded here first.
 */
object AvatarUpload {
    /** Longest side sent: the server crops to a 512 px square, so this leaves room for the crop. */
    const val MAX_SIDE = 1024

    /** The server's body cap is 2 MiB; stay under it with room for the envelope. */
    const val MAX_BYTES = 2 * 1024 * 1024 - 64 * 1024

    /** JPEG qualities tried in order until the result fits [MAX_BYTES]. */
    private val QUALITIES = intArrayOf(90, 80, 65, 50)

    /** The size [width]×[height] shrinks to so its long side is at most [maxSide]; never enlarges. */
    fun fit(width: Int, height: Int, maxSide: Int = MAX_SIDE): Pair<Int, Int> {
        val longSide = max(width, height)
        if (longSide <= maxSide || width <= 0 || height <= 0) return width to height
        val scale = maxSide.toDouble() / longSide
        return max(1, Math.round(width * scale).toInt()) to max(1, Math.round(height * scale).toInt())
    }

    /** The largest power-of-two `inSampleSize` that keeps the long side at or above [target] pixels. */
    fun sampleSize(width: Int, height: Int, target: Int): Int {
        var sample = 1
        val longSide = max(width, height)
        while (target > 0 && longSide / (sample * 2) >= target) sample *= 2
        return sample
    }

    /** [bitmap] as JPEG, at the best quality that fits [MAX_BYTES]; null when even the lowest does not. */
    fun encode(bitmap: Bitmap): ByteArray? {
        for (quality in QUALITIES) {
            val bytes = ByteArrayOutputStream().use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) return null
                out.toByteArray()
            }
            if (bytes.size <= MAX_BYTES) return bytes
        }
        return null
    }

    /**
     * The image at [uri] as a JPEG ready to upload, or null if it can't be read or won't fit. Decoded
     * at a reduced size (a camera photo is never loaded whole); [ImageDecoder] applies the EXIF
     * orientation. Call off the main thread.
     */
    fun prepare(context: Context, uri: Uri): ByteArray? = runCatching {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val (w, h) = fit(info.size.width, info.size.height)
            decoder.setTargetSize(w, h)
        }
        // Safety net: whatever the decoder gave, the long side sent is at most MAX_SIDE.
        val (w, h) = fit(decoded.width, decoded.height)
        val bitmap = if (w == decoded.width && h == decoded.height) decoded else decoded.scale(w, h)
        encode(if (bitmap.hasAlpha()) onWhite(bitmap) else bitmap)
    }.getOrNull()

    /** JPEG has no transparency: a transparent PNG would turn black, so it is flattened onto white. */
    private fun onWhite(bitmap: Bitmap): Bitmap {
        val flat = createBitmap(bitmap.width, bitmap.height)
        Canvas(flat).apply {
            drawColor(Color.WHITE)
            drawBitmap(bitmap, 0f, 0f, null)
        }
        return flat
    }
}
