package dev.inaki.app.ui.library

import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.DownloadedFileInfo
import dev.inaki.core.api.FilesPage
import dev.inaki.core.api.FilesQuery
import dev.inaki.core.api.HttpErrors
import dev.inaki.core.api.InakiApi
import dev.inaki.core.servers.LiveUpdate
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.ServerRepository
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * [LibrarySource] over each server's API. The server row is read on every call, so an address
 * edited while the library is open is used at once.
 */
class LiveLibrarySource(
    private val servers: ServerRepository,
    private val manager: ServerManager,
    updates: Flow<LiveUpdate> = emptyFlow(),
) : LibrarySource {
    override val events: Flow<LiveUpdate> = updates

    override suspend fun files(serverId: String, query: FilesQuery): ApiResult<FilesPage> =
        call(serverId) { it.listFiles(query) }

    override suspend fun download(serverId: String, fileId: String, target: File): ApiResult<DownloadedFileInfo> =
        call(serverId) { it.downloadFileTo(fileId, target) }

    override suspend fun thumbnail(serverId: String, fileId: String, target: File): ApiResult<DownloadedFileInfo?> =
        call(serverId) { it.downloadThumbnailTo(fileId, target) }

    /** A server no longer paired (or removed) has no device token to call with. */
    private suspend fun <T> call(serverId: String, block: suspend (InakiApi) -> ApiResult<T>): ApiResult<T> {
        val api = servers.get(serverId)?.let(manager::api) ?: return HttpErrors.noToken()
        return block(api)
    }
}
