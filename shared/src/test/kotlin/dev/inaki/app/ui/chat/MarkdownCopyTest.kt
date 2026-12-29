package dev.inaki.app.ui.chat

import org.junit.Test
import kotlin.test.assertEquals

/** message-menu S4: an agent's answer on the clipboard, with and without its formatting. */
class MarkdownCopyTest {
    @Test
    fun `without formatting the marks go and the text stays`() = assertEquals(
        "Bread\n\nUse strong flour and water.\n• salt\n  • fine\n1. mix",
        markdownToPlain("# Bread\n\nUse **strong** `flour` and *water*.\n- salt\n  - fine\n1. mix"),
    )

    @Test
    fun `without formatting a link keeps its address, once`() = assertEquals(
        "See the recipe (https://a.b/c) or https://d.e",
        markdownToPlain("See [the recipe](https://a.b/c) or https://d.e"),
    )

    @Test
    fun `without formatting code, quotes and tables keep their content`() = assertEquals(
        "val a = \"**x**\"\n\nquoted\n\nname\tqty\nflour\t500",
        markdownToPlain("```kotlin\nval a = \"**x**\"\n```\n> quoted\n\n---\n\n| name | qty |\n|---|---|\n| **flour** | 500 |"),
    )

    @Test
    fun `formatted text has its headings, paragraphs and styles`() = assertEquals(
        "<h1>Bread</h1><p>Use <b>strong <i>flour</i></b>,<br><s>no</s> <code>salt</code></p><p>End</p>",
        markdownToHtml("# Bread\nUse **strong *flour***,\n~~no~~ `salt`\n\nEnd"),
    )

    @Test
    fun `formatted lists nest`() = assertEquals(
        "<ul><li>a<ul><li>b</li></ul></li><li>c</li></ul><ol start=\"2\"><li>d</li><li>e</li></ol><p>f</p>",
        markdownToHtml("- a\n  - b\n- c\n2. d\n3. e\n\nf"),
    )

    @Test
    fun `a numbered list goes on after a nested one`() = assertEquals(
        "<ol><li>a<ul><li>b</li></ul></li><li>c</li></ol>",
        markdownToHtml("1. a\n   - b\n2. c"),
    )

    @Test
    fun `formatted code, quotes, tables and rules`() = assertEquals(
        "<pre><code>a &lt; b</code></pre><blockquote><p>q</p></blockquote><hr>" +
            "<table><tr><th>n</th><th>q</th></tr><tr><td><b>f</b></td><td>5</td></tr></table>",
        markdownToHtml("```\na < b\n```\n> q\n\n---\n\n| n | q |\n|---|---|\n| **f** | 5 |"),
    )

    @Test
    fun `what the agent writes cannot add markup of its own`() = assertEquals(
        "<p>&lt;b&gt; &amp; <a href=\"https://a.b/?x=1&amp;y=&quot;2\">l</a></p>",
        markdownToHtml("<b> & [l](https://a.b/?x=1&y=\"2)"),
    )

    @Test
    fun `only web and mail links become links`() = assertEquals(
        "<p>l</p>",
        markdownToHtml("[l](javascript:alert)"),
    )
}
