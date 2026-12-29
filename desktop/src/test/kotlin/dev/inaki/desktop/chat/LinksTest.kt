package dev.inaki.desktop.chat

import androidx.compose.ui.text.LinkAnnotation
import dev.inaki.app.ui.chat.markdown
import kotlin.test.Test
import kotlin.test.assertEquals

class LinksTest {
    private fun links(text: String) = markdown(text).annotated().let { shown ->
        shown.getLinkAnnotations(0, shown.length).map { (it.item as LinkAnnotation.Url).url }
    }

    @Test
    fun `web and mail addresses can be opened`() =
        assertEquals(listOf("https://a.b/c", "mailto:a@b.c"), links("[one](https://a.b/c) [two](mailto:a@b.c)"))

    @Test
    fun `files, other apps and broken addresses cannot`() {
        assertEquals(emptyList(), links("[a](file:///Applications/Calculator.app) [b](ssh://host) [c](notes.md) [d](https://a.b/%zz)"))
        assertEquals("a", markdown("[a](file:///etc/passwd)").annotated().text)
    }
}
