package dev.inaki.desktop.secrets

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.platform.mac.CoreFoundation
import com.sun.jna.platform.mac.CoreFoundation.CFDataRef
import com.sun.jna.platform.mac.CoreFoundation.CFIndex
import com.sun.jna.platform.mac.CoreFoundation.CFMutableDictionaryRef
import com.sun.jna.platform.mac.CoreFoundation.CFStringRef
import com.sun.jna.platform.mac.CoreFoundation.CFTypeRef
import com.sun.jna.ptr.PointerByReference

/**
 * [SecretStore] on the login keychain, as generic passwords of [service]. macOS lets only the app
 * that made an item read it without asking; it tells the app by its signature.
 */
class MacKeychain(private val service: String) : SecretStore {
    override fun read(name: String): ByteArray? {
        val found = PointerByReference()
        val status = withQuery(name, "kSecReturnData" to CoreFoundation.CFBooleanRef(global(CORE_FOUNDATION, "kCFBooleanTrue"))) {
            Security.INSTANCE.SecItemCopyMatching(it, found)
        }
        if (status == NOT_FOUND) return null
        check(status)
        val data = CFDataRef(found.value)
        try {
            return data.bytePtr.getByteArray(0, data.length)
        } finally {
            data.release()
        }
    }

    override fun create(name: String, secret: ByteArray) {
        val data = CoreFoundation.INSTANCE.CFDataCreate(null, memoryOf(secret), CFIndex(secret.size.toLong()))
        try {
            check(withQuery(name, "kSecValueData" to data) { Security.INSTANCE.SecItemAdd(it, null) })
        } finally {
            data.release()
        }
    }

    fun delete(name: String) {
        val status = withQuery(name) { Security.INSTANCE.SecItemDelete(it) }
        if (status != NOT_FOUND) check(status)
    }

    /** Runs [block] with the dictionary that names the item [name], plus [extra]. */
    private fun withQuery(name: String, vararg extra: Pair<String, CFTypeRef>, block: (CFMutableDictionaryRef) -> Int): Int {
        val service = CFStringRef.createCFString(service)
        val account = CFStringRef.createCFString(name)
        // Null callbacks: the dictionary keeps no reference, and everything in it outlives it.
        val query = CoreFoundation.INSTANCE.CFDictionaryCreateMutable(null, CFIndex(0), null, null)
        try {
            query.setValue(key("kSecClass"), key("kSecClassGenericPassword"))
            query.setValue(key("kSecAttrService"), service)
            query.setValue(key("kSecAttrAccount"), account)
            extra.forEach { (key, value) -> query.setValue(key(key), value) }
            return block(query)
        } finally {
            query.release()
            account.release()
            service.release()
        }
    }

    private fun key(name: String) = CFTypeRef(global(SECURITY, name))

    private fun global(library: NativeLibrary, name: String): Pointer = library.getGlobalVariableAddress(name).getPointer(0)

    private fun memoryOf(bytes: ByteArray) = com.sun.jna.Memory(bytes.size.toLong()).apply { write(0, bytes, 0, bytes.size) }

    private fun check(status: Int) {
        if (status != 0) throw SecretStoreException("The Keychain answered $status")
    }

    @Suppress("FunctionName")
    private interface Security : Library {
        fun SecItemCopyMatching(query: CFTypeRef, result: PointerByReference): Int
        fun SecItemAdd(attributes: CFTypeRef, result: PointerByReference?): Int
        fun SecItemDelete(query: CFTypeRef): Int

        companion object {
            val INSTANCE: Security = Native.load("Security", Security::class.java)
        }
    }

    private companion object {
        const val NOT_FOUND = -25300
        val SECURITY: NativeLibrary = NativeLibrary.getInstance("Security")
        val CORE_FOUNDATION: NativeLibrary = NativeLibrary.getInstance("CoreFoundation")
    }
}
