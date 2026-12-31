package dev.inaki.desktop.secrets

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import dev.inaki.desktop.linux.GLib
import java.util.Base64

/**
 * [SecretStore] on the keyring of the desktop (GNOME's, KWallet, KeePassXC…), as items of [service].
 * It opens with the session; a locked one asks for its password, and any app of the person can read
 * it once open: Linux does not tell apps apart as macOS does.
 */
class LinuxKeyring(private val service: String) : SecretStore {
    override fun read(name: String): ByteArray? = asked { secret ->
        val error = PointerByReference()
        val found = GLib.withTable(SERVICE to service, NAME to name) { secret.secret_password_lookupv_sync(schema, it, null, error) }
        check(error)
        if (found == null) {
            // It says the same of one there is not and of one whose keyring the person did not open.
            if (isKept(secret, name)) throw SecretStoreException("The keyring is locked")
            return@asked null
        }
        try {
            Base64.getDecoder().decode(found.getString(0, "UTF-8"))
        } catch (_: IllegalArgumentException) {
            throw SecretStoreException("The keyring has something else under $name")
        } finally {
            secret.secret_password_free(found)
        }
    }

    override fun create(name: String, secret: ByteArray) = asked { library ->
        // Kept as it is, it would take the place of the one there is.
        if (isKept(library, name)) throw SecretStoreException("The keyring has $name already")
        val error = PointerByReference()
        val kept = GLib.withTable(SERVICE to service, NAME to name) {
            library.secret_password_storev_sync(schema, it, DEFAULT, "Iñaki", Base64.getEncoder().encodeToString(secret), null, error)
        }
        check(error)
        if (kept == 0) throw SecretStoreException("The keyring did not keep it")
    }

    fun delete(name: String) = asked { secret ->
        val error = PointerByReference()
        GLib.withTable(SERVICE to service, NAME to name) { secret.secret_password_clearv_sync(schema, it, null, error) }
        check(error)
    }

    /** Whether there is one, in a locked keyring too, asking the person nothing. */
    private fun isKept(secret: Secret, name: String): Boolean {
        val error = PointerByReference()
        val found = GLib.withTable(SERVICE to service, NAME to name) { secret.secret_password_searchv_sync(schema, it, SEARCH_ALL, null, error) }
        check(error)
        found?.let(GLib::free)
        return found != null
    }

    private fun check(error: PointerByReference) {
        GLib.failure(error)?.let { throw SecretStoreException("The keyring answered: $it") }
    }

    /** Runs [block] with the library, which not every Linux has. */
    private fun <T> asked(block: (Secret) -> T): T = try {
        block(Secret.INSTANCE)
    } catch (missing: LinkageError) {
        throw SecretStoreException("libsecret is not installed: ${missing.message}")
    }

    @Suppress("FunctionName")
    private interface Secret : Library {
        fun secret_password_lookupv_sync(schema: Pointer, attributes: Pointer, cancellable: Pointer?, error: PointerByReference): Pointer?
        fun secret_password_searchv_sync(schema: Pointer, attributes: Pointer, flags: Int, cancellable: Pointer?, error: PointerByReference): Pointer?
        fun secret_password_storev_sync(
            schema: Pointer, attributes: Pointer, collection: String, label: String, password: String, cancellable: Pointer?, error: PointerByReference,
        ): Int
        fun secret_password_clearv_sync(schema: Pointer, attributes: Pointer, cancellable: Pointer?, error: PointerByReference): Int
        fun secret_password_free(password: Pointer)

        companion object {
            val INSTANCE: Secret by lazy { Native.load("libsecret-1.so.0", Secret::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8")) }
        }
    }

    private companion object {
        const val SERVICE = "service"
        const val NAME = "name"
        const val DEFAULT = "default"

        /** `SECRET_SEARCH_ALL`: without it, one is enough; none of its flags opens anything. */
        const val SEARCH_ALL = 1 shl 1

        /** The texts of [schema], which has to find them where it left them. */
        private val names = listOf("es.albertohernandez.inaki.desktop", SERVICE, NAME).map(GLib::text)

        /**
         * A `SecretSchema`: its name, its flags, and up to 32 attributes with their type, a text for
         * all of them; the rest is zero, with room for what the library keeps for itself.
         */
        val schema: Memory = Memory(1024).apply {
            clear()
            setPointer(0, names[0])
            setPointer(16, names[1])
            setPointer(32, names[2])
        }
    }
}
