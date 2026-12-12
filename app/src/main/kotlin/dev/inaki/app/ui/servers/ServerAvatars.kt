package dev.inaki.app.ui.servers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.foundation.Image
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
import dev.inaki.app.data.db.ServerAvatar
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

/** Each server's stored avatar, by id, for the screens that draw servers (list, tabs). */
val LocalServerAvatars = compositionLocalOf<Map<String, ServerAvatar>> { emptyMap() }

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

/** The color a server gets until the person picks one: stable for its id. */
fun defaultAvatarColor(serverId: String): Int = Math.floorMod(serverId.hashCode(), AvatarPalette.size)

/** The server's stored avatar from [LocalServerAvatars], drawn at [size]. */
@Composable
fun ServerAvatarOf(serverId: String, alias: String, size: Dp, modifier: Modifier = Modifier) {
    val avatar = LocalServerAvatars.current[serverId]
    ServerAvatarImage(serverId, alias, avatar?.color, avatar?.photo, size, modifier)
}

/** A round avatar: the [photo] when there is one, else the alias initial on its color. */
@Composable
fun ServerAvatarImage(
    serverId: String,
    alias: String,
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
    val (container, content) = AvatarPalette[(color ?: defaultAvatarColor(serverId)).mod(AvatarPalette.size)]
    Box(modifier.size(size).background(container, CircleShape), contentAlignment = Alignment.Center) {
        Text(
            alias.trim().firstOrNull()?.uppercase() ?: "?",
            color = content,
            fontWeight = FontWeight.Medium,
            fontSize = (size.value * 0.42f).sp,
        )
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
