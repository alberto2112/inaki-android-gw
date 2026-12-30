package dev.inaki.desktop.library

import dev.inaki.app.data.media.MediaCache
import dev.inaki.app.data.view.ViewSettingsStore
import dev.inaki.app.playback.AudioPlayer
import dev.inaki.app.ui.library.LibraryViewModel
import dev.inaki.app.ui.library.LiveLibrarySource
import dev.inaki.app.ui.servers.ServerHub
import dev.inaki.core.api.Attachment
import dev.inaki.core.artifacts.ArtifactResult
import dev.inaki.core.artifacts.ArtifactStore
import dev.inaki.core.events.StreamUpdate
import dev.inaki.core.servers.LiveUpdate
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.ServerRepository
import dev.inaki.core.servers.SessionDirectory
import dev.inaki.desktop.files.DesktopFileSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** Makes the libraries of the servers and of their sessions. */
class Libraries internal constructor(
    private val servers: ServerRepository,
    private val manager: ServerManager,
    private val updates: Flow<LiveUpdate>,
    private val hub: ServerHub,
    private val sessions: SessionDirectory,
    private val media: MediaCache,
    private val player: AudioPlayer,
    private val artifacts: ArtifactStore,
    private val settings: ViewSettingsStore,
) {
    private val pace = Pace()

    /** The server whose library was opened last. */
    val lastServer: Flow<String?> get() = settings.libraryServer

    /** Whoever asks for it clears it. */
    internal fun open(shelf: Shelf) = LibraryViewModel(
        shelf.server,
        shelf.session,
        LiveLibrarySource(servers, manager, updates),
        hub.servers,
        sessions.observe(),
        media,
        player,
        DesktopFileSaver(),
        rememberServer = settings::setLibraryServer,
        thumbnailTurn = pace::turn,
    )

    /** What came to a server while it was not heard is asked for once it is heard again. */
    internal suspend fun follow(library: LibraryViewModel) = updates.collect {
        if (it.update == StreamUpdate.Connected && it.serverId == library.state.value.serverId) library.refresh()
    }

    /** The artifact [file] unpacked to show; null when it cannot be fetched now. */
    internal suspend fun unpack(server: String, file: Attachment, library: LibraryViewModel): ArtifactResult? {
        val zip = library.fileOf(file) ?: return null
        return withContext(Dispatchers.IO) { artifacts.open("$server/${file.fileId}", zip) }
    }
}
