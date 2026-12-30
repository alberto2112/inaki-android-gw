package dev.inaki.desktop.sessions

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** How wide the person left the list of sessions, kept in [store] for the next time the app opens. */
@Stable
class ListWidth internal constructor(private val store: DataStore<Preferences>, private val scope: CoroutineScope) {
    private var asked by mutableStateOf<Dp?>(null)

    init {
        // One that cannot be read or written is not worth telling: the list has its usual width.
        tolerant { store.data.first()[KEY]?.takeIf(Float::isFinite)?.let { if (asked == null) asked = it.dp } }
    }

    /** What it takes of [room], leaving enough for the conversation as far as there is. */
    fun within(room: Dp): Dp = (asked ?: USUAL).coerceIn(LEAST, (room - CONVERSATION_LEAST).coerceAtLeast(LEAST))

    fun drag(by: Dp, room: Dp) {
        asked = within(room) + by
    }

    /** Once it is let go, in a window with that [room]. */
    fun keep(room: Dp) {
        val left = within(room)
        asked = left
        tolerant { store.edit { it[KEY] = left.value } }
    }

    private fun tolerant(what: suspend () -> Unit) {
        scope.launch {
            try {
                what()
            } catch (_: IOException) {
            }
        }
    }

    private companion object {
        val KEY = floatPreferencesKey("desktop_list_width")
        val USUAL = 340.dp
        val LEAST = 300.dp
        val CONVERSATION_LEAST = 520.dp
    }
}
