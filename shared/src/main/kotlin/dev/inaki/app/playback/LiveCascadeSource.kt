package dev.inaki.app.playback

import dev.inaki.app.data.media.MediaCache
import dev.inaki.app.data.media.MediaKey
import dev.inaki.app.data.media.PinnedFile
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.FilesPage
import dev.inaki.core.api.FilesQuery
import dev.inaki.core.api.HttpErrors
import dev.inaki.core.api.InakiApi
import dev.inaki.core.api.LibraryFile
import dev.inaki.core.servers.LiveUpdate
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.ServerRepository
import kotlinx.coroutines.flow.Flow

/** [CascadeSource] over each server's API and the media cache, where the player takes its files from. */
class LiveCascadeSource(
    private val servers: ServerRepository,
    private val manager: ServerManager,
    private val media: MediaCache,
    override val events: Flow<LiveUpdate>,
) : CascadeSource {
    override suspend fun files(serverId: String, query: FilesQuery): ApiResult<FilesPage> =
        api(serverId)?.listFiles(query) ?: HttpErrors.noToken()

    override suspend fun fetch(serverId: String, file: LibraryFile): PinnedFile? {
        val api = api(serverId) ?: return null
        return media.obtainPinned(MediaKey(serverId, file.fileId), file.name) { target ->
            api.downloadFileTo(file.fileId, target) is ApiResult.Ok
        }
    }

    /** A server no longer paired (or removed) has no device token to call with. */
    private suspend fun api(serverId: String): InakiApi? = servers.get(serverId)?.let(manager::api)
}
