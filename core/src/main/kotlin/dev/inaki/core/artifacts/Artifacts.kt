package dev.inaki.core.artifacts

import dev.inaki.core.api.Attachment
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipException
import java.util.zip.ZipFile

/**
 * An artifact (`.iart`, artifacts-iart): a web page the agent built, sent as a ZIP with
 * `index.html` at its root and its assets under relative paths. No manifest in v1.
 */
object ArtifactFormat {
    const val MIME = "application/vnd.inaki.artifact+zip"
    const val EXTENSION = "iart"
    const val INDEX = "index.html"

    /** By its mime; a name ending in `.iart` when the mime was lost on the way. */
    fun isArtifact(mime: String, name: String): Boolean =
        mime.substringBefore(';').trim().equals(MIME, ignoreCase = true) ||
            name.endsWith(".$EXTENSION", ignoreCase = true)
}

/** Whether this attachment is an artifact, to show it as a page instead of a file card. */
val Attachment.isArtifact: Boolean get() = ArtifactFormat.isArtifact(mime, name)

/** Why a package cannot be shown. */
enum class ArtifactProblem {
    /** Not a ZIP, or one that cannot be read. */
    UNREADABLE,

    /** An entry would land outside its folder: an absolute path, `..`, a drive or a backslash. */
    UNSAFE_ENTRY,

    /** No `index.html` at the root. */
    NO_INDEX,

    /** More entries or more bytes than an artifact may unpack to. */
    TOO_LARGE,
}

sealed interface ArtifactResult {
    /** Unpacked: [root] holds `index.html` and the assets. */
    data class Ready(val root: File) : ArtifactResult

    data class Invalid(val problem: ArtifactProblem) : ArtifactResult
}

/**
 * Artifacts unpacked under [root], one folder per key: the server and file id of an attachment,
 * or the content's hash for a file opened from another app. A folder only appears whole (it is
 * unpacked aside and renamed into place), so one that exists is reused as it is. Past [keep]
 * folders, the least recently opened go.
 */
class ArtifactStore(
    private val root: File,
    private val keep: Int = 20,
    private val maxEntries: Int = 5_000,
    private val maxBytes: Long = 256L * 1024 * 1024,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** The artifact in [zip] for [key], unpacked now or earlier. Blocking: call it off the main thread. */
    fun open(key: String, zip: File): ArtifactResult {
        val dir = File(root, folderName(key))
        if (File(dir, ArtifactFormat.INDEX).isFile) {
            dir.setLastModified(clock())
            return ArtifactResult.Ready(dir)
        }
        root.mkdirs()
        val staging = File(root, "$STAGING${UUID.randomUUID()}")
        try {
            unpack(zip, staging)?.let { return ArtifactResult.Invalid(it) }
            if (!File(staging, ArtifactFormat.INDEX).isFile) return ArtifactResult.Invalid(ArtifactProblem.NO_INDEX)
            // Another opening of the same key may have won the race: its folder is as good as this one.
            if (!staging.renameTo(dir) && !File(dir, ArtifactFormat.INDEX).isFile) {
                return ArtifactResult.Invalid(ArtifactProblem.UNREADABLE)
            }
            dir.setLastModified(clock())
            prune(except = dir)
            return ArtifactResult.Ready(dir)
        } finally {
            staging.deleteRecursively()
        }
    }

    /**
     * An artifact read from [input] (a file opened from another app, with no file id): copied
     * aside up to [maxBytes], keyed by its SHA-256 so the same file opens the same folder.
     */
    fun open(input: InputStream): ArtifactResult {
        root.mkdirs()
        val incoming = File(root, "$STAGING${UUID.randomUUID()}.iart")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val copied = try {
                DigestInputStream(input, digest).use { source ->
                    incoming.outputStream().use { sink -> copyCapped(source, sink, maxBytes) }
                }
            } catch (_: IOException) {
                return ArtifactResult.Invalid(ArtifactProblem.UNREADABLE)
            }
            if (!copied) return ArtifactResult.Invalid(ArtifactProblem.TOO_LARGE)
            return open("external:${digest.digest().toHex()}", incoming)
        } finally {
            incoming.delete()
        }
    }

    /** Unpacks [zip] into [target]; the problem when it cannot be shown, null when it can. */
    private fun unpack(zip: File, target: File): ArtifactProblem? {
        val base = target.canonicalFile
        try {
            ZipFile(zip).use { archive ->
                if (archive.size() > maxEntries) return ArtifactProblem.TOO_LARGE
                var budget = maxBytes
                for (entry in archive.entries()) {
                    if (!isSafeEntryName(entry.name)) return ArtifactProblem.UNSAFE_ENTRY
                    val out = File(base, entry.name).canonicalFile
                    if (!out.path.startsWith(base.path + File.separator)) return ArtifactProblem.UNSAFE_ENTRY
                    if (entry.isDirectory) {
                        out.mkdirs()
                        continue
                    }
                    out.parentFile?.mkdirs()
                    // The sizes in the headers can lie: what counts is what comes out.
                    val written = archive.getInputStream(entry).use { source ->
                        out.outputStream().use { sink -> copyCountdown(source, sink, budget) }
                    }
                    if (written < 0) return ArtifactProblem.TOO_LARGE
                    budget -= written
                }
            }
        } catch (_: ZipException) {
            // Android 14+ refuses `..` and absolute names itself, before we see them.
            return ArtifactProblem.UNREADABLE
        } catch (_: IOException) {
            return ArtifactProblem.UNREADABLE
        }
        return null
    }

    /** Past [keep] folders, the least recently opened go, never [except]; leftovers of a crash too. */
    private fun prune(except: File) {
        val children = root.listFiles() ?: return
        val stale = clock() - STAGING_TTL_MS
        children.filter { it.name.startsWith(STAGING) && it.lastModified() < stale }.forEach { it.deleteRecursively() }
        val folders = children.filter { it.isDirectory && !it.name.startsWith(STAGING) && it != except }
            .sortedByDescending { it.lastModified() }
        folders.drop((keep - 1).coerceAtLeast(0)).forEach { it.deleteRecursively() }
    }

    private companion object {
        const val STAGING = ".staging-"
        const val STAGING_TTL_MS = 24L * 60 * 60 * 1000

        fun folderName(key: String): String =
            MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).toHex().take(32)
    }
}

/** A ZIP entry name that stays inside its folder: relative, forward slashes, no `..`, no drive. */
internal fun isSafeEntryName(name: String): Boolean {
    if (name.isEmpty() || name.startsWith("/") || '\\' in name || '\u0000' in name) return false
    if (name.length >= 2 && name[1] == ':') return false
    return name.split('/').none { it == ".." }
}

/** Copies at most [limit] bytes; the bytes copied, or -1 when there were more. */
private fun copyCountdown(source: InputStream, sink: java.io.OutputStream, limit: Long): Long {
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val read = source.read(buffer)
        if (read < 0) return total
        total += read
        if (total > limit) return -1
        sink.write(buffer, 0, read)
    }
}

private fun copyCapped(source: InputStream, sink: java.io.OutputStream, limit: Long): Boolean =
    copyCountdown(source, sink, limit) >= 0

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
