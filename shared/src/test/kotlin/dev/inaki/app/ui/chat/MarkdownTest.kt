package dev.inaki.app.ui.chat

import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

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
        assertEquals(FontWeight.Bold, styled("## Casas").first { it.first == "Casas" }.second.fontWeight)
    }

    @Test
    fun `marks that do not close are left as they are`() {
        assertEquals("2 * 3 = 6 and **open", markdown("2 * 3 = 6 and **open").text)
    }

    @Test
    fun `strikethrough, nested marks and escapes`() {
        val text = markdown("~~old~~ **bold *both*** \\*not italic\\*")

        assertEquals("old bold both *not italic*", text.text)
        val spans = styled("~~old~~ **bold *both*** \\*not italic\\*")
        assertEquals(TextDecoration.LineThrough, spans.first { it.first == "old" }.second.textDecoration)
        assertTrue(spans.any { it.first == "both" && it.second.fontStyle == FontStyle.Italic })
        assertTrue(spans.any { it.first == "bold both" && it.second.fontWeight == FontWeight.Bold })
    }

    @Test
    fun `links and bare urls can be opened`() {
        val text = markdown("Mira [la web](https://inaki.dev) o https://example.com/a.")

        assertEquals("Mira la web o https://example.com/a.", text.text)
        val urls = text.getLinkAnnotations(0, text.length).map {
            text.text.substring(it.start, it.end) to (it.item as LinkAnnotation.Url).url
        }
        assertEquals(listOf("la web" to "https://inaki.dev", "https://example.com/a" to "https://example.com/a"), urls)
    }

    @Test
    fun `nested and task list items`() {
        assertEquals(
            "• uno\n    • dos\n☐ pendiente\n☑ hecho",
            markdown("- uno\n    - dos\n- [ ] pendiente\n- [x] hecho").text,
        )
    }

    @Test
    fun `a table becomes its own block with header, rows and alignment`() {
        val blocks = markdownBlocks(
            """
            Precios:

            | Casa | Plazas | Precio |
            |:-----|:------:|-------:|
            | **La Cuadra** | 4 | 120 € |
            | Picu | 2 |
            Fin
            """.trimIndent(),
        )

        assertEquals(3, blocks.size)
        assertEquals("Precios:",assertIs<MarkdownBlock.Text>(blocks[0]).text.text)
        val table = assertIs<MarkdownBlock.Table>(blocks[1])
        assertEquals(listOf("Casa", "Plazas", "Precio"), table.header.map { it.text })
        assertEquals(listOf(listOf("La Cuadra", "4", "120 €"), listOf("Picu", "2", "")), table.rows.map { row -> row.map { it.text } })
        assertEquals(listOf(CellAlign.Start, CellAlign.Center, CellAlign.End), table.alignments)
        assertEquals(FontWeight.Bold, table.rows[0][0].spanStyles.single().item.fontWeight)
        assertEquals("Fin", assertIs<MarkdownBlock.Text>(blocks[2]).text.text)
    }

    @Test
    fun `pipes in code and escaped pipes stay inside the cell`() {
        val table = assertIs<MarkdownBlock.Table>(
            markdownBlocks("a | b\n--|--\n`x | y` | 1 \\| 2").single(),
        )
        assertEquals(listOf("x | y", "1 | 2"), table.rows.single().map { it.text })
    }

    @Test
    fun `a line with a pipe but no separator is plain text`() {
        val blocks = markdownBlocks("si | no\notra línea")
        assertEquals("si | no\notra línea", assertIs<MarkdownBlock.Text>(blocks.single()).text.text)
    }

    @Test
    fun `fenced code, quotes and rules are blocks`() {
        val blocks = markdownBlocks("```kotlin\nval a = **1**\n```\n> **dice**\n> algo\n---\nfin")

        assertEquals(MarkdownBlock.Code("val a = **1**", "kotlin"), blocks[0])
        val quote = assertIs<MarkdownBlock.Quote>(blocks[1])
        assertEquals("dice\nalgo", quote.text.text)
        assertEquals(MarkdownBlock.Rule, blocks[2])
        assertEquals("fin", assertIs<MarkdownBlock.Text>(blocks[3]).text.text)
    }

    @Test
    fun `an unclosed fence runs to the end`() {
        assertEquals(listOf(MarkdownBlock.Code("a\nb", "")), markdownBlocks("```\na\nb"))
    }
}
