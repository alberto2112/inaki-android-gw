package dev.inaki.app.ui.chat

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.em

/** The text with its marks as styles, and its links ready to open. */
internal fun RichText.annotated(): AnnotatedString = buildAnnotatedString {
    append(text)
    spans.forEach { (start, end, mark) ->
        when (mark) {
            is RichText.Mark.Link -> addLink(LinkAnnotation.Url(mark.url, LINK_STYLES), start, end)
            else -> addStyle(mark.style(), start, end)
        }
    }
}

private val LINK_STYLES = TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))

private fun RichText.Mark.style(): SpanStyle = when (this) {
    RichText.Mark.Bold -> SpanStyle(fontWeight = FontWeight.Bold)
    RichText.Mark.Italic -> SpanStyle(fontStyle = FontStyle.Italic)
    RichText.Mark.Struck -> SpanStyle(textDecoration = TextDecoration.LineThrough)
    RichText.Mark.Code -> SpanStyle(fontFamily = FontFamily.Monospace)
    is RichText.Mark.Heading -> SpanStyle(fontWeight = FontWeight.Bold, fontSize = when (level) { 1 -> 1.25.em; 2 -> 1.15.em; else -> 1.em })
    is RichText.Mark.Link -> SpanStyle()
}
