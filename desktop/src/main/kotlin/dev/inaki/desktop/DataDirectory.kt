package dev.inaki.desktop

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

/** Where each system keeps an app's own data: [os] is `os.name`, [env] the environment. */
fun dataDirectory(os: String, home: File, env: (String) -> String?): File = when {
    os.startsWith("Mac") -> File(home, "Library/Application Support/Inaki")
    os.startsWith("Windows") -> File(env("LOCALAPPDATA")?.let(::File) ?: File(home, "AppData/Local"), "Inaki")
    else -> File(env("XDG_DATA_HOME")?.takeIf { File(it).isAbsolute }?.let(::File) ?: File(home, ".local/share"), "inaki")
}

/** Where each system keeps what an app can download again: it may be deleted and is left out of the backups. */
fun cacheDirectory(os: String, home: File, env: (String) -> String?): File = when {
    os.startsWith("Mac") -> File(home, "Library/Caches/Inaki")
    os.startsWith("Windows") -> File(dataDirectory(os, home, env), "Cache")
    else -> File(env("XDG_CACHE_HOME")?.takeIf { File(it).isAbsolute }?.let(::File) ?: File(home, ".cache"), "inaki")
}

/**
 * Leaves [folder] for its owner alone, made if there is none: on some Linux the others of the computer
 * can look into a person's home, and the conversations are in there as they are.
 */
fun keepPrivate(folder: File) {
    folder.mkdirs()
    // Not on Windows, where a person's folders are their own already; nor in a disk without permissions.
    runCatching { Files.setPosixFilePermissions(folder.toPath(), PosixFilePermissions.fromString("rwx------")) }
}
