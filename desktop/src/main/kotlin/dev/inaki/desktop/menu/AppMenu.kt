package dev.inaki.desktop.menu

import dev.inaki.desktop.MainWindow
import dev.inaki.desktop.resources.*
import dev.inaki.desktop.sessions.key
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString

/**
 * A key with Command, and whatever else has to be pressed with them. The menu takes them before the
 * screen, also for a line that cannot be used now: the ones for writing are not to be here.
 */
internal data class Keys(val key: String, val shift: Boolean = false, val option: Boolean = false, val control: Boolean = false) {
    companion object {
        const val UP = "\uF700"
        const val DOWN = "\uF701"
        const val LEFT = "\uF702"
        const val RIGHT = "\uF703"
    }
}

/** Orders of [Line.System] that a window does by itself where there is no macOS to give them. */
internal const val CLOSE = "performClose:"
internal const val FULL_SCREEN = "toggleFullScreen:"

/** A line of a menu. */
internal sealed interface Line {
    /** Something the app does. Its name and whether it [can] be done are asked each time the menu needs them. */
    class Does(val name: () -> String, val keys: Keys?, val can: () -> Boolean, val go: () -> Unit) : Line

    /** An [order] macOS gives to whatever is in use, the window or the app itself, which say whether they take it. */
    class System(val name: String, val keys: Keys?, val order: String) : Line

    data object Apart : Line
}

internal class Menu(val name: String, val lines: List<Line>)

/** What goes in the menu bar beside what the window library puts there: the app's own menu and Edit. */
internal class AppMenu(
    val about: Line.System,
    val settings: Line.Does,
    val hideOthers: Line.System,
    /** Before Edit. */
    val file: Menu,
    /** After Edit. */
    val rest: List<Menu>,
    /** macOS adds to it the windows there are and what can be done with them. */
    val window: Menu,
)

