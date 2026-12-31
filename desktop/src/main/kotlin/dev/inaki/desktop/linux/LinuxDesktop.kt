package dev.inaki.desktop.linux

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import dev.nucleusframework.core.runtime.NucleusApp
import dev.nucleusframework.launcher.linux.LinuxLauncherEntry

internal val onLinux = System.getProperty("os.name").startsWith("Linux")

/** The app's place in the desktop, whichever it is. */
internal object LinuxDesktop {
    /** The name its launcher has, which tells the desktop whose a notice or a number is. */
    val entry: String get() = NucleusApp.linuxDesktopEntryId ?: NucleusApp.appId

    /** Puts [count] on the launcher, or nothing for none, where the dock shows it: Ubuntu's and KDE's do. */
    fun badge(count: Int) {
        LinuxLauncherEntry.setCount(LinuxLauncherEntry.appUri("$entry.desktop"), count.toLong(), visible = count > 0)
    }

    /**
     * Whether the desktop has a tray to show icons in: GNOME alone does not. Asked each time, as one
     * may be added or taken away.
     */
    fun hasTray(): Boolean = try {
        val bus = Gio.INSTANCE.g_bus_get_sync(SESSION, null, null)
        val answer = bus?.let {
            Gio.INSTANCE.g_dbus_connection_call_sync(
                it, WATCHER, "/StatusNotifierWatcher", "org.freedesktop.DBus.Properties", "Get",
                Gio.INSTANCE.g_variant_new_parsed("('$WATCHER', 'IsStatusNotifierHostRegistered')"),
                null, 0, WAIT_MS, null, null,
            )
        }
        bus?.let(GLib::release)
        answer?.let { answered ->
            // It says (<true>,).
            val inside = Gio.INSTANCE.g_variant_get_child_value(answered, 0)
            val value = Gio.INSTANCE.g_variant_get_variant(inside)
            (Gio.INSTANCE.g_variant_get_boolean(value) != 0).also { listOf(value, inside, answered).forEach(Gio.INSTANCE::g_variant_unref) }
        } == true
    } catch (_: LinkageError) {
        false
    }

    @Suppress("FunctionName")
    private interface Gio : Library {
        fun g_bus_get_sync(type: Int, cancellable: Pointer?, error: Pointer?): Pointer?
        fun g_dbus_connection_call_sync(
            connection: Pointer, name: String, path: String, type: String, method: String, parameters: Pointer?,
            answerType: Pointer?, flags: Int, waitMs: Int, cancellable: Pointer?, error: Pointer?,
        ): Pointer?
        fun g_variant_new_parsed(text: String): Pointer
        fun g_variant_get_child_value(variant: Pointer, index: Long): Pointer
        fun g_variant_get_variant(variant: Pointer): Pointer
        fun g_variant_get_boolean(variant: Pointer): Int
        fun g_variant_unref(variant: Pointer)

        companion object {
            // It brings GLib with it.
            val INSTANCE: Gio by lazy { Native.load("libgio-2.0.so.0", Gio::class.java) }
        }
    }

    private const val WATCHER = "org.kde.StatusNotifierWatcher"

    /** `G_BUS_TYPE_SESSION`. */
    private const val SESSION = 2
    private const val WAIT_MS = 1_000
}
