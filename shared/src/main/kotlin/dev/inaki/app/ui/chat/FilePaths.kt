package dev.inaki.app.ui.chat

/**
 * Each file's server path, by file id. A path the agent wrote (in the file's own message or in a
 * later answer that echoes it) belongs to the newest file of that name up to that message: an
 * artifact's versions share a name, each with its own path.
 */
fun filePaths(messages: List<ChatBubble>): Map<String, String> {
    val newestByName = mutableMapOf<String, String>()
    val paths = mutableMapOf<String, String>()
    for (bubble in messages) {
        bubble.attachments.filter { it.fileId.isNotEmpty() }.forEach { newestByName[it.name] = it.fileId }
        bubble.filePaths.forEach { (name, path) -> newestByName[name]?.let { paths[it] = path } }
    }
    return paths
}
