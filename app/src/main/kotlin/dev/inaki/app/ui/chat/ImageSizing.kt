package dev.inaki.app.ui.chat

import androidx.compose.ui.unit.Dp
import dev.inaki.core.api.Attachment

/** The room an inline image takes in a bubble. */
internal data class ImageBox(val width: Dp, val height: Dp)

/**
 * The biggest box of [aspect] (width / height) inside [maxWidth] x [maxHeight]: a tall image is
 * narrowed so its height never passes the cap (S6: half the viewport).
 */
internal fun fitImage(aspect: Float, maxWidth: Dp, maxHeight: Dp): ImageBox {
    val safe = if (aspect.isFinite() && aspect > 0f) aspect else 1f
    val height = maxWidth / safe
    return if (height <= maxHeight) ImageBox(maxWidth, height) else ImageBox(maxHeight * safe, maxHeight)
}

/** Width over height as the server told it, so the space can be reserved before the image loads. */
internal val Attachment.aspectRatio: Float?
    get() {
        val w = width ?: return null
        val h = height ?: return null
        return if (w > 0 && h > 0) w.toFloat() / h else null
    }
