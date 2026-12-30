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
    /** The largest power-of-two `inSampleSize` that keeps the long side at or above [target] pixels. */
    fun sampleSize(width: Int, height: Int, target: Int): Int {
        var sample = 1
        val longSide = max(width, height)
        while (target > 0 && longSide / (sample * 2) >= target) sample *= 2
        return sample
    }

    /** [bitmap] as JPEG, at the best quality that fits; null when even the lowest does not. */
    fun encode(bitmap: Bitmap): ByteArray? = AvatarLimits.best { quality ->
        ByteArrayOutputStream().use { out -> if (bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) out.toByteArray() else null }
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
            val (w, h) = AvatarLimits.fit(info.size.width, info.size.height)
            decoder.setTargetSize(w, h)
        }
        // Safety net: whatever the decoder gave, the long side sent is at most the limit.
        val (w, h) = AvatarLimits.fit(decoded.width, decoded.height)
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
