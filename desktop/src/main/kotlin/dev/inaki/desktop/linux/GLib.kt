package dev.inaki.desktop.linux

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import java.lang.ref.Reference

/** What every GNOME library speaks. By the name of the file: without the packages to develop there is no other. */
@Suppress("FunctionName")
internal interface GLib : Library {
    fun g_hash_table_new(hash: Pointer, equal: Pointer): Pointer
    fun g_hash_table_insert(table: Pointer, key: Pointer, value: Pointer)
    fun g_hash_table_unref(table: Pointer)
    fun g_list_append(list: Pointer?, what: Pointer): Pointer
    fun g_list_free(list: Pointer)
    fun g_list_free_full(list: Pointer, free: Pointer)
    fun g_error_free(error: Pointer)

    companion object {
        private const val FILE = "libglib-2.0.so.0"
        private val unref by lazy { NativeLibrary.getInstance("libgobject-2.0.so.0").getFunction("g_object_unref") }
        private val INSTANCE: GLib by lazy { Native.load(FILE, GLib::class.java) }

        /** Runs [block] with a table of these texts, which lives as long as it does. */
        fun <T> withTable(vararg pairs: Pair<String, String>, block: (Pointer) -> T): T {
            val texts = pairs.map { (key, value) -> text(key) to text(value) }
            val library = NativeLibrary.getInstance(FILE)
            val table = INSTANCE.g_hash_table_new(library.getFunction("g_str_hash"), library.getFunction("g_str_equal"))
            try {
                texts.forEach { (key, value) -> INSTANCE.g_hash_table_insert(table, key, value) }
                return block(table)
            } finally {
                INSTANCE.g_hash_table_unref(table)
                // The table only points at them: they cannot be let go of before it.
                Reference.reachabilityFence(texts)
            }
        }

        /** What went wrong, if something did, let go of. */
        fun failure(error: PointerByReference): String? {
            val told = error.value ?: return null
            // A GError: its domain, its code and its message.
            val message = told.getPointer(MESSAGE)?.getString(0, "UTF-8")
            INSTANCE.g_error_free(told)
            return message ?: "It does not say why"
        }

        /** Runs [block] with a list of only [what]. */
        fun <T> withList(what: Pointer, block: (Pointer) -> T): T {
            val list = INSTANCE.g_list_append(null, what)
            return try {
                block(list)
            } finally {
                INSTANCE.g_list_free(list)
            }
        }

        /** Lets go of an object. */
        fun release(what: Pointer) = unref.invokeVoid(arrayOf(what))

        /** Lets go of a list and of the objects in it. */
        fun releaseAll(list: Pointer) = INSTANCE.g_list_free_full(list, unref)

        fun text(of: String): Memory {
            val bytes = of.toByteArray()
            return Memory(bytes.size + 1L).apply {
                write(0, bytes, 0, bytes.size)
                setByte(bytes.size.toLong(), 0)
            }
        }

        private const val MESSAGE = 8L
    }
}
