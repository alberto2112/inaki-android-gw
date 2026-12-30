package dev.inaki.desktop.chat

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlin.test.Test
import kotlin.test.assertEquals

class ZoomTest {
    private val picture = Size(400f, 200f)
    private val room = Size(400f, 400f)
    private val zoom = Zoom()

    @Test
    fun `coming closer leaves in place what is under the pointer`() {
        val at = Offset(100f, 0f)
        zoom.by(2f, at, picture, room)
        assertEquals(2f, zoom.scale)
        // That point was at 100 from the centre: twice as large, moved back 100, it still is.
        assertEquals(Offset(-100f, 0f), zoom.offset)
    }

    @Test
    fun `it is never smaller than whole nor closer than eight times`() {
        zoom.by(0.1f, Offset.Zero, picture, room)
        assertEquals(1f, zoom.scale)
        zoom.by(100f, Offset.Zero, picture, room)
        assertEquals(8f, zoom.scale)
    }

    @Test
    fun `dragging stops at the edges`() {
        zoom.drag(Offset(50f, 50f), picture, room)
        assertEquals(Offset.Zero, zoom.offset, "whole, there is nowhere to go")
        zoom.by(3f, Offset.Zero, picture, room)
        zoom.drag(Offset(9_999f, -9_999f), picture, room)
        assertEquals(Offset(400f, -100f), zoom.offset)
    }

    @Test
    fun `a double click comes closer and goes back to whole`() {
        zoom.toggle(Offset(50f, 0f), picture, room)
        assertEquals(2.5f, zoom.scale)
        zoom.toggle(Offset(50f, 0f), picture, room)
        assertEquals(1f, zoom.scale)
        assertEquals(Offset.Zero, zoom.offset)
    }
}
