package dev.inaki.app.ui.artifact

import dev.inaki.app.ui.chat.ChatBubble
import dev.inaki.app.ui.chat.ChatRole
import dev.inaki.core.api.Attachment
import dev.inaki.core.artifacts.ArtifactFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** artifacts-iart: an artifact sent again under the same name replaces the older ones, which fold. */
class ArtifactVersionsTest {
    private fun artifact(id: String, name: String) = Attachment(id, name, ArtifactFormat.MIME, 1_024)

    private fun agent(id: Long, vararg files: Attachment) =
        ChatBubble(key = "m$id", role = ChatRole.AGENT, text = "", attachments = files.toList(), id = id)

    @Test
    fun `the same name sent again makes the older ones versions of the newest, numbered from the start`() {
        val messages = listOf(
            agent(1, artifact("a1", "budget.iart")),
            agent(2, artifact("a2", "budget.iart")),
            agent(3, artifact("a3", "budget.iart")),
        )

        val versions = artifactVersions(messages, complete = true)

        assertEquals(
            mapOf(
                "a1" to ArtifactVersion(number = 1, latestNumber = 3, latestId = 3),
                "a2" to ArtifactVersion(number = 2, latestNumber = 3, latestId = 3),
            ),
            versions,
        )
    }

    @Test
    fun `artifacts with different names do not replace each other`() {
        val messages = listOf(
            agent(1, artifact("a1", "budget.iart")),
            agent(2, artifact("b1", "chart.iart")),
            agent(3, artifact("a2", "budget.iart")),
        )

        assertEquals(setOf("a1"), artifactVersions(messages, complete = true).keys)
    }

    @Test
    fun `an artifact sent once is not a version`() {
        assertTrue(artifactVersions(listOf(agent(1, artifact("a1", "budget.iart"))), complete = true).isEmpty())
    }

    @Test
    fun `with older history not loaded the versions are not numbered`() {
        val messages = listOf(agent(1, artifact("a1", "budget.iart")), agent(2, artifact("a2", "budget.iart")))

        assertEquals(ArtifactVersion(number = null, latestNumber = null, latestId = 2), artifactVersions(messages, complete = false)["a1"])
    }

    @Test
    fun `files that are not artifacts are left out`() {
        val pdf = Attachment("p1", "budget.iart.pdf", "application/pdf", 1_024)
        val messages = listOf(agent(1, pdf), agent(2, Attachment("p2", "budget.iart.pdf", "application/pdf", 1_024)))

        assertTrue(artifactVersions(messages, complete = true).isEmpty())
    }
}
