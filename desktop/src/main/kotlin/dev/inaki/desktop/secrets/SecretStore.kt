package dev.inaki.desktop.secrets

import java.security.GeneralSecurityException

/** The system's own place for small secrets. Both functions throw [SecretStoreException] when it refuses. */
interface SecretStore {
    /** The secret kept under [name], or null if there is none. */
    fun read(name: String): ByteArray?

    /** Keeps [secret] under [name], which must be free: one already there is never replaced. */
    fun create(name: String, secret: ByteArray)
}

/** The system did not give, or did not keep, a secret: locked, denied by the person, or unavailable. */
class SecretStoreException(message: String) : GeneralSecurityException(message)
