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
        // Some keyrings say nothing of what they hold while they are locked: only an open one tells that there is none.
        lookUp(secret, name) ?: if (open(secret)) lookUp(secret, name) else null
    }

    private fun lookUp(secret: Secret, name: String): ByteArray? {
        val error = PointerByReference()
        val found = GLib.withTable(SERVICE to service, NAME to name) { secret.secret_password_lookupv_sync(schema, it, null, error) }
        check(error)
        if (found == null) {
            // It says the same of one there is not and of one whose keyring the person did not open.
            if (isKept(secret, name)) throw SecretStoreException("The keyring is locked")
            return null
        }
        return try {
            Base64.getDecoder().decode(found.getString(0, "UTF-8"))
        } catch (_: IllegalArgumentException) {
            throw SecretStoreException("The keyring has something else under $name")
        } finally {
            secret.secret_password_free(found)
        }
    }

    override fun create(name: String, secret: ByteArray) = asked { library ->
        open(library)
        if (isKept(library, name)) throw SecretStoreException("The keyring has $name already")
        val text = Base64.getEncoder().encodeToString(secret)
        val error = PointerByReference()
        val collection = default(library)
        val kept = GLib.withTable(SERVICE to service, NAME to name) { attributes ->
            if (collection == null) {
                // There is no keyring yet: this makes it, and there is nothing it could take the place of.
                return@withTable library.secret_password_storev_sync(schema, attributes, DEFAULT, LABEL, text, null, error) != 0
            }
            val value = library.secret_value_new(text, -1, "text/plain")
            val item = library.secret_item_create_sync(collection, schema, attributes, LABEL, value, NEVER_REPLACE, null, error)
            library.secret_value_unref(value)
            GLib.release(collection)
            item?.let(GLib::release)
            item != null
        }
        check(error)
        if (!kept) throw SecretStoreException("The keyring did not keep it")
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
        found?.let(GLib::releaseAll)
        return found != null
    }

    /** Opens the keyring where new ones go, asking the person if it is locked. Whether it had to. */
    private fun open(secret: Secret): Boolean {
        if (!isLocked(secret)) return false
        val collection = default(secret) ?: return false
        try {
            withService(secret) { service, error -> GLib.withList(collection) { secret.secret_service_unlock_sync(service, it, null, null, error) } }
        } finally {
            GLib.release(collection)
        }
        if (isLocked(secret)) throw SecretStoreException("The keyring is locked")
        return true
    }

    private fun isLocked(secret: Secret): Boolean {
        val collection = default(secret) ?: return false
        return (secret.secret_collection_get_locked(collection) != 0).also { GLib.release(collection) }
    }

    /** The keyring where new ones go, as it is now, to be released; null when there is none yet. */
    private fun default(secret: Secret): Pointer? = withService(secret) { service, error -> secret.secret_collection_for_alias_sync(service, DEFAULT, 0, null, error) }

    /** The library says it finds the service by itself, but asked that way it says there is no keyring. */
    private fun <T> withService(secret: Secret, block: (Pointer, PointerByReference) -> T): T {
        val error = PointerByReference()
        val service = secret.secret_service_get_sync(0, null, error)
        check(error)
        if (service == null) throw SecretStoreException("There is no keyring")
        return try {
            block(service, error).also { check(error) }
        } finally {
            GLib.release(service)
        }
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
        fun secret_service_get_sync(flags: Int, cancellable: Pointer?, error: PointerByReference): Pointer?
        fun secret_collection_for_alias_sync(service: Pointer, alias: String, flags: Int, cancellable: Pointer?, error: PointerByReference): Pointer?
        fun secret_collection_get_locked(collection: Pointer): Int
        fun secret_service_unlock_sync(service: Pointer, objects: Pointer, cancellable: Pointer?, unlocked: Pointer?, error: PointerByReference): Int
        fun secret_value_new(secret: String, length: Long, type: String): Pointer
        fun secret_value_unref(value: Pointer)
        fun secret_item_create_sync(
            collection: Pointer, schema: Pointer, attributes: Pointer, label: String, value: Pointer, flags: Int, cancellable: Pointer?, error: PointerByReference,
        ): Pointer?

        companion object {
            val INSTANCE: Secret by lazy { Native.load("libsecret-1.so.0", Secret::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8")) }
        }
    }

    private companion object {
        const val SERVICE = "service"
        const val NAME = "name"
        const val DEFAULT = "default"
        const val LABEL = "Iñaki"

        /** `SECRET_ITEM_CREATE_NONE`: with the same name as another, it goes beside it. */
        const val NEVER_REPLACE = 0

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
