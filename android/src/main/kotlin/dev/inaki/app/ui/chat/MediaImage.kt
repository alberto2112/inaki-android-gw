package dev.inaki.app.ui.chat

import android.content.Context
import coil3.ComponentRegistry
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import okio.Path.Companion.toOkioPath
import java.io.File
import java.io.IOException

/**
 * An attachment image as Coil's model (S6): [load] gets its file from the media cache, downloading
 * it once if needed. Two models with the same [key] (server and file id) are the same image.
 */
class MediaImage(val key: String, val load: suspend () -> File?) {
    override fun equals(other: Any?) = other is MediaImage && other.key == key

    override fun hashCode() = key.hashCode()
}

/** Memory-cache key of a [MediaImage]. */
internal class MediaImageKeyer : Keyer<MediaImage> {
    override fun key(data: MediaImage, options: Options) = "media:${data.key}"
}

/** Reads a [MediaImage] from its cached file: the media cache is the disk cache, Coil has none of its own. */
internal class MediaImageFetcher(private val data: MediaImage, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val file = data.load() ?: throw IOException("Image ${data.key} is not available")
        return SourceFetchResult(
            // A file, not a stream: the viewer's zoom reads regions of it without decoding it whole.
            source = ImageSource(file.toOkioPath(), options.fileSystem),
            mimeType = null,
            dataSource = DataSource.DISK,
        )
    }

    class Factory : Fetcher.Factory<MediaImage> {
        override fun create(data: MediaImage, options: Options, imageLoader: ImageLoader): Fetcher = MediaImageFetcher(data, options)
    }
}

/** The one image loader of the chats: [MediaImage]s only, nothing written to a disk cache of its own. */
internal object MediaImageLoader {
    @Volatile private var loader: ImageLoader? = null

    fun get(context: Context): ImageLoader = loader ?: synchronized(this) {
        loader ?: create(context.applicationContext).also { loader = it }
    }

    /** [more] is for tests, which decode with `BitmapFactory`: Robolectric has no working `ImageDecoder`. */
    fun create(context: Context, more: ComponentRegistry.Builder.() -> Unit = {}): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(MediaImageKeyer())
            add(MediaImageFetcher.Factory())
            more()
        }
        .diskCache(null)
        .build()
}
