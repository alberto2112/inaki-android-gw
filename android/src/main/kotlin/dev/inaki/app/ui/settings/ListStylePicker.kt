package dev.inaki.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import dev.inaki.app.R
import dev.inaki.app.data.view.ListStyle

/**
 * The look of the chat list as two thumbnails side by side (list-styles, mockup "1 · Miniaturas").
 * The thumbnails follow the other list settings: avatars only without server tabs, longer
 * second lines with the last message.
 */
@Composable
internal fun ListStylePicker(selected: ListStyle, avatars: Boolean, lastMessage: Boolean, onSelect: (ListStyle) -> Unit) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.settings_list_style), style = MaterialTheme.typography.bodyLarge)
        Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ListStyle.entries.forEach { style ->
                Thumbnail(
                    style = style,
                    selected = style == selected,
                    avatars = avatars,
                    lastMessage = lastMessage,
                    onClick = { onSelect(style) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun Thumbnail(style: ListStyle, selected: Boolean, avatars: Boolean, lastMessage: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(bottom = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // A drawing of the list, not content: the label below names the choice.
        Column(
            Modifier
                .fillMaxWidth()
                .height(118.dp)
                .clip(shape)
                .border(2.dp, if (selected) accent else Unselected, shape)
                .background(if (style == ListStyle.CARDS) CardsTint else AirGround)
                .padding(if (style == ListStyle.CARDS) 7.dp else 2.dp)
                .clearAndSetSemantics {},
            verticalArrangement = Arrangement.spacedBy(if (style == ListStyle.CARDS) 5.dp else 0.dp),
        ) {
            repeat(3) { i -> SketchRow(style, i, last = i == 2, avatars, lastMessage) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (selected) Icon(Icons.Default.Check, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
            Text(
                stringResource(if (style == ListStyle.CARDS) R.string.list_style_cards else R.string.list_style_air),
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** One conversation drawn as bars: a bold one first, as an unread one. */
@Composable
private fun SketchRow(style: ListStyle, index: Int, last: Boolean, avatars: Boolean, lastMessage: Boolean) {
    val cards = style == ListStyle.CARDS
    val unread = index == 0
    Row(
        Modifier
            .fillMaxWidth()
            .then(
                if (cards) Modifier.shadow(1.dp, RoundedCornerShape(8.dp)).clip(RoundedCornerShape(8.dp)).background(Color.White).padding(horizontal = 8.dp, vertical = 7.dp)
                else Modifier.padding(horizontal = 8.dp),
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (avatars) Box(Modifier.size(18.dp).clip(CircleShape).background(AvatarTints[index]))
        Column(
            Modifier
                .weight(1f)
                .then(if (cards) Modifier else Modifier.padding(vertical = 8.dp)),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Bar(fraction = TitleWidths[index], height = 6, color = if (unread) Ink else Muted)
            Bar(fraction = if (lastMessage) LongWidths[index] else ShortWidths[index], height = 5, color = Faint)
            if (!cards && !last) Box(Modifier.fillMaxWidth().padding(top = 4.dp).height(1.dp).background(Outline))
        }
        if (unread) Box(Modifier.size(10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
    }
}

@Composable
private fun Bar(fraction: Float, height: Int, color: Color) {
    Box(Modifier.fillMaxWidth(fraction).height(height.dp).clip(RoundedCornerShape(3.dp)).background(color))
}

private val TitleWidths = listOf(0.7f, 0.55f, 0.62f)
private val ShortWidths = listOf(0.45f, 0.4f, 0.5f)
private val LongWidths = listOf(0.92f, 0.85f, 0.88f)
private val AvatarTints = listOf(Color(0xFFDAE2FF), Color(0xFFFFDCC2), Color(0xFFCDEBD7))
private val Ink = Color(0xFF1B1B21)
private val Muted = Color(0xFF8F8E99)
private val Faint = Color(0xFFCFCED8)
private val Outline = Color(0xFFE4E3EB)

/** Darker than [Outline] so the unselected thumbnail stands out on the settings tile (settings-categories S3). */
private val Unselected = Color(0xFFC6C5D0)
private val CardsTint = Color(0xFFF0F0F6)
private val AirGround = Color(0xFFFAF8FF)
