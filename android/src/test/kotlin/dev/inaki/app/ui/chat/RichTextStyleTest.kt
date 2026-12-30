package dev.inaki.app.ui.chat

import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.em
import kotlin.test.Test
import kotlin.test.assertEquals

class RichTextStyleTest {
    @Test
    fun `every mark is drawn in its style`() {
        val text = markdown("# Title\n**bold** *slanted* ~~gone~~ `code`").annotated()

        val styles = text.spanStyles.associate { text.text.substring(it.start, it.end) to it.item }
        assertEquals("Title\nbold slanted gone code", text.text)
        assertEquals(FontWeight.Bold to 1.25.em, styles.getValue("Title").run { fontWeight to fontSize })
        assertEquals(FontWeight.Bold, styles.getValue("bold").fontWeight)
        assertEquals(FontStyle.Italic, styles.getValue("slanted").fontStyle)
        assertEquals(TextDecoration.LineThrough, styles.getValue("gone").textDecoration)
        assertEquals(FontFamily.Monospace, styles.getValue("code").fontFamily)
    }

    @Test
    fun `a link opens its address`() {
        val text = markdown("See [the web](https://inaki.dev)").annotated()

        val link = text.getLinkAnnotations(0, text.length).single()
        assertEquals("the web", text.text.substring(link.start, link.end))
        assertEquals("https://inaki.dev", (link.item as LinkAnnotation.Url).url)
    }
}
