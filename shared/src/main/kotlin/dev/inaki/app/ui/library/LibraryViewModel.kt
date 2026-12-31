package dev.inaki.app.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.inaki.app.data.media.MediaCache
import dev.inaki.app.data.media.MediaDurations
import dev.inaki.app.data.media.MediaKey
import dev.inaki.app.data.media.MediaPin
import dev.inaki.app.playback.AudioPlayback
import dev.inaki.app.playback.AudioPlayer
import dev.inaki.app.playback.AudioProgress
import dev.inaki.app.playback.AudioTrack
import dev.inaki.app.playback.audioTrackId
import dev.inaki.app.playback.TrackLabel
import dev.inaki.app.playback.CascadeFrom
import dev.inaki.app.playback.ChatTarget
import dev.inaki.app.ui.chat.FileSaver
import dev.inaki.app.ui.chat.MediaImage
import dev.inaki.app.ui.chat.OpenRequest
import dev.inaki.app.ui.chat.VoicePlayback
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Attachment
import dev.inaki.core.api.DownloadedFileInfo
import dev.inaki.core.api.FileKind
import dev.inaki.core.api.FilesOrder
import dev.inaki.core.api.FilesPage
import dev.inaki.core.api.FilesQuery
import dev.inaki.core.api.LibraryFile
import dev.inaki.core.api.MessageBody
import dev.inaki.core.library.LibraryList
import dev.inaki.core.servers.CachedSession
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import dev.inaki.core.api.FileOrigin
import dev.inaki.core.events.ServerEvent
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.servers.LiveUpdate
import java.time.OffsetDateTime
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** What the library asks of a server: its page of files, and the bytes of a file or its thumbnail. */
interface LibrarySource {
    suspend fun files(serverId: String, query: FilesQuery): ApiResult<FilesPage>

    /** Streams the original into [target] (`GET /v1/files/{id}`). */
    suspend fun download(serverId: String, fileId: String, target: File): ApiResult<DownloadedFileInfo>

    /** Streams the thumbnail into [target]; `Ok(null)` is "this file has none". */
    suspend fun thumbnail(serverId: String, fileId: String, target: File): ApiResult<DownloadedFileInfo?>

    /** The live updates of every server (media-library S11): the library keeps the ones of its server. */
    val events: Flow<LiveUpdate> get() = emptyFlow()
}

/** A server the library can switch to: paired, so it has a token. */
data class LibraryServer(val id: String, val alias: String)

/** A chat of the current server, for the Chat chip's picker and the rows' "chat" line. */
data class LibraryChat(val sessionId: String, val title: String?, val inbox: Boolean, val agentName: String?)

sealed interface LibraryProblem {
    /** The page could not be loaded: offline or the server did not answer. */
    data object LoadFailed : LibraryProblem

    data object PlaybackFailed : LibraryProblem

    data class OpenFailed(val name: String) : LibraryProblem

    data class NoAppToOpen(val name: String) : LibraryProblem

    data class FileSaved(val name: String) : LibraryProblem

    data class SaveFailed(val name: String) : LibraryProblem
}

