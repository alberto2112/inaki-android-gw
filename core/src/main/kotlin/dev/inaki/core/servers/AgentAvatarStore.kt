package dev.inaki.core.servers

import dev.inaki.core.api.HttpErrors
import dev.inaki.core.devicetools.AgentKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Device copy of each agent's avatar, one file per (server, agent): `<root>/<serverId>/<agentId>-<version>.webp`.
 * The version lives in the file name, so there is no second record to drift from the file and
 * nothing to persist elsewhere: a restart re-reads the directory. A new version is a new path, which
 * also makes anything keyed by the file refresh itself.
 *
 * Meant for a directory that is not trimmed with the cache (the app's files dir): an avatar is small
 * and showing the agent without a network matters more than the few KB.
 */
class AgentAvatarStore(private val root: File) {
    private val state = MutableStateFlow(scan())

    /** The avatar file of every agent that has one; observe it to repaint when one changes. */
    val files: StateFlow<Map<AgentKey, File>> = state.asStateFlow()

    fun file(key: AgentKey): File? = state.value[key]

    /** The version of the kept file, or null when there is none. */
    fun version(key: AgentKey): String? = file(key)?.let { parse(it)?.second }

    /** Where a download goes before [keep] gives it its versioned name. */
    fun scratch(key: AgentKey): File = dirOf(key.serverId).apply { mkdirs() }.resolve("${key.agentId}.dl")

    /** Moves the downloaded [scratch] file into place as [version], replacing older versions. */
    @Synchronized
    fun keep(key: AgentKey, version: String, scratch: File): File {
        val target = dirOf(key.serverId).resolve("${key.agentId}-$version.webp")
        stale(key).filter { it != target }.forEach { it.delete() }
        if (!scratch.renameTo(target)) {
            target.delete()
            check(scratch.renameTo(target)) { "Cannot keep the avatar of ${key.agentId}." }
        }
        state.value = state.value + (key to target)
        return target
    }

    @Synchronized
    fun delete(key: AgentKey) {
        stale(key).forEach { it.delete() }
        scratch(key).delete()
        state.value = state.value - key
    }

    /** Drops the avatars of [serverId] whose agent is not in [agentIds] any more. */
    @Synchronized
    fun retain(serverId: String, agentIds: Set<String>) {
        state.value.keys.filter { it.serverId == serverId && it.agentId !in agentIds }.forEach { delete(it) }
    }

    /** Forgets every avatar of a removed server. */
    @Synchronized
    fun deleteServer(serverId: String) {
        dirOf(serverId).deleteRecursively()
        state.value = state.value.filterKeys { it.serverId != serverId }
    }

    private fun dirOf(serverId: String) = File(root, serverId)

    private fun stale(key: AgentKey): List<File> =
        dirOf(key.serverId).listFiles { f -> parse(f)?.first == key.agentId }?.toList().orEmpty()

    private fun scan(): Map<AgentKey, File> {
        val found = HashMap<AgentKey, File>()
        root.listFiles { f -> f.isDirectory }?.forEach { dir ->
            dir.listFiles()?.forEach { file ->
                parse(file)?.let { (agentId, _) -> found[AgentKey(dir.name, agentId)] = file }
                if (file.name.endsWith(".dl") || file.name.endsWith(".part")) file.delete()
            }
        }
        return found
    }

    /** `<agentId>-<version>.webp` → (agentId, version); the version is the last 12-hex segment. */
    private fun parse(file: File): Pair<String, String>? {
        val match = NAME.matchEntire(file.name) ?: return null
        val agentId = match.groupValues[1]
        return if (HttpErrors.isValidId(agentId)) agentId to match.groupValues[2] else null
    }

    private companion object {
        val NAME = Regex("^(.+)-([0-9a-f]{12})\\.webp$")
    }
}
