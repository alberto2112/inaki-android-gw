package dev.inaki.desktop.secrets

/** A keychain in memory; while [refusing], it answers as one the person denied. */
class MemorySecretStore(var refusing: Boolean = false) : SecretStore {
    val secrets = mutableMapOf<String, ByteArray>()

    override fun read(name: String): ByteArray? {
        if (refusing) throw SecretStoreException("denied")
        return secrets[name]
    }

    override fun create(name: String, secret: ByteArray) {
        if (refusing) throw SecretStoreException("denied")
        check(name !in secrets) { "$name is taken" }
        secrets[name] = secret.copyOf()
    }
}
