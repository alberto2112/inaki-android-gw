package dev.inaki.app.ui.chat

import android.content.Context
import coil3.ComponentRegistry
import coil3.ImageLoader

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
