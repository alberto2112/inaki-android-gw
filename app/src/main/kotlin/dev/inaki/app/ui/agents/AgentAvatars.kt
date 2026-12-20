package dev.inaki.app.ui.agents

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.inaki.app.R
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import dev.inaki.app.data.db.AgentAvatar
import dev.inaki.core.devicetools.AgentKey
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

/** Each agent's stored avatar, for the screens that draw agents (servers, session list, chat). */
val LocalAgentAvatars = compositionLocalOf<Map<AgentKey, AgentAvatar>> { emptyMap() }

/** What an agent's default color is derived from: stable for that agent of that server. */
val AgentKey.avatarSeed: String get() = "$serverId/$agentId"

/** Container and content color of each avatar color, fixed so they read the same in light and dark. */
val AvatarPalette: List<Pair<Color, Color>> = listOf(
    Color(0xFFCECBF6) to Color(0xFF3C3489),
    Color(0xFF9FE1CB) to Color(0xFF085041),
    Color(0xFFF5C4B3) to Color(0xFF712B13),
    Color(0xFFF4C0D1) to Color(0xFF72243E),
    Color(0xFFB5D4F4) to Color(0xFF0C447C),
    Color(0xFFC0DD97) to Color(0xFF27500A),
    Color(0xFFFAC775) to Color(0xFF633806),
    Color(0xFFD3D1C7) to Color(0xFF444441),
)

/** The color an avatar gets until the person picks one: stable for its [seed]. */
fun defaultAvatarColor(seed: String): Int = Math.floorMod(seed.hashCode(), AvatarPalette.size)

/** The agent's stored avatar from [LocalAgentAvatars], drawn at [size]; [name] gives the initial. */
@Composable
fun AgentAvatarOf(key: AgentKey, name: String, size: Dp, modifier: Modifier = Modifier) {
    val avatar = LocalAgentAvatars.current[key]
    AvatarImage(key.avatarSeed, name, avatar?.color, avatar?.photo, size, modifier)
}

/** A round avatar: the [photo] when there is one, else the [name]'s initial on its color. */
@Composable
fun AvatarImage(
    seed: String,
    name: String,
    color: Int?,
    photo: ByteArray?,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val bitmap = remember(photo) {
        photo?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier.size(size).clip(CircleShape),
        )
        return
    }
    val (container, content) = AvatarPalette[(color ?: defaultAvatarColor(seed)).mod(AvatarPalette.size)]
    Box(modifier.size(size).background(container, CircleShape), contentAlignment = Alignment.Center) {
        Text(
            name.trim().firstOrNull()?.uppercase() ?: "?",
            color = content,
            fontWeight = FontWeight.Medium,
            fontSize = (size.value * 0.42f).sp,
        )
    }
}

/** A large avatar with a pencil on its corner; one button for TalkBack, opening [onChange]. */
@Composable
fun EditableAvatar(seed: String, name: String, color: Int?, photo: ByteArray?, size: Dp, onChange: () -> Unit) {
    val description = stringResource(R.string.avatar_change)
    // Not clipped as a whole: the pencil sits on the corner, outside the circle.
    Box(Modifier.clearAndSetSemantics { contentDescription = description; role = Role.Button; onClick(description) { onChange(); true } }) {
        AvatarImage(seed, name, color, photo, size, Modifier.clip(CircleShape).clickable(onClick = onChange))
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .size(size * 0.34f)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary)
                .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape)
                .clickable(onClick = onChange),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(size * 0.18f))
        }
    }
}

/** Photo from the gallery, or a color for the initial while there is no photo. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AvatarSheet(
    seed: String,
    color: Int?,
    hasPhoto: Boolean,
    onPickPhoto: () -> Unit,
    onRemovePhoto: () -> Unit,
    onColor: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.avatar_pick_photo)) },
                leadingContent = { Icon(Icons.Default.AccountCircle, contentDescription = null) },
                modifier = Modifier.clickable(onClick = onPickPhoto),
            )
            if (hasPhoto) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.avatar_remove_photo), color = MaterialTheme.colorScheme.error) },
                    leadingContent = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                    modifier = Modifier.clickable(onClick = onRemovePhoto),
                )
            } else {
                Text(
                    stringResource(R.string.avatar_color),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                val current = color ?: defaultAvatarColor(seed)
                FlowRow(
                    Modifier.padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AvatarPalette.forEachIndexed { i, (container, _) ->
                        val chosen = i == current
                        val label = stringResource(R.string.avatar_color_n, i + 1)
                        Box(
                            Modifier
                                .size(40.dp)
                                .border(if (chosen) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                .padding(if (chosen) 5.dp else 0.dp)
                                .background(container, CircleShape)
                                .clip(CircleShape)
                                .clickable(role = Role.RadioButton) { onColor(i) }
                                .semantics { contentDescription = label; selected = chosen },
                        )
                    }
                }
            }
        }
    }
}

/** Side of the stored photo: enough for the largest avatar on a dense screen. */
private const val AVATAR_SIDE = 256

/**
 * The image at [uri] as a centered square JPEG of [AVATAR_SIDE] pixels, or null if it can't
 * be read. Decodes at a reduced size, so a camera photo never loads whole. Call off the main thread.
 */
fun squareAvatarJpeg(context: Context, uri: Uri): ByteArray? = runCatching {
    val source = ImageDecoder.createSource(context.contentResolver, uri)
    val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val shortSide = min(info.size.width, info.size.height)
        decoder.setTargetSampleSize(max(1, shortSide / AVATAR_SIDE))
    }
    val side = min(decoded.width, decoded.height)
    val square = Bitmap.createBitmap(decoded, (decoded.width - side) / 2, (decoded.height - side) / 2, side, side)
    val scaled = Bitmap.createScaledBitmap(square, AVATAR_SIDE, AVATAR_SIDE, true)
    ByteArrayOutputStream().use { out ->
        scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
        out.toByteArray()
    }
}.getOrNull()
