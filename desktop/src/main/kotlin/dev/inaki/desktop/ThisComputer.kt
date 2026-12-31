package dev.inaki.desktop

import dev.inaki.desktop.secrets.LinuxKeyring
import dev.inaki.desktop.secrets.MacKeychain
import dev.inaki.desktop.secrets.SecretStore
import dev.inaki.desktop.secrets.SecretStoreException
import java.io.File
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * What the app takes from the computer it runs on. A development run (`:desktop:run`) keeps its data
 * and its key apart from the installed app's: it has another signature, and the Keychain would ask.
 */
class ThisComputer(private val development: Boolean) {
    private val os = System.getProperty("os.name")
    private val isMac = os.startsWith("Mac")
    private val isWindows = os.startsWith("Windows")
    private val home = File(System.getProperty("user.home"))

    val dataDirectory: File
        get() = dataDirectory(os, home, System::getenv).apart()

    val cacheDirectory: File
        get() = cacheDirectory(os, home, System::getenv).apart()

    private fun File.apart() = if (development) resolveSibling("$name-dev") else this

    val secrets: SecretStore
        get() {
            val service = if (development) "$APP_ID.dev" else APP_ID
            return if (isMac) MacKeychain(service) else if (isWindows) NoSecretStore else LinuxKeyring(service)
        }

    /** How the servers list this computer. Slow: it may run a command or ask the network. */
    fun name(): String {
        val asks = when {
            isMac -> arrayOf("scutil", "--get", "ComputerName")
            isWindows -> null
            // The one the person wrote; without it, the one of the network says it.
            else -> arrayOf("hostnamectl", "--pretty")
        }
        val given = asks?.let { runCatching { output(*it) }.getOrNull() }
        return given?.takeIf { it.isNotBlank() }
            ?: runCatching { InetAddress.getLocalHost().hostName.substringBefore('.') }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: "Desktop"
    }

    private fun output(vararg command: String): String? {
        val process = ProcessBuilder(*command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        if (!process.waitFor(2, TimeUnit.SECONDS)) {
            process.destroy()
            return null
        }
        return process.inputStream.bufferedReader().readText().trim()
    }

    /** Windows is not supported yet: without a safe place for the key, nothing is stored. */
    private object NoSecretStore : SecretStore {
        override fun read(name: String) = throw SecretStoreException("No secret store for this system yet")
        override fun create(name: String, secret: ByteArray) = throw SecretStoreException("No secret store for this system yet")
    }

    private companion object {
        const val APP_ID = "es.albertohernandez.inaki.desktop"
    }
}