data class LibraryState(
    /** The server on screen. */
    val serverId: String,
    val servers: List<LibraryServer> = emptyList(),
    /** The chat this library is locked to (S7), or null for the server's library. */
    val lockedSession: String? = null,
    val type: FileKind? = null,
    val origin: FileOrigin? = null,
    /** The Chat chip's choice; never set while the library is [lockedSession]-locked. */
    val chat: String? = null,
    val searching: Boolean = false,
    val search: String = "",
    /** The date sort (S4): newest first unless the person turned it; not kept once the library closes. */
    val order: FilesOrder = FilesOrder.NEWEST,
    /** The files loaded for [LibraryList.query], in [order]. */
    val list: LibraryList = LibraryList.empty(FilesQuery()),
    /** The first page is on its way. */
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    /** The first page of this query has arrived (an empty answer is an answer). */
    val loaded: Boolean = false,
    val chats: List<LibraryChat> = emptyList(),
    val problem: LibraryProblem? = null,
    /** The audio of this server in the app-wide player, as a row shows it. */
    val playing: VoicePlayback? = null,
    /** The file id being fetched to open or share, if any. */
    val opening: String? = null,
    val openRequest: OpenRequest? = null,
    /** Lengths learned on the device (media-library S10), by file id of the server on screen. */
    val durations: Map<String, Long> = emptyMap(),
) {
    val files: List<LibraryFile> get() = list.files

    /** The length of [file] when it is known: the one the server sent, else the one learned from its cached copy. */
    fun durationOf(file: LibraryFile): Long? = file.durationMs ?: durations[file.fileId]

    /** Something the person chose can be removed (the locked chat cannot). */
    val hasFilters: Boolean get() = type != null || origin != null || chat != null || search.isNotBlank()

    val serverAlias: String? get() = servers.firstOrNull { it.id == serverId }?.alias
}

/**
 * The media library of one server, or of one chat when [lockedSession] is set (media-library
 * S5-S7): the filters become a [FilesQuery], pages are accumulated through the server's cursor, and
 * thumbnails, originals and audio come through the media cache and the app-wide player.
 */
