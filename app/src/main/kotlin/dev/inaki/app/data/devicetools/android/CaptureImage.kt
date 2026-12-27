package dev.inaki.app.data.devicetools.android

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.core.graphics.scale
import dev.inaki.app.ui.agents.AvatarUpload
import java.io.ByteArrayOutputStream

/**
 * Prepares a photo or a screenshot for the server (capture-tools S5): upright, small enough to
 * upload fast, and re-encoded, so no camera metadata leaves the phone.
 */
internal object CaptureImage {
    /** Longest side sent: text in a screenshot is still readable. */
    const val MAX_SIDE = 2400

    private const val QUALITY = 85

    fun encode(source: Bitmap, rotationDegrees: Int = 0): ByteArray {
        val (width, height) = AvatarUpload.fit(source.width, source.height, MAX_SIDE)
        val scaled = if (width == source.width && height == source.height) source else source.scale(width, height)
        val upright = if (rotationDegrees == 0) {
            scaled
        } else {
            val turn = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
            Bitmap.createBitmap(scaled, 0, 0, scaled.width, scaled.height, turn, true)
        }
        return ByteArrayOutputStream().use { out ->
            check(upright.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)) { "JPEG encoding failed" }
            out.toByteArray()
        }
    }
}
