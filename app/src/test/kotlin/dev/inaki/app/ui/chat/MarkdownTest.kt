package dev.inaki.app.ui.chat

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import kotlin.test.Test
import kotlin.test.assertEquals

class MarkdownTest {
    private fun styled(markdown: String) = markdown(markdown).let { text ->
        text.spanStyles.map { text.text.substring(it.start, it.end) to it.item }
    }

    @Test
    fun `bold, italic and code lose their marks and keep their style`() {
        val text = markdown("Casa **El Hayedo**, *cerca* y `process_photo`")

        assertEquals("Casa El Hayedo, cerca y process_photo", text.text)
        val spans = styled("Casa **El Hayedo**, *cerca* y `process_photo`").toMap()
        assertEquals(FontWeight.Bold, spans.getValue("El Hayedo").fontWeight)
        assertEquals(FontStyle.Italic, spans.getValue("cerca").fontStyle)
        assertEquals(FontFamily.Monospace, spans.getValue("process_photo").fontFamily)
    }

    @Test
    fun `list items become bullets and headings bold lines`() {
        val text = markdown("## Casas\n- **La Cuadra**, junto al río\n* Picu\n1. Uno")

        assertEquals("Casas\n• La Cuadra, junto al río\n• Picu\n1. Uno", text.text)
        assertEquals(FontWeight.Bold, styled("## Casas").single { it.first == "Casas" }.second.fontWeight)
    }

    @Test
    fun `marks that do not close are left as they are`() {
        assertEquals("2 * 3 = 6 and **open", markdown("2 * 3 = 6 and **open").text)
    }
}
