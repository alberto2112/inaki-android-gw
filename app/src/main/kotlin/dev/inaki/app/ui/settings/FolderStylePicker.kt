package dev.inaki.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import dev.inaki.app.R
import dev.inaki.app.data.view.FolderStyle
import dev.inaki.app.ui.common.FolderIcon

/** The look of the folders in the chat list as three thumbnails, and what the chosen one does (session-folders S7). */
@Composable
internal fun FolderStylePicker(selected: FolderStyle, onSelect: (FolderStyle) -> Unit) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.settings_folder_style), style = MaterialTheme.typography.bodyLarge)
        Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FolderStyle.entries.forEach { style ->
                Thumbnail(style, selected = style == selected, onClick = { onSelect(style) }, modifier = Modifier.weight(1f))
            }
        }
        Text(
            stringResource(
                when (selected) {
                    FolderStyle.CARD -> R.string.folder_style_card_detail
                    FolderStyle.HEADER -> R.string.folder_style_header_detail
                    FolderStyle.THREAD -> R.string.folder_style_thread_detail
                },
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Thumbnail(style: FolderStyle, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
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
        // A drawing of a folder with two sessions, not content: the label below names the choice.
        Box(
            Modifier
                .fillMaxWidth()
                .height(104.dp)
                .clip(shape)
                .border(2.dp, if (selected) accent else Unselected, shape)
                .background(ListGround)
                .padding(8.dp)
                .clearAndSetSemantics {},
        ) {
            when (style) {
                FolderStyle.CARD -> CardSketch()
                FolderStyle.HEADER -> HeaderSketch()
                FolderStyle.THREAD -> ThreadSketch()
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (selected) Icon(Icons.Default.Check, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
            Text(
                stringResource(
                    when (style) {
                        FolderStyle.CARD -> R.string.folder_style_card
                        FolderStyle.HEADER -> R.string.folder_style_header
                        FolderStyle.THREAD -> R.string.folder_style_thread
                    },
                ),
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CardSketch() {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(FolderGround).padding(5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        FolderSketch()
        repeat(2) { SessionSketch(it, Modifier.clip(RoundedCornerShape(6.dp)).background(Color.White).padding(6.dp)) }
    }
}

@Composable
private fun HeaderSketch() {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        FolderSketch()
        repeat(2) { SessionSketch(it, Modifier.clip(RoundedCornerShape(6.dp)).background(Color.White).padding(6.dp)) }
    }
}

@Composable
private fun ThreadSketch() {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.White).padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(18.dp)) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(Tints[0]))
                Box(Modifier.align(Alignment.BottomEnd).size(12.dp).clip(CircleShape).background(Tints[1]))
            }
            Box(Modifier.weight(1f)) { Line(0.8f, 6, Ink) }
            Dot()
        }
        Row(Modifier.height(48.dp).padding(start = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.width(2.dp).fillMaxHeight().clip(CircleShape).background(Thread))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 5.dp)) {
                repeat(2) { SessionSketch(it, Modifier) }
            }
        }
    }
}

@Composable
private fun FolderSketch() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Icon(FolderIcon, contentDescription = null, tint = FolderInk, modifier = Modifier.size(14.dp))
        Box(Modifier.weight(1f)) { Line(0.7f, 6, Ink) }
        Dot()
    }
}

@Composable
private fun SessionSketch(index: Int, modifier: Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(Tints[index]))
        Line(if (index == 0) 0.8f else 0.6f, 5, Muted)
    }
}

@Composable
private fun Dot() = Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))

@Composable
private fun Line(fraction: Float, height: Int, color: Color) =
    Box(Modifier.fillMaxWidth(fraction).height(height.dp).clip(RoundedCornerShape(3.dp)).background(color))

private val Tints = listOf(Color(0xFFBFCDFF), Color(0xFFFFDCC2))
private val Ink = Color(0xFF1B1B21)
private val Muted = Color(0xFFB4B3BE)
private val Unselected = Color(0xFFC6C5D0)
private val ListGround = Color(0xFFF0F0F6)
private val FolderGround = Color(0xFFD6DFF8)
private val FolderInk = Color(0xFF3B5BA9)
private val Thread = Color(0xFFB9C6EC)