class LibraryViewModel(
    serverId: String,
    private val lockedSession: String? = null,
    private val source: LibrarySource,
    servers: Flow<List<ServerView>?>,
    sessions: Flow<List<CachedSession>>,
    private val media: MediaCache,
    private val player: AudioPlayer? = null,
    private val saver: FileSaver? = null,
    /** Called with each server the library is shown on: the session list opens the last one. */
    private val rememberServer: suspend (String) -> Unit = {},
    /** How long a search waits for the next key before asking the server. */
    private val searchDebounceMs: Long = 300,
    /** Learns the length of the cached audio and video (S10); without it only the server's is shown. */
    private val durations: MediaDurations? = null,
    /** Waits until another thumbnail may be asked of a server: each is a request of the ones it takes in a minute. */
    private val thumbnailTurn: suspend (serverId: String) -> Unit = {},
) : ViewModel() {
    private val mutable = MutableStateFlow(
        LibraryState(serverId, lockedSession = lockedSession, list = LibraryList.empty(FilesQuery(sessionId = lockedSession))),
    )
    val state: StateFlow<LibraryState> = mutable.asStateFlow()

    private var views: List<ServerView> = emptyList()
    private var cachedSessions: List<CachedSession> = emptyList()
    private var loadJob: Job? = null
    private var searchJob: Job? = null
    private var playJob: Job? = null

    /** Bumped by every new query: an answer for an older one is dropped. */
    private var generation = 0

    /** The first page is being asked for again: the older ones wait, as theirs come after it. */
    private var refetching = false

    /** [refetch] took the place of a page: nobody near the end asks for it a second time. */
    private var pageCut = false

    /** `server/file` of the photos the server has no thumbnail for: not asked again. */
    private val noThumbnail = ConcurrentHashMap.newKeySet<String>()

    init {
        viewModelScope.launch {
            combine(servers, sessions) { servers, sessions -> servers.orEmpty() to sessions }.collect { (servers, sessions) ->
                views = servers
                cachedSessions = sessions
                refreshDerived()
            }
        }
        // A chat's library is not the server's: it does not change where the session list's icon goes.
        if (lockedSession == null) viewModelScope.launch { rememberServer(serverId) }
        player?.let { audio -> viewModelScope.launch { audio.current.collect(::onPlayback) } }
        viewModelScope.launch { source.events.collect(::onLive) }
        reload()
    }

    // --- live updates (S11) -----------------------------------------------------------------

    private fun onLive(update: LiveUpdate) {
        val event = (update.update as? StreamUpdate.Event)?.event ?: return
        if (update.serverId != mutable.value.serverId) return
        when (event) {
            // The list applies the filters (and the locked chat) itself: a file that does not match is not added.
            is ServerEvent.MessageCreated -> {
                val files = event.message.attachments.filter { it.fileId.isNotBlank() }.map { event.toLibraryFile(it) }
                if (files.isNotEmpty()) mutable.update { state -> state.copy(list = files.fold(state.list) { list, file -> list.insertCreated(file) }) }
            }
            is ServerEvent.SessionDeleted -> mutable.update { it.copy(list = it.list.removeSession(event.sessionId)) }
            is ServerEvent.MessagesTruncated -> {
                val only = mutable.value.list.query.sessionId
                if (only == null || only == event.sessionId) refetch()
            }
            else -> Unit
        }
    }

    /** A file of a message that just arrived: where it was sent comes from the event; who sent it, from the file or the author. */
    private fun ServerEvent.MessageCreated.toLibraryFile(file: Attachment): LibraryFile {
        val author = when (message.role) {
            "user" -> FileOrigin.USER
            "assistant" -> FileOrigin.AGENT
            else -> null
        }
        return LibraryFile(
            fileId = file.fileId,
            name = file.name,
            mime = file.mime,
            size = file.size,
            width = file.width,
            height = file.height,
            durationMs = file.durationMs,
            origin = file.origin ?: author?.attachmentWire,
            sessionId = sessionId,
            messageId = message.id,
            created = message.timestamp ?: OffsetDateTime.now().toString(),
            // The event does not say it: a person's audio in a voice-note message, as the chat reads it.
            voice = author == FileOrigin.USER && file.mime.startsWith("audio/") && MessageBody.parse(message.content).voice,
        )
    }

    /**
     * The first page again, after a rewind erased messages (and their files): what is shown stays
     * until the answer replaces it, and stays if the answer fails. A page that was on its way is
     * asked for after it.
     */
    private fun refetch() {
        loadJob?.cancel()
        pageCut = pageCut || mutable.value.loadingMore
        refetching = true
        val id = ++generation
        val state = mutable.value
        val query = state.list.query
        mutable.update { it.copy(loadingMore = false) }
        loadJob = viewModelScope.launch {
            val result = source.files(state.serverId, query)
            if (id != generation) return@launch
            if (result is ApiResult.Ok) {
                mutable.update { it.copy(list = LibraryList.empty(query).append(result.value), loading = false, loaded = true) }
                result.value.files.forEach { probeDuration(state.serverId, it.fileId, it.kind) }
            }
            refetching = false
            if (pageCut) loadMore()
        }
    }

    private fun refreshDerived() = mutable.update { state ->
        val view = views.firstOrNull { it.server.id == state.serverId }
        val chats = cachedSessions.filter { it.serverId == state.serverId }
            .sortedByDescending { it.session.updatedAt }
            .map { cached ->
                val agent = view?.agents?.firstOrNull { it.id == cached.session.agentId }?.name ?: cached.session.agentId
                LibraryChat(cached.session.id, cached.session.title, cached.session.isInbox, agent)
            }
        state.copy(servers = views.filter { it.server.pairing != null }.map { LibraryServer(it.server.id, it.server.alias) }, chats = chats)
    }

    // --- filters ----------------------------------------------------------------------------

    /** The type chip; null is "Todo". */
    fun setType(kind: FileKind?) = change { it.copy(type = kind) }

    /** The date sort button: newest first and oldest first, in turn (audio-cascade S4). */
    fun toggleOrder() = change {
        it.copy(order = if (it.order == FilesOrder.NEWEST) FilesOrder.OLDEST else FilesOrder.NEWEST)
    }

    /** "Míos" and "Del agente": tapping the one that is on turns it off. */
    fun toggleOrigin(origin: FileOrigin) = change { it.copy(origin = if (it.origin == origin) null else origin) }

    /** The Chat chip; not in a locked library, whose chat is fixed. */
    fun setChat(sessionId: String?) {
        if (lockedSession == null) change { it.copy(chat = sessionId) }
    }

    fun openSearch() = mutable.update { it.copy(searching = true) }

    /** Folding the search away forgets what it asked. */
    fun closeSearch() {
        searchJob?.cancel()
        change { it.copy(searching = false, search = "") }
    }

    /** What is typed shows at once; the server is asked once the typing pauses. */
    fun setSearch(text: String) {
        mutable.update { it.copy(search = text) }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(searchDebounceMs)
            reloadIfQueryChanged()
        }
    }

    /** "Quitar filtros": everything the person chose, never the locked chat. */
    fun clearFilters() {
        searchJob?.cancel()
        change { it.copy(type = null, origin = null, chat = null, search = "") }
    }

    /** The server switch: another server's library with the same type and origin, and no Chat chip. */
    fun selectServer(id: String) {
        val state = mutable.value
        if (lockedSession != null || id == state.serverId || state.servers.none { it.id == id }) return
        searchJob?.cancel()
        mutable.update { it.copy(serverId = id, chat = null, durations = emptyMap()) }
        refreshDerived()
        viewModelScope.launch { rememberServer(id) }
        reload()
    }

    private fun change(edit: (LibraryState) -> LibraryState) {
        mutable.update(edit)
        reloadIfQueryChanged()
    }

    private fun queryOf(state: LibraryState) = FilesQuery(
        sessionId = lockedSession ?: state.chat,
        kind = state.type,
        origin = state.origin,
        q = state.search.trim().ifEmpty { null },
        order = state.order,
    )

    private fun reloadIfQueryChanged() {
        if (queryOf(mutable.value) != mutable.value.list.query) reload()
    }

    // --- paging -----------------------------------------------------------------------------

    private fun reload() {
        loadJob?.cancel()
        val id = ++generation
        val state = mutable.value
        val query = queryOf(state)
        refetching = false
        pageCut = false
        mutable.update { it.copy(list = LibraryList.empty(query), loading = true, loadingMore = false, loaded = false, problem = null) }
        loadJob = viewModelScope.launch { fetch(id, state.serverId, query) }
    }

    /** The next page, when the list is not at its end and nothing is on its way. */
    fun loadMore() {
        pageCut = refetching
        if (refetching) return
        val state = mutable.value
        val cursor = state.list.nextCursor
        if (!state.loaded || state.loading || state.loadingMore || state.list.endReached || cursor == null) return
        mutable.update { it.copy(loadingMore = true, problem = null) }
        val id = generation
        loadJob = viewModelScope.launch { fetch(id, state.serverId, state.list.query.copy(before = cursor)) }
    }

    /** Asks again for what is shown, after a time without hearing from the server. What is there stays meanwhile. */
    fun refresh() = if (mutable.value.loaded) refetch() else reload()

    /** The load-failed notice's action: the first page again, or the page that failed. */
    fun retry() {
        if (mutable.value.loaded) loadMore() else reload()
    }

    fun problemShown() = mutable.update { it.copy(problem = null) }

    private suspend fun fetch(id: Int, serverId: String, query: FilesQuery) {
        val result = source.files(serverId, query)
        if (id != generation) return
        mutable.update { state ->
            when (result) {
                is ApiResult.Ok -> state.copy(
                    list = state.list.append(result.value),
                    loading = false,
                    loadingMore = false,
                    loaded = true,
                )
                else -> state.copy(loading = false, loadingMore = false, problem = LibraryProblem.LoadFailed)
            }
        }
        if (result is ApiResult.Ok) result.value.files.forEach { probeDuration(serverId, it.fileId, it.kind) }
    }

    /** Learns the length of a cached audio or video, once; it shows instead of the size from then on. */
    private fun probeDuration(serverId: String, fileId: String, kind: FileKind) {
        val durations = durations ?: return
        if (kind != FileKind.AUDIO && kind != FileKind.VIDEO) return
        viewModelScope.launch {
            val length = durations.of(MediaKey(serverId, fileId)) ?: return@launch
            mutable.update { if (it.serverId == serverId) it.copy(durations = it.durations + (fileId to length)) else it }
        }
    }

    // --- files ------------------------------------------------------------------------------

    /** A photo's thumbnail as Coil's model: from the media cache, fetched once; null when there is none. */
    fun thumbnail(file: LibraryFile): MediaImage {
        val serverId = mutable.value.serverId
        return MediaImage("thumb/$serverId/${file.fileId}") { thumbnailFile(serverId, file.fileId) }
    }

    private suspend fun thumbnailFile(serverId: String, fileId: String): File? {
        val seen = "$serverId/$fileId"
        if (seen in noThumbnail) return null
        val key = MediaKey(serverId, THUMBNAIL_PREFIX + fileId)
        // Out here, where one that is no longer looked at gives its place up.
        if (media.peek(key) == null) thumbnailTurn(serverId)
        return media.obtain(key, "thumbnail.jpg") { target ->
            when (val result = source.thumbnail(serverId, fileId, target)) {
                is ApiResult.Ok -> (result.value != null).also { if (!it) noThumbnail += seen }
                else -> false
            }
        }
    }

    /** An original as a file on this device: from the media cache, or streamed into it once. */
    suspend fun fileOf(file: Attachment): File? {
        val serverId = mutable.value.serverId
        return media.obtain(MediaKey(serverId, file.fileId), file.name) { target ->
            source.download(serverId, file.fileId, target) is ApiResult.Ok
        }?.also { probeDuration(serverId, file.fileId, FileKind.fromMime(file.mime)) }
    }

    private suspend fun pinnedFileOf(file: Attachment) = mutable.value.serverId.let { serverId ->
        media.obtainPinned(MediaKey(serverId, file.fileId), file.name) { target ->
            source.download(serverId, file.fileId, target) is ApiResult.Ok
        }?.also { probeDuration(serverId, file.fileId, FileKind.fromMime(file.mime)) }
    }

    /** An original as Coil's model, for the full-screen viewer. */
    fun original(file: Attachment): MediaImage = MediaImage("${mutable.value.serverId}/${file.fileId}") { fileOf(file) }

    /** Keeps [file] in the cache while it is on screen or playing; close the pin when it is not. */
    fun pinAttachment(file: Attachment): MediaPin = media.pin(MediaKey(mutable.value.serverId, file.fileId))

    // --- audio ------------------------------------------------------------------------------

    /** The track id the chats use for an audio file, so a chat and the library agree on what plays. */
    private fun trackId(serverId: String, file: LibraryFile) = audioTrackId(serverId, file.sessionId, file.fileId)

    private fun onPlayback(playback: AudioPlayback?) = mutable.update { state ->
        val mine = playback?.takeIf { it.trackId.startsWith("${state.serverId}/") && FILE_MARK in it.trackId }
        when {
            mine != null -> state.copy(
                playing = VoicePlayback("file:" + mine.trackId.substringAfter(FILE_MARK), loading = false, paused = !mine.playing),
            )
            // Still being fetched: the player does not hold it yet.
            state.playing?.loading == true -> state
            else -> state.copy(playing = null)
        }
    }

    /** Plays [file], or pauses it if it is the one playing; one sound at a time, in the app-wide player. */
    fun toggleAudio(file: LibraryFile) {
        val player = player ?: return
        val serverId = mutable.value.serverId
        val id = trackId(serverId, file)
        val current = player.current.value
        if (current?.trackId == id) {
            if (current.playing) player.pause() else player.resume()
            return
        }
        playJob?.cancel()
        mutable.update { it.copy(playing = VoicePlayback("file:${file.fileId}", loading = true)) }
        playJob = viewModelScope.launch {
            val audio = pinnedFileOf(file.toAttachment())
            var started = false
            if (audio != null) {
                val state = mutable.value
                val chat = state.chats.firstOrNull { it.sessionId == file.sessionId }
                try {
                    started = player.play(
                        AudioTrack(
                            id = id,
                            file = audio.file,
                            title = file.name,
                            subtitle = chat?.title ?: chat?.agentName,
                            chat = ChatTarget(serverId, file.sessionId, chat?.title),
                            pin = audio.pin,
                            voice = file.voice,
                            messageId = file.messageId,
                        ),
                        // With the cascade on, the next one is the next newer audio with the filters of the list,
                        // whatever its sort: that only changes what is seen (audio-cascade S3).
                        after = CascadeFrom(
                            serverId,
                            queryOf(state).copy(order = FilesOrder.OLDEST),
                            state.chats.associate { it.sessionId to TrackLabel(it.title, it.title ?: it.agentName) },
                        ),
                    )
                } finally {
                    // Not played: nobody else will close it.
                    if (!started) audio.pin.close()
                }
            }
            if (!started) mutable.update { it.copy(playing = null, problem = LibraryProblem.PlaybackFailed) }
        }
    }

    /** Where the loaded track is, for the player's slider; null when none of this server's is loaded. */
    fun playbackProgress(): AudioProgress? = loadedPlayer()?.progress()

    fun seekPlayback(positionMs: Long) {
        loadedPlayer()?.seekTo(positionMs)
    }

    fun stopPlayback() {
        loadedPlayer()?.stop()
    }

    private fun loadedPlayer(): AudioPlayer? = player?.takeIf { mutable.value.playing != null }

    // --- open, share, save ------------------------------------------------------------------

    /** Opens [file] in the system's default app: fetched into the cache once, then the screen is asked to start it. */
    fun openAttachment(file: Attachment) = handOut(file, share = false)

    fun shareAttachment(file: Attachment) = handOut(file, share = true)

    private fun handOut(file: Attachment, share: Boolean) {
        if (mutable.value.opening != null) return
        mutable.update { it.copy(opening = file.fileId, problem = null) }
        viewModelScope.launch {
            val local = pinnedFileOf(file)
            mutable.update {
                if (local == null) it.copy(opening = null, problem = LibraryProblem.OpenFailed(file.name))
                else it.copy(opening = null, openRequest = OpenRequest(local.file, file.name, file.mime, local.pin, share))
            }
        }
    }

    /** The screen started the other app, or [noApp] could be found to handle the file. */
    fun openHandled(noApp: Boolean) {
        val request = mutable.value.openRequest
        request?.pin?.close()
        mutable.update {
            it.copy(openRequest = null, problem = if (noApp && request != null) LibraryProblem.NoAppToOpen(request.name) else it.problem)
        }
    }

    /** Saves [file] where the person chose ([target], from the system's save dialog). */
    fun saveAttachment(file: Attachment, target: String) {
        val saver = saver ?: return
        viewModelScope.launch {
            val local = fileOf(file)
            val saved = local != null && try {
                saver.write(target, local)
                true
            } catch (_: IOException) {
                false
            }
            mutable.update { it.copy(problem = if (saved) LibraryProblem.FileSaved(file.name) else LibraryProblem.SaveFailed(file.name)) }
        }
    }

    /** The person could not be asked where to save [file]. */
    fun notSaved(file: Attachment) = mutable.update { it.copy(problem = LibraryProblem.SaveFailed(file.name)) }

    override fun onCleared() {
        mutable.value.openRequest?.pin?.close()
    }

    private companion object {
        /** Thumbnails are cached under this prefix of the file id, apart from the original. */
        const val THUMBNAIL_PREFIX = "thumb_"
        const val FILE_MARK = "/file:"
    }
}
