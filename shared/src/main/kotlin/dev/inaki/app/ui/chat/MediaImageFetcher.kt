package dev.inaki.app.ui.chat

import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import okio.Path.Companion.toOkioPath
import java.io.IOException

/** Memory-cache key of a [MediaImage]. */
class MediaImageKeyer : Keyer<MediaImage> {
    override fun key(data: MediaImage, options: Options) = "media:${data.key}"
}

/** The image's file could not be fetched, unlike one that is here and cannot be drawn. */
class MediaUnavailable(key: String) : IOException("Image $key is not available")

/** Reads a [MediaImage] from its cached file: the media cache is the disk cache, Coil has none of its own. */
class MediaImageFetcher(private val data: MediaImage, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val file = data.load() ?: throw MediaUnavailable(data.key)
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
