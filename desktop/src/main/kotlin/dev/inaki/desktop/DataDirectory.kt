package dev.inaki.desktop

import java.io.File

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
