package dev.inaki.app.ui.chat

import androidx.compose.ui.unit.Dp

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
