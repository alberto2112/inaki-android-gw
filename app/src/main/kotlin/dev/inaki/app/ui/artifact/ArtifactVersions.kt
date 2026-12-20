package dev.inaki.app.ui.artifact

import dev.inaki.app.ui.chat.ChatBubble
import dev.inaki.core.artifacts.isArtifact

/**
 * An artifact that a later message sent again under the same name: an older version of it. The
 * chat folds it into a stub that leads to the newest one.
 */
data class ArtifactVersion(
    /** Its place in the series, from 1; null when older history is not loaded and the count is unknown. */
    val number: Int?,
    /** The newest version's number, null when [number] is. */
    val latestNumber: Int?,
    /** The message that holds the newest version; null when it has no server id yet. */
    val latestId: Long?,
)

/**
 * The older versions among the artifacts in [messages] (oldest first), by file id. Artifacts with
 * the same name are versions of one artifact: the agent rebuilds the same folder to change it, and
 * the package is named after the folder. The newest of each name is not in the map: it shows as it
 * is. [complete] says the history goes back to the start, so the versions can be numbered.
 */
fun artifactVersions(messages: List<ChatBubble>, complete: Boolean): Map<String, ArtifactVersion> {
    val series = linkedMapOf<String, MutableList<Pair<String, ChatBubble>>>()
    for (bubble in messages) {
        for (file in bubble.attachments) {
            if (file.fileId.isEmpty() || !file.isArtifact) continue
            series.getOrPut(file.name) { mutableListOf() } += file.fileId to bubble
        }
    }
    val versions = mutableMapOf<String, ArtifactVersion>()
    for (members in series.values) {
        if (members.size < 2) continue
        val latest = members.last().second
        members.dropLast(1).forEachIndexed { index, (fileId, _) ->
            versions[fileId] = ArtifactVersion(
                number = if (complete) index + 1 else null,
                latestNumber = if (complete) members.size else null,
                latestId = latest.id,
            )
        }
    }
    return versions
}