/** The menu in the person's language. What it does to [window]'s screen brings it back if it was closed. */
internal suspend fun appMenu(window: MainWindow): AppMenu {
    val names = names(
        Res.string.menu_about, Res.string.settings_title, Res.string.menu_hide_others, Res.string.menu_file, Res.string.menu_close, Res.string.menu_view,
        Res.string.menu_sessions, Res.string.menu_full_screen, Res.string.menu_session, Res.string.menu_previous, Res.string.menu_next,
        Res.string.menu_playback, Res.string.menu_window, Res.string.menu_minimize, Res.string.menu_zoom, Res.string.menu_show, Res.string.menu_front,
        Res.string.new_session, Res.string.new_ephemeral, Res.string.instructions_title, Res.string.menu_close_ephemeral, Res.string.servers_title, Res.string.sessions_search, Res.string.session_rename,
        Res.string.session_mark_read, Res.string.session_mark_unread, Res.string.folder_move, Res.string.chat_delete,
        Res.string.audio_play, Res.string.audio_pause, Res.string.audio_stop, Res.string.audio_back, Res.string.audio_forward,
        Res.string.audio_previous, Res.string.audio_next, Res.string.library_title, Res.string.library_chat_title, Res.string.library_search,
    )
    fun name(of: StringResource) = names.getValue(of)

    /** On the screen of the app, which the person has to see. */
    fun does(name: () -> String, keys: Keys? = null, can: AppCommands.() -> Boolean, go: AppCommands.() -> Unit) = Line.Does(
        name, keys,
        can = { window.commands?.can() == true },
        go = {
            window.commands?.let {
                window.show()
                it.go()
            }
        },
    )

    fun does(name: StringResource, keys: Keys? = null, asks: Boolean = false, can: AppCommands.() -> Boolean, go: AppCommands.() -> Unit) =
        does({ if (asks) "${name(name)}…" else name(name) }, keys, can, go)

    /** With what sounds, which goes on without a window. */
    fun plays(name: () -> String, keys: Keys? = null, can: AppCommands.() -> Boolean = { hasSound }, go: AppCommands.() -> Unit) =
        Line.Does(name, keys, can = { window.commands?.can() == true }, go = { window.commands?.go() })

    return AppMenu(
        about = Line.System(name(Res.string.menu_about), null, "orderFrontStandardAboutPanel:"),
        settings = does(Res.string.settings_title, Keys(","), asks = true, can = { mayShowSettings }, go = { onSettings() }),
        hideOthers = Line.System(name(Res.string.menu_hide_others), Keys("h", option = true), "hideOtherApplications:"),
        file = Menu(
            name(Res.string.menu_file),
            listOf(
                does(Res.string.new_session, Keys("n"), can = { sessions.canCreate }, go = { sessions.create() }),
                does(Res.string.new_ephemeral, Keys("n", shift = true), can = { sessions.canCreate }, go = { sessions.create(ephemeral = true) }),
                Line.Apart,
                Line.System(name(Res.string.menu_close), Keys("w"), CLOSE),
            ),
        ),
        rest = listOf(
            Menu(
                name(Res.string.menu_view),
                listOf(
                    does(Res.string.menu_sessions, Keys("1"), can = { sessions.canShow }, go = { sessions.show() }),
                    does(Res.string.servers_title, Keys("2"), can = { mayShowServers }, go = { onServers() }),
                    does(Res.string.library_title, Keys("3"), can = { library.canOpen }, go = { library.open() }),
                    Line.Apart,
                    does(
                        { name(if (window.commands?.library?.isOnScreen == true) Res.string.library_search else Res.string.sessions_search) },
                        Keys("f"),
                        can = { sessions.canShow },
                        go = { search() },
                    ),
                    Line.Apart,
                    Line.System(name(Res.string.menu_full_screen), Keys("f", control = true), FULL_SCREEN),
                ),
            ),
            Menu(
                name(Res.string.menu_session),
                listOf(
                    does(Res.string.menu_previous, Keys(Keys.UP, option = true), can = { sessions.canStep(-1) }, go = { sessions.step(-1) }),
                    does(Res.string.menu_next, Keys(Keys.DOWN, option = true), can = { sessions.canStep(1) }, go = { sessions.step(1) }),
                    Line.Apart,
                    does(
                        { name(if (window.commands?.sessions?.open?.shownUnread == true) Res.string.session_mark_read else Res.string.session_mark_unread) },
                        Keys("u", shift = true),
                        can = { sessions.open?.sending == false },
                        go = { sessions.open?.let(sessions::toggleUnread) },
                    ),
                    does(Res.string.session_rename, Keys("r", shift = true), asks = true, can = { sessions.named != null }, go = { sessions.named?.let(sessions::rename) }),
                    does(Res.string.folder_move, Keys("m", shift = true), asks = true, can = { sessions.movable != null }, go = { sessions.movable?.let(sessions::move) }),
                    does(Res.string.library_chat_title, can = { sessions.open != null }, go = { sessions.open?.let { library.openOf(it.key) } }),
                    does(Res.string.instructions_title, can = { sessions.open != null }, go = { sessions.open?.let { onInstructions(it.key) } }),
                    Line.Apart,
                    // Without keys: Command and Backspace erase a line of what is being written.
                    does(
                        { "${name(if (window.commands?.sessions?.ephemeral != null) Res.string.menu_close_ephemeral else Res.string.chat_delete)}…" },
                        can = { sessions.canDelete },
                        go = { sessions.delete() },
                    ),
                ),
            ),
            Menu(
                name(Res.string.menu_playback),
                listOf(
                    plays({ name(if (window.commands?.isPlaying == true) Res.string.audio_pause else Res.string.audio_play) }, Keys("p", option = true)) { playOrPause() },
                    plays({ name(Res.string.audio_stop) }) { stop() },
                    Line.Apart,
                    plays({ name(Res.string.audio_back) }, Keys(Keys.LEFT, option = true)) { back() },
                    plays({ name(Res.string.audio_forward) }, Keys(Keys.RIGHT, option = true)) { forward() },
                    Line.Apart,
                    plays({ name(Res.string.audio_previous) }, can = { hasPrevious }) { previous() },
                    plays({ name(Res.string.audio_next) }, can = { hasNext }) { next() },
                ),
            ),
        ),
        window = Menu(
            name(Res.string.menu_window),
            listOf(
                Line.System(name(Res.string.menu_minimize), Keys("m"), "performMiniaturize:"),
                Line.System(name(Res.string.menu_zoom), null, "performZoom:"),
                Line.Apart,
                // The one way back with the keyboard once it is closed.
                Line.Does({ name(Res.string.menu_show) }, Keys("0"), can = { true }, go = { window.show() }),
                Line.System(name(Res.string.menu_front), null, "arrangeInFront:"),
            ),
        ),
    )
}

private suspend fun names(vararg of: StringResource): Map<StringResource, String> = of.associateWith { getString(it) }
