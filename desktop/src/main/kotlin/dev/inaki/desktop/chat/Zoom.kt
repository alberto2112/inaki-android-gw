package dev.inaki.desktop.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size

/** How closely a picture is seen: [scale] times the size it fits with, moved [offset] from the centre. */
internal class Zoom {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set

    /** Comes closer, or away, leaving in its place what is at [at], measured from the centre of the [room]. */
    fun by(factor: Float, at: Offset, picture: Size, room: Size) {
        val next = (scale * factor).coerceIn(1f, MAX)
        val moved = at - (at - offset) * (next / scale)
        scale = next
        offset = moved.within(picture, room)
    }

    fun drag(by: Offset, picture: Size, room: Size) {
        offset = (offset + by).within(picture, room)
    }

    /** Close to the point [at], or whole again. */
    fun toggle(at: Offset, picture: Size, room: Size) = by(if (scale > 1f) 1f / scale else CLOSE, at, picture, room)

    /** The picture never leaves a gap it could fill; what fits stays centred. */
    private fun Offset.within(picture: Size, room: Size): Offset {
        val x = ((picture.width * scale - room.width) / 2).coerceAtLeast(0f)
        val y = ((picture.height * scale - room.height) / 2).coerceAtLeast(0f)
        return Offset(this.x.coerceIn(-x, x), this.y.coerceIn(-y, y))
    }

    private companion object {
        const val MAX = 8f
        const val CLOSE = 2.5f
    }
}
