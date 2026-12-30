package dev.inaki.desktop.agents

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.inaki.app.data.db.AgentAvatar
import dev.inaki.app.data.db.RoomAgentAvatars
import dev.inaki.app.ui.agents.AgentInfo
import dev.inaki.app.ui.agents.AvatarError
import dev.inaki.app.ui.agents.ExportViewModel
import dev.inaki.app.ui.agents.LiveBackupExport
import dev.inaki.app.ui.agents.PhotoChange
import dev.inaki.app.ui.agents.agentInfo
import dev.inaki.app.ui.agents.isOperator
import dev.inaki.app.ui.servers.ServerHub
import dev.inaki.app.ui.servers.ServerView
import dev.inaki.core.devicetools.AgentKey
import dev.inaki.core.servers.AgentAvatarStore
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.ServerRepository
import dev.inaki.core.servers.SessionDirectory
import dev.inaki.desktop.Unfinished
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The agents of the servers: how they look, and what can be done with each. */
class Agents internal constructor(
    private val servers: ServerRepository,
    private val manager: ServerManager,
    private val hub: ServerHub,
    private val sessions: SessionDirectory,
    private val colors: RoomAgentAvatars,
    private val photos: AgentAvatarStore,
    private val unfinished: Unfinished,
) {
    private val drawn = Avatars.Drawn()
    internal val avatars: Flow<Avatars> = combine(colors.observe(), photos.files) { colors, photos -> Avatars(colors, photos, drawn) }

    /** Whoever asks for it clears it. */
    internal fun open(key: AgentKey) = AgentViewModel(
        key,
        hub.servers.filterNotNull(),
        saveColor = { color -> unfinished.run { colors.put(AgentAvatar(key, color)) } },
        changePhoto = { jpeg -> unfinished.run { AvatarError.of(manager.changeAgentAvatar(key.serverId, key.agentId, jpeg)) } },
    )

    /** Whoever asks for it clears it. */
    internal fun export(key: AgentKey) = ExportViewModel(
        key.agentId,
        hub.servers.map { all -> all?.firstOrNull { it.server.id == key.serverId }?.agents.orEmpty() },
        LiveBackupExport(key.serverId, key.agentId, servers, manager, sessions)::send,
    )
}

internal data class AgentState(
    /** Null when the server no longer lists it. */
    val info: AgentInfo?,
    /** Only operators change the photo, which is the server's, and make copies. */
    val operator: Boolean,
)

/** One agent of one server. */
internal class AgentViewModel(
    val key: AgentKey,
    servers: Flow<List<ServerView>>,
    private val saveColor: suspend (Int) -> Unit,
    changePhoto: suspend (ByteArray?) -> AvatarError?,
) : ViewModel() {
    /** Null until it is known. */
    val state: StateFlow<AgentState?> = servers.map { AgentState(it.agentInfo(key), it.isOperator(key.serverId)) }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val photo = PhotoChange(viewModelScope, isOperator = { state.value?.operator == true }, changePhoto)

    fun setColor(color: Int) {
        viewModelScope.launch { saveColor(color) }
    }
}
