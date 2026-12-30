package dev.inaki.desktop.agents

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import dev.inaki.app.data.db.AgentAvatar
import dev.inaki.app.ui.agents.AVATAR_COLORS
import dev.inaki.app.ui.agents.avatarSeed
import dev.inaki.app.ui.agents.defaultAvatarColor
import dev.inaki.core.devicetools.AgentKey
import java.io.File
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap
import kotlin.jvm.optionals.getOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.MipmapMode

/** How each agent looks: its photo, which is its server's, and the color of its initial, which is this computer's. */
internal class Avatars(
    val colors: Map<AgentKey, AgentAvatar> = emptyMap(),
    val photos: Map<AgentKey, File> = emptyMap(),
    private val drawn: Drawn = Drawn(),
) {
    /** The photos already read, so a list does not read them again as it moves. A new photo is another file. */
    class Drawn {
        private val pictures = ConcurrentHashMap<File, Optional<ImageBitmap>>()

        fun of(file: File) = pictures[file]?.getOrNull()

        suspend fun read(file: File): ImageBitmap? = of(file) ?: withContext(Dispatchers.IO) {
            pictures.computeIfAbsent(file) { Optional.ofNullable(small(it)) }.getOrNull()
        }

        /** About as large as it is ever drawn: straight from its own size to a small one it would look rough. */
        private fun small(file: File): ImageBitmap? = runCatching {
            SkiaImage.makeFromEncoded(file.readBytes()).use { photo ->
                Bitmap().apply {
                    allocN32Pixels(SIDE, SIDE)
                    peekPixels()!!.use { photo.scalePixels(it, FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), cache = false) }
                    setImmutable()
                }.asComposeImageBitmap()
            }
        }.getOrNull()
    }

    fun drawnOf(photo: File) = drawn.of(photo)

    suspend fun read(photo: File) = drawn.read(photo)

    fun colorOf(key: AgentKey) = (colors[key]?.color ?: defaultAvatarColor(key.avatarSeed)).mod(AVATAR_COLORS.size)

    private companion object {
        const val SIDE = 192
    }
}

internal val LocalAvatars = compositionLocalOf { Avatars() }

/** The agent's photo, or its [name]'s initial on its color. It says nothing by itself: the name is beside it. */
@Composable
internal fun Avatar(key: AgentKey, name: String, size: Dp, modifier: Modifier = Modifier) {
    val avatars = LocalAvatars.current
    val photo = avatars.photos[key]
    val picture by produceState(photo?.let(avatars::drawnOf), photo) { value = photo?.let { avatars.read(it) } }
    val round = modifier.size(size).clip(CircleShape).clearAndSetSemantics { }
    picture?.let { return Image(it, contentDescription = null, round, contentScale = ContentScale.Crop, filterQuality = FilterQuality.Medium) }
    val (container, content) = AVATAR_COLORS[avatars.colorOf(key)]
    Box(round.background(Color(container)), contentAlignment = Alignment.Center) {
        Text(name.trim().firstOrNull()?.uppercase() ?: "?", color = Color(content), fontWeight = FontWeight.Medium, fontSize = (size.value * 0.42f).sp)
    }
}
