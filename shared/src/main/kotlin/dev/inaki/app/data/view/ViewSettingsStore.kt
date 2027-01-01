package dev.inaki.app.data.view

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.inaki.core.devicetools.AgentKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File

/** How the sessions list draws its rows (list-styles): flat rows with hairlines, or spaced cards. */
enum class ListStyle { AIR, CARDS }

/**
 * How a folder of the sessions list looks (session-folders S7): a tinted card around its
 * sessions, a line above them, or a thread they hang from.
 */
enum class FolderStyle { CARD, HEADER, THREAD }

/** How the sessions screen splits its sessions: one list, one tab per server, or one tab per agent. */
enum class SessionGrouping { NONE, SERVER, AGENT }

/** How the app lays out its screens; device only. */
interface ViewSettingsStore {
    /** How the sessions screen groups its sessions; ungrouped by default. */
    val sessionGrouping: Flow<SessionGrouping>

    suspend fun setSessionGrouping(grouping: SessionGrouping)

    /** Server ids in the order the user dragged the tabs to; servers not in it go last. */
    val serverOrder: Flow<List<String>>

    suspend fun setServerOrder(ids: List<String>)

    /** Agents in the order the user dragged the agent tabs to; agents not in it go last. */
    val agentOrder: Flow<List<AgentKey>>

    suspend fun setAgentOrder(agents: List<AgentKey>)

    /** Session rows show a piece of their last message (chat-list-cards S7); off by default. */
    val lastMessagePreview: Flow<Boolean>

    suspend fun setLastMessagePreview(on: Boolean)

    /** The look of the sessions list (list-styles); cards by default. */
    val listStyle: Flow<ListStyle>

    suspend fun setListStyle(style: ListStyle)

    /** The look of the folders in the sessions list (session-folders S7); a thread by default. */
    val folderStyle: Flow<FolderStyle>

    suspend fun setFolderStyle(style: FolderStyle)

    /** The sessions list leaves out the folders with nothing unread; off by default. */
    val readFoldersHidden: Flow<Boolean>

    suspend fun setReadFoldersHidden(hidden: Boolean)

    /** The server the media library was last used on (media-library S5); null before the first use. */
    val libraryServer: Flow<String?>

    suspend fun setLibraryServer(serverId: String)
}

class DataStoreViewSettingsStore(private val store: DataStore<Preferences>) : ViewSettingsStore {
    // Before the three-way choice there was a "servers in tabs" switch: an install that turned it
    // on keeps its server tabs until the person picks another grouping.
    override val sessionGrouping: Flow<SessionGrouping> = store.data.map { prefs ->
        SessionGrouping.entries.firstOrNull { it.name == prefs[SESSION_GROUPING] }
            ?: if (prefs[SERVERS_IN_TABS] == true) SessionGrouping.SERVER else SessionGrouping.NONE
    }

    override suspend fun setSessionGrouping(grouping: SessionGrouping) {
        store.edit { it[SESSION_GROUPING] = grouping.name }
    }

    override val serverOrder: Flow<List<String>> = store.data.map { prefs ->
        prefs[SERVER_ORDER]?.split(SEPARATOR)?.filter { it.isNotEmpty() }.orEmpty()
    }

    override suspend fun setServerOrder(ids: List<String>) {
        store.edit { it[SERVER_ORDER] = ids.joinToString(SEPARATOR) }
    }

    override val agentOrder: Flow<List<AgentKey>> = store.data.map { prefs ->
        prefs[AGENT_ORDER]?.split(SEPARATOR)?.mapNotNull { entry ->
            val parts = entry.split(FIELD_SEPARATOR)
            if (parts.size == 2 && parts.none { it.isEmpty() }) AgentKey(parts[0], parts[1]) else null
        }.orEmpty()
    }

    override suspend fun setAgentOrder(agents: List<AgentKey>) {
        store.edit { prefs ->
            prefs[AGENT_ORDER] = agents.joinToString(SEPARATOR) { it.serverId + FIELD_SEPARATOR + it.agentId }
        }
    }

    override val lastMessagePreview: Flow<Boolean> = store.data.map { it[LAST_MESSAGE_PREVIEW] ?: false }

    override suspend fun setLastMessagePreview(on: Boolean) {
        store.edit { it[LAST_MESSAGE_PREVIEW] = on }
    }

    override val libraryServer: Flow<String?> = store.data.map { it[LIBRARY_SERVER] }

    override suspend fun setLibraryServer(serverId: String) {
        store.edit { it[LIBRARY_SERVER] = serverId }
    }

    override val listStyle: Flow<ListStyle> = store.data.map { prefs ->
        ListStyle.entries.firstOrNull { it.name == prefs[LIST_STYLE] } ?: ListStyle.CARDS
    }

    override suspend fun setListStyle(style: ListStyle) {
        store.edit { it[LIST_STYLE] = style.name }
    }

    override val folderStyle: Flow<FolderStyle> = store.data.map { prefs ->
        FolderStyle.entries.firstOrNull { it.name == prefs[FOLDER_STYLE] } ?: FolderStyle.THREAD
    }

    override suspend fun setFolderStyle(style: FolderStyle) {
        store.edit { it[FOLDER_STYLE] = style.name }
    }

    override val readFoldersHidden: Flow<Boolean> = store.data.map { it[READ_FOLDERS_HIDDEN] ?: false }

    override suspend fun setReadFoldersHidden(hidden: Boolean) {
        store.edit { it[READ_FOLDERS_HIDDEN] = hidden }
    }

    companion object {
        fun create(scope: CoroutineScope, produceFile: () -> File): ViewSettingsStore =
            DataStoreViewSettingsStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = produceFile))

        /** The old on/off switch, only read to carry its choice over. */
        private val SERVERS_IN_TABS = booleanPreferencesKey("servers_in_tabs")
        private val SESSION_GROUPING = stringPreferencesKey("session_grouping")
        private val SERVER_ORDER = stringPreferencesKey("server_order")
        private val AGENT_ORDER = stringPreferencesKey("agent_order")
        private val LAST_MESSAGE_PREVIEW = booleanPreferencesKey("last_message_preview")
        private val LIST_STYLE = stringPreferencesKey("list_style")
        private val FOLDER_STYLE = stringPreferencesKey("folder_style")
        private val READ_FOLDERS_HIDDEN = booleanPreferencesKey("read_folders_hidden")
        private val LIBRARY_SERVER = stringPreferencesKey("library_server")
        private const val SEPARATOR = "\n"
        private const val FIELD_SEPARATOR = "\t"
    }
}
