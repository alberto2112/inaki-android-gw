package dev.inaki.app.data.view

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File

/** How the sessions list draws its rows (list-styles): flat rows with hairlines, or spaced cards. */
enum class ListStyle { AIR, CARDS }

/** How the app lays out its screens; device only. */
interface ViewSettingsStore {
    /** The sessions screen shows one tab per server (server-tabs S1); off by default. */
    val serversInTabs: Flow<Boolean>

    suspend fun setServersInTabs(on: Boolean)

    /** Server ids in the order the user dragged the tabs to; servers not in it go last. */
    val serverOrder: Flow<List<String>>

    suspend fun setServerOrder(ids: List<String>)

    /** Session rows show a piece of their last message (chat-list-cards S7); off by default. */
    val lastMessagePreview: Flow<Boolean>

    suspend fun setLastMessagePreview(on: Boolean)

    /** The look of the sessions list (list-styles); cards by default. */
    val listStyle: Flow<ListStyle>

    suspend fun setListStyle(style: ListStyle)

    /** The server the media library was last used on (media-library S5); null before the first use. */
    val libraryServer: Flow<String?>

    suspend fun setLibraryServer(serverId: String)
}

class DataStoreViewSettingsStore(private val store: DataStore<Preferences>) : ViewSettingsStore {
    override val serversInTabs: Flow<Boolean> = store.data.map { it[SERVERS_IN_TABS] ?: false }

    override suspend fun setServersInTabs(on: Boolean) {
        store.edit { it[SERVERS_IN_TABS] = on }
    }

    override val serverOrder: Flow<List<String>> = store.data.map { prefs ->
        prefs[SERVER_ORDER]?.split(SEPARATOR)?.filter { it.isNotEmpty() }.orEmpty()
    }

    override suspend fun setServerOrder(ids: List<String>) {
        store.edit { it[SERVER_ORDER] = ids.joinToString(SEPARATOR) }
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

    companion object {
        fun create(scope: CoroutineScope, produceFile: () -> File): ViewSettingsStore =
            DataStoreViewSettingsStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = produceFile))

        private val SERVERS_IN_TABS = booleanPreferencesKey("servers_in_tabs")
        private val SERVER_ORDER = stringPreferencesKey("server_order")
        private val LAST_MESSAGE_PREVIEW = booleanPreferencesKey("last_message_preview")
        private val LIST_STYLE = stringPreferencesKey("list_style")
        private val LIBRARY_SERVER = stringPreferencesKey("library_server")
        private const val SEPARATOR = "\n"
    }
}
